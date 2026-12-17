// SPDX-License-Identifier: GPL-3.0-or-later
// Android-native PanVK smoke test. This exercises the actual Vulkan driver selected by
// libidroid_vulkan.so and checks a real render/readback. It does not replace the guest Metal
// translation tests; those still need Apple's iPhoneOS SDK and Metal compiler.

#define VK_NO_PROTOTYPES
#include <vulkan/vulkan.h>
#include <dlfcn.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

enum { W = 64, H = 64 };

typedef struct {
    PFN_vkDestroyInstance destroyInstance;
    PFN_vkEnumeratePhysicalDevices enumeratePhysicalDevices;
    PFN_vkGetPhysicalDeviceProperties2 getProperties2;
    PFN_vkGetPhysicalDeviceQueueFamilyProperties getQueueFamilies;
    PFN_vkGetPhysicalDeviceMemoryProperties getMemoryProperties;
    PFN_vkGetPhysicalDeviceFormatProperties getFormatProperties;
    PFN_vkCreateDevice createDevice;
    PFN_vkGetDeviceProcAddr getDeviceProcAddr;
} InstanceFns;

typedef struct {
    PFN_vkDestroyDevice destroyDevice;
    PFN_vkGetDeviceQueue getDeviceQueue;
    PFN_vkCreateImage createImage;
    PFN_vkDestroyImage destroyImage;
    PFN_vkGetImageMemoryRequirements getImageMemoryRequirements;
    PFN_vkAllocateMemory allocateMemory;
    PFN_vkFreeMemory freeMemory;
    PFN_vkBindImageMemory bindImageMemory;
    PFN_vkCreateBuffer createBuffer;
    PFN_vkDestroyBuffer destroyBuffer;
    PFN_vkGetBufferMemoryRequirements getBufferMemoryRequirements;
    PFN_vkBindBufferMemory bindBufferMemory;
    PFN_vkMapMemory mapMemory;
    PFN_vkUnmapMemory unmapMemory;
    PFN_vkInvalidateMappedMemoryRanges invalidateMappedMemoryRanges;
    PFN_vkCreateImageView createImageView;
    PFN_vkDestroyImageView destroyImageView;
    PFN_vkCreateRenderPass createRenderPass;
    PFN_vkDestroyRenderPass destroyRenderPass;
    PFN_vkCreateFramebuffer createFramebuffer;
    PFN_vkDestroyFramebuffer destroyFramebuffer;
    PFN_vkCreateShaderModule createShaderModule;
    PFN_vkDestroyShaderModule destroyShaderModule;
    PFN_vkCreatePipelineLayout createPipelineLayout;
    PFN_vkDestroyPipelineLayout destroyPipelineLayout;
    PFN_vkCreateGraphicsPipelines createGraphicsPipelines;
    PFN_vkDestroyPipeline destroyPipeline;
    PFN_vkCreateCommandPool createCommandPool;
    PFN_vkDestroyCommandPool destroyCommandPool;
    PFN_vkAllocateCommandBuffers allocateCommandBuffers;
    PFN_vkBeginCommandBuffer beginCommandBuffer;
    PFN_vkEndCommandBuffer endCommandBuffer;
    PFN_vkCmdBeginRenderPass cmdBeginRenderPass;
    PFN_vkCmdBindPipeline cmdBindPipeline;
    PFN_vkCmdDraw cmdDraw;
    PFN_vkCmdEndRenderPass cmdEndRenderPass;
    PFN_vkCmdCopyImageToBuffer cmdCopyImageToBuffer;
    PFN_vkCmdPipelineBarrier cmdPipelineBarrier;
    PFN_vkQueueSubmit queueSubmit;
    PFN_vkQueueWaitIdle queueWaitIdle;
} DeviceFns;

static int load_words(const char *path, uint32_t **out, size_t *size) {
    FILE *f = fopen(path, "rb");
    if (!f) { perror(path); return -1; }
    if (fseek(f, 0, SEEK_END) != 0) { fclose(f); return -1; }
    long n = ftell(f);
    if (n < 20 || (n & 3) || fseek(f, 0, SEEK_SET) != 0) {
        fprintf(stderr, "invalid SPIR-V file: %s\n", path); fclose(f); return -1;
    }
    uint32_t *p = malloc((size_t)n);
    if (!p) { fclose(f); return -1; }
    if (fread(p, 1, (size_t)n, f) != (size_t)n) {
        fprintf(stderr, "short SPIR-V read: %s\n", path); free(p); fclose(f); return -1;
    }
    fclose(f);
    if (p[0] != 0x07230203u) {
        fprintf(stderr, "bad SPIR-V magic: %s\n", path); free(p); return -1;
    }
    *out = p; *size = (size_t)n; return 0;
}

static uint32_t memory_type(const VkPhysicalDeviceMemoryProperties *p, uint32_t bits,
                            VkMemoryPropertyFlags required, VkMemoryPropertyFlags preferred,
                            VkMemoryPropertyFlags *found) {
    int best = -1; uint32_t chosen = UINT32_MAX;
    for (uint32_t i = 0; i < p->memoryTypeCount; ++i) {
        if (!(bits & (1u << i))) continue;
        VkMemoryPropertyFlags f = p->memoryTypes[i].propertyFlags;
        if ((f & required) != required) continue;
        int score = ((f & preferred) == preferred ? 4 : 0) +
                    ((f & VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT) ? 1 : 0);
        if (score > best) { best = score; chosen = i; *found = f; }
    }
    return chosen;
}

#define LOAD_I(member, Name) do { \
    i.member = (PFN_vk##Name)gipa(instance, "vk" #Name); \
    if (!i.member) { fprintf(stderr, "missing vk%s\n", #Name); goto done; } \
} while (0)
#define LOAD_D(member, Name) do { \
    d.member = (PFN_vk##Name)gdpa(device, "vk" #Name); \
    if (!d.member) { fprintf(stderr, "missing vk%s\n", #Name); goto done; } \
} while (0)
#define VK(call) do { \
    VkResult result_ = (call); \
    if (result_ != VK_SUCCESS) { \
        fprintf(stderr, "%s returned VkResult %d\n", #call, (int)result_); goto done; \
    } \
} while (0)

int main(int argc, char **argv) {
    if (argc != 3) {
        fprintf(stderr, "usage: panvk-vk-probe APP_NATIVE_LIB_DIR SHADER_DIR\n");
        return 2;
    }
    char libraryPath[1024], vertexPath[1024], fragmentPath[1024];
    if (snprintf(libraryPath, sizeof libraryPath, "%s/libidroid_vulkan.so", argv[1]) >= (int)sizeof libraryPath ||
        snprintf(vertexPath, sizeof vertexPath, "%s/triangle.vert.spv", argv[2]) >= (int)sizeof vertexPath ||
        snprintf(fragmentPath, sizeof fragmentPath, "%s/triangle.frag.spv", argv[2]) >= (int)sizeof fragmentPath) {
        fprintf(stderr, "input path too long\n"); return 2;
    }

    void *loader = dlopen(libraryPath, RTLD_NOW | RTLD_LOCAL);
    if (!loader) { fprintf(stderr, "dlopen %s: %s\n", libraryPath, dlerror()); return 1; }
    PFN_vkGetInstanceProcAddr gipa = (PFN_vkGetInstanceProcAddr)dlsym(loader, "vkGetInstanceProcAddr");
    if (!gipa) { fprintf(stderr, "shim has no vkGetInstanceProcAddr\n"); dlclose(loader); return 1; }

    int rc = 1;
    VkInstance instance = VK_NULL_HANDLE;
    VkDevice device = VK_NULL_HANDLE;
    VkQueue queue = VK_NULL_HANDLE;
    VkImage image = VK_NULL_HANDLE;
    VkDeviceMemory imageMemory = VK_NULL_HANDLE, readMemory = VK_NULL_HANDLE;
    VkImageView view = VK_NULL_HANDLE;
    VkBuffer readBuffer = VK_NULL_HANDLE;
    VkRenderPass renderPass = VK_NULL_HANDLE;
    VkFramebuffer framebuffer = VK_NULL_HANDLE;
    VkShaderModule vs = VK_NULL_HANDLE, fs = VK_NULL_HANDLE;
    VkPipelineLayout layout = VK_NULL_HANDLE;
    VkPipeline pipeline = VK_NULL_HANDLE;
    VkCommandPool pool = VK_NULL_HANDLE;
    VkCommandBuffer command = VK_NULL_HANDLE;
    void *mapped = NULL;
    uint32_t *vertWords = NULL, *fragWords = NULL;
    size_t vertSize = 0, fragSize = 0;
    InstanceFns i = {0};
    DeviceFns d = {0};

    PFN_vkCreateInstance createInstance = (PFN_vkCreateInstance)gipa(VK_NULL_HANDLE, "vkCreateInstance");
    if (!createInstance) { fprintf(stderr, "shim has no vkCreateInstance\n"); goto done; }
    VkApplicationInfo app = {
        .sType = VK_STRUCTURE_TYPE_APPLICATION_INFO,
        .pApplicationName = "Aurora PanVK probe",
        .applicationVersion = 1,
        .pEngineName = "PanVK regression kit",
        .engineVersion = 1,
        .apiVersion = VK_API_VERSION_1_1
    };
    VkInstanceCreateInfo instanceInfo = {
        .sType = VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO,
        .pApplicationInfo = &app
    };
    VK(createInstance(&instanceInfo, NULL, &instance));

    LOAD_I(destroyInstance, DestroyInstance);
    LOAD_I(enumeratePhysicalDevices, EnumeratePhysicalDevices);
    LOAD_I(getProperties2, GetPhysicalDeviceProperties2);
    LOAD_I(getQueueFamilies, GetPhysicalDeviceQueueFamilyProperties);
    LOAD_I(getMemoryProperties, GetPhysicalDeviceMemoryProperties);
    LOAD_I(getFormatProperties, GetPhysicalDeviceFormatProperties);
    LOAD_I(createDevice, CreateDevice);
    LOAD_I(getDeviceProcAddr, GetDeviceProcAddr);

    uint32_t physicalCount = 0;
    VK(i.enumeratePhysicalDevices(instance, &physicalCount, NULL));
    if (!physicalCount) { fprintf(stderr, "no Vulkan physical device\n"); goto done; }
    VkPhysicalDevice *physicals = calloc(physicalCount, sizeof(*physicals));
    if (!physicals) goto done;
    VkResult enumerateResult = i.enumeratePhysicalDevices(instance, &physicalCount, physicals);
    if (enumerateResult != VK_SUCCESS) {
        fprintf(stderr, "enumerating physical devices failed: %d\n", (int)enumerateResult);
        free(physicals); goto done;
    }
    VkPhysicalDevice physical = physicals[0];
    free(physicals);

    VkPhysicalDeviceDriverProperties driver = {
        .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_DRIVER_PROPERTIES
    };
    VkPhysicalDeviceProperties2 properties = {
        .sType = VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_PROPERTIES_2,
        .pNext = &driver
    };
    i.getProperties2(physical, &properties);
    printf("Device: %s\n", properties.properties.deviceName);
    printf("Driver: %s (ID %u), Vulkan %u.%u.%u\n", driver.driverName,
           (unsigned)driver.driverID,
           VK_VERSION_MAJOR(properties.properties.apiVersion),
           VK_VERSION_MINOR(properties.properties.apiVersion),
           VK_VERSION_PATCH(properties.properties.apiVersion));
    if (driver.driverID != VK_DRIVER_ID_MESA_PANVK) {
        fprintf(stderr, "wrong driver selected; refusing to test anything except Mesa PanVK\n");
        goto done;
    }

    uint32_t familyCount = 0;
    i.getQueueFamilies(physical, &familyCount, NULL);
    VkQueueFamilyProperties *families = calloc(familyCount, sizeof(*families));
    if (!families) goto done;
    i.getQueueFamilies(physical, &familyCount, families);
    uint32_t family = UINT32_MAX;
    for (uint32_t n = 0; n < familyCount; ++n) {
        if (families[n].queueCount &&
            (families[n].queueFlags & (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_TRANSFER_BIT)) ==
             (VK_QUEUE_GRAPHICS_BIT | VK_QUEUE_TRANSFER_BIT)) { family = n; break; }
    }
    free(families);
    if (family == UINT32_MAX) { fprintf(stderr, "no graphics+transfer queue\n"); goto done; }

    float priority = 1.0f;
    VkDeviceQueueCreateInfo queueInfo = {
        .sType = VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO,
        .queueFamilyIndex = family, .queueCount = 1, .pQueuePriorities = &priority
    };
    VkDeviceCreateInfo deviceInfo = {
        .sType = VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO,
        .queueCreateInfoCount = 1, .pQueueCreateInfos = &queueInfo
    };
    VK(i.createDevice(physical, &deviceInfo, NULL, &device));
    PFN_vkGetDeviceProcAddr gdpa = i.getDeviceProcAddr(instance, "vkGetDeviceProcAddr");
    if (!gdpa) { fprintf(stderr, "no vkGetDeviceProcAddr\n"); goto done; }

    LOAD_D(destroyDevice, DestroyDevice);
    LOAD_D(getDeviceQueue, GetDeviceQueue);
    LOAD_D(createImage, CreateImage);
    LOAD_D(destroyImage, DestroyImage);
    LOAD_D(getImageMemoryRequirements, GetImageMemoryRequirements);
    LOAD_D(allocateMemory, AllocateMemory);
    LOAD_D(freeMemory, FreeMemory);
    LOAD_D(bindImageMemory, BindImageMemory);
    LOAD_D(createBuffer, CreateBuffer);
    LOAD_D(destroyBuffer, DestroyBuffer);
    LOAD_D(getBufferMemoryRequirements, GetBufferMemoryRequirements);
    LOAD_D(bindBufferMemory, BindBufferMemory);
    LOAD_D(mapMemory, MapMemory);
    LOAD_D(unmapMemory, UnmapMemory);
    LOAD_D(invalidateMappedMemoryRanges, InvalidateMappedMemoryRanges);
    LOAD_D(createImageView, CreateImageView);
    LOAD_D(destroyImageView, DestroyImageView);
    LOAD_D(createRenderPass, CreateRenderPass);
    LOAD_D(destroyRenderPass, DestroyRenderPass);
    LOAD_D(createFramebuffer, CreateFramebuffer);
    LOAD_D(destroyFramebuffer, DestroyFramebuffer);
    LOAD_D(createShaderModule, CreateShaderModule);
    LOAD_D(destroyShaderModule, DestroyShaderModule);
    LOAD_D(createPipelineLayout, CreatePipelineLayout);
    LOAD_D(destroyPipelineLayout, DestroyPipelineLayout);
    LOAD_D(createGraphicsPipelines, CreateGraphicsPipelines);
    LOAD_D(destroyPipeline, DestroyPipeline);
    LOAD_D(createCommandPool, CreateCommandPool);
    LOAD_D(destroyCommandPool, DestroyCommandPool);
    LOAD_D(allocateCommandBuffers, AllocateCommandBuffers);
    LOAD_D(beginCommandBuffer, BeginCommandBuffer);
    LOAD_D(endCommandBuffer, EndCommandBuffer);
    LOAD_D(cmdBeginRenderPass, CmdBeginRenderPass);
    LOAD_D(cmdBindPipeline, CmdBindPipeline);
    LOAD_D(cmdDraw, CmdDraw);
    LOAD_D(cmdEndRenderPass, CmdEndRenderPass);
    LOAD_D(cmdCopyImageToBuffer, CmdCopyImageToBuffer);
    LOAD_D(cmdPipelineBarrier, CmdPipelineBarrier);
    LOAD_D(queueSubmit, QueueSubmit);
    LOAD_D(queueWaitIdle, QueueWaitIdle);
    d.getDeviceQueue(device, family, 0, &queue);
    if (!queue) { fprintf(stderr, "no graphics queue returned\n"); goto done; }

    VkFormatProperties fp;
    i.getFormatProperties(physical, VK_FORMAT_R8G8B8A8_UNORM, &fp);
    VkFormatFeatureFlags wanted = VK_FORMAT_FEATURE_COLOR_ATTACHMENT_BIT | VK_FORMAT_FEATURE_TRANSFER_SRC_BIT;
    if ((fp.optimalTilingFeatures & wanted) != wanted) {
        fprintf(stderr, "RGBA8 optimal images lack color-target or transfer-source support\n"); goto done;
    }
    VkPhysicalDeviceMemoryProperties mp;
    i.getMemoryProperties(physical, &mp);
    if (load_words(vertexPath, &vertWords, &vertSize) || load_words(fragmentPath, &fragWords, &fragSize)) goto done;

    VkImageCreateInfo imageInfo = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO,
        .imageType = VK_IMAGE_TYPE_2D, .format = VK_FORMAT_R8G8B8A8_UNORM,
        .extent = {W, H, 1}, .mipLevels = 1, .arrayLayers = 1,
        .samples = VK_SAMPLE_COUNT_1_BIT, .tiling = VK_IMAGE_TILING_OPTIMAL,
        .usage = VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT,
        .sharingMode = VK_SHARING_MODE_EXCLUSIVE, .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED
    };
    VK(d.createImage(device, &imageInfo, NULL, &image));
    VkMemoryRequirements imageReq;
    d.getImageMemoryRequirements(device, image, &imageReq);
    VkMemoryPropertyFlags imageFlags = 0;
    uint32_t imageType = memory_type(&mp, imageReq.memoryTypeBits, 0,
                                     VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, &imageFlags);
    if (imageType == UINT32_MAX) { fprintf(stderr, "no image memory type\n"); goto done; }
    VkMemoryAllocateInfo imageAlloc = {
        .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
        .allocationSize = imageReq.size, .memoryTypeIndex = imageType
    };
    VK(d.allocateMemory(device, &imageAlloc, NULL, &imageMemory));
    VK(d.bindImageMemory(device, image, imageMemory, 0));

    VkImageViewCreateInfo viewInfo = {
        .sType = VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO,
        .image = image, .viewType = VK_IMAGE_VIEW_TYPE_2D,
        .format = VK_FORMAT_R8G8B8A8_UNORM,
        .subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1}
    };
    VK(d.createImageView(device, &viewInfo, NULL, &view));

    VkAttachmentDescription attachment = {
        .format = VK_FORMAT_R8G8B8A8_UNORM, .samples = VK_SAMPLE_COUNT_1_BIT,
        .loadOp = VK_ATTACHMENT_LOAD_OP_CLEAR, .storeOp = VK_ATTACHMENT_STORE_OP_STORE,
        .stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE,
        .stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE,
        .initialLayout = VK_IMAGE_LAYOUT_UNDEFINED,
        .finalLayout = VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL
    };
    VkAttachmentReference colorRef = {0, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL};
    VkSubpassDescription subpass = {
        .pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS,
        .colorAttachmentCount = 1, .pColorAttachments = &colorRef
    };
    VkSubpassDependency deps[2] = {
        {
            .srcSubpass = VK_SUBPASS_EXTERNAL, .dstSubpass = 0,
            .srcStageMask = VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
            .dstStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
            .dstAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT
        },
        {
            .srcSubpass = 0, .dstSubpass = VK_SUBPASS_EXTERNAL,
            .srcStageMask = VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT,
            .dstStageMask = VK_PIPELINE_STAGE_TRANSFER_BIT,
            .srcAccessMask = VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT,
            .dstAccessMask = VK_ACCESS_TRANSFER_READ_BIT
        }
    };
    VkRenderPassCreateInfo rpInfo = {
        .sType = VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO,
        .attachmentCount = 1, .pAttachments = &attachment,
        .subpassCount = 1, .pSubpasses = &subpass,
        .dependencyCount = 2, .pDependencies = deps
    };
    VK(d.createRenderPass(device, &rpInfo, NULL, &renderPass));
    VkFramebufferCreateInfo fbInfo = {
        .sType = VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO,
        .renderPass = renderPass, .attachmentCount = 1, .pAttachments = &view,
        .width = W, .height = H, .layers = 1
    };
    VK(d.createFramebuffer(device, &fbInfo, NULL, &framebuffer));

    VkShaderModuleCreateInfo smInfo = {
        .sType = VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO,
        .codeSize = vertSize, .pCode = vertWords
    };
    VK(d.createShaderModule(device, &smInfo, NULL, &vs));
    smInfo.codeSize = fragSize; smInfo.pCode = fragWords;
    VK(d.createShaderModule(device, &smInfo, NULL, &fs));
    VkPipelineLayoutCreateInfo layoutInfo = {.sType = VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
    VK(d.createPipelineLayout(device, &layoutInfo, NULL, &layout));

    VkPipelineShaderStageCreateInfo stages[2] = {
        {.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
         .stage = VK_SHADER_STAGE_VERTEX_BIT, .module = vs, .pName = "main"},
        {.sType = VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO,
         .stage = VK_SHADER_STAGE_FRAGMENT_BIT, .module = fs, .pName = "main"}
    };
    VkPipelineVertexInputStateCreateInfo vertexInput = {
        .sType = VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO
    };
    VkPipelineInputAssemblyStateCreateInfo assembly = {
        .sType = VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO,
        .topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST
    };
    VkViewport viewport = {0, 0, W, H, 0, 1};
    VkRect2D scissor = {{0, 0}, {W, H}};
    VkPipelineViewportStateCreateInfo viewportState = {
        .sType = VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO,
        .viewportCount = 1, .pViewports = &viewport,
        .scissorCount = 1, .pScissors = &scissor
    };
    VkPipelineRasterizationStateCreateInfo raster = {
        .sType = VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO,
        .polygonMode = VK_POLYGON_MODE_FILL, .cullMode = VK_CULL_MODE_NONE,
        .frontFace = VK_FRONT_FACE_COUNTER_CLOCKWISE, .lineWidth = 1.0f
    };
    VkPipelineMultisampleStateCreateInfo ms = {
        .sType = VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO,
        .rasterizationSamples = VK_SAMPLE_COUNT_1_BIT
    };
    VkPipelineColorBlendAttachmentState blendAttachment = {
        .colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT |
                          VK_COLOR_COMPONENT_B_BIT | VK_COLOR_COMPONENT_A_BIT
    };
    VkPipelineColorBlendStateCreateInfo blend = {
        .sType = VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO,
        .attachmentCount = 1, .pAttachments = &blendAttachment
    };
    VkGraphicsPipelineCreateInfo pipelineInfo = {
        .sType = VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO,
        .stageCount = 2, .pStages = stages,
        .pVertexInputState = &vertexInput, .pInputAssemblyState = &assembly,
        .pViewportState = &viewportState, .pRasterizationState = &raster,
        .pMultisampleState = &ms, .pColorBlendState = &blend,
        .layout = layout, .renderPass = renderPass, .subpass = 0,
        .basePipelineIndex = -1
    };
    VK(d.createGraphicsPipelines(device, VK_NULL_HANDLE, 1, &pipelineInfo, NULL, &pipeline));

    VkBufferCreateInfo bufferInfo = {
        .sType = VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO,
        .size = W * H * 4, .usage = VK_BUFFER_USAGE_TRANSFER_DST_BIT,
        .sharingMode = VK_SHARING_MODE_EXCLUSIVE
    };
    VK(d.createBuffer(device, &bufferInfo, NULL, &readBuffer));
    VkMemoryRequirements bufferReq;
    d.getBufferMemoryRequirements(device, readBuffer, &bufferReq);
    VkMemoryPropertyFlags hostFlags = 0;
    uint32_t hostType = memory_type(&mp, bufferReq.memoryTypeBits,
                                    VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT,
                                    VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, &hostFlags);
    if (hostType == UINT32_MAX) { fprintf(stderr, "no host-visible readback memory\n"); goto done; }
    VkMemoryAllocateInfo bufferAlloc = {
        .sType = VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO,
        .allocationSize = bufferReq.size, .memoryTypeIndex = hostType
    };
    VK(d.allocateMemory(device, &bufferAlloc, NULL, &readMemory));
    VK(d.bindBufferMemory(device, readBuffer, readMemory, 0));

    VkCommandPoolCreateInfo poolInfo = {
        .sType = VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO,
        .flags = VK_COMMAND_POOL_CREATE_TRANSIENT_BIT, .queueFamilyIndex = family
    };
    VK(d.createCommandPool(device, &poolInfo, NULL, &pool));
    VkCommandBufferAllocateInfo cmdInfo = {
        .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO,
        .commandPool = pool, .level = VK_COMMAND_BUFFER_LEVEL_PRIMARY,
        .commandBufferCount = 1
    };
    VK(d.allocateCommandBuffers(device, &cmdInfo, &command));
    VkCommandBufferBeginInfo begin = {
        .sType = VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO,
        .flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT
    };
    VK(d.beginCommandBuffer(command, &begin));
    VkClearValue clear = {.color = {.float32 = {0, 0, 1, 1}}};
    VkRenderPassBeginInfo renderBegin = {
        .sType = VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO,
        .renderPass = renderPass, .framebuffer = framebuffer,
        .renderArea = {{0, 0}, {W, H}}, .clearValueCount = 1, .pClearValues = &clear
    };
    d.cmdBeginRenderPass(command, &renderBegin, VK_SUBPASS_CONTENTS_INLINE);
    d.cmdBindPipeline(command, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
    d.cmdDraw(command, 3, 1, 0, 0);
    d.cmdEndRenderPass(command);
    VkBufferImageCopy copy = {
        .imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1},
        .imageExtent = {W, H, 1}
    };
    d.cmdCopyImageToBuffer(command, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, readBuffer, 1, &copy);
    VkBufferMemoryBarrier hostBarrier = {
        .sType = VK_STRUCTURE_TYPE_BUFFER_MEMORY_BARRIER,
        .srcAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT, .dstAccessMask = VK_ACCESS_HOST_READ_BIT,
        .srcQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED, .dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED,
        .buffer = readBuffer, .offset = 0, .size = VK_WHOLE_SIZE
    };
    d.cmdPipelineBarrier(command, VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_HOST_BIT,
                         0, 0, NULL, 1, &hostBarrier, 0, NULL);
    VK(d.endCommandBuffer(command));
    VkSubmitInfo submit = {
        .sType = VK_STRUCTURE_TYPE_SUBMIT_INFO,
        .commandBufferCount = 1, .pCommandBuffers = &command
    };
    VK(d.queueSubmit(queue, 1, &submit, VK_NULL_HANDLE));
    VK(d.queueWaitIdle(queue));

    VK(d.mapMemory(device, readMemory, 0, VK_WHOLE_SIZE, 0, &mapped));
    if (!(hostFlags & VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)) {
        VkMappedMemoryRange range = {
            .sType = VK_STRUCTURE_TYPE_MAPPED_MEMORY_RANGE,
            .memory = readMemory, .offset = 0, .size = VK_WHOLE_SIZE
        };
        VK(d.invalidateMappedMemoryRanges(device, 1, &range));
    }
    const uint8_t expected[4] = {255, 64, 32, 255};
    const uint8_t *pixels = mapped;
    const uint32_t samples[3][2] = {{32, 32}, {3, 3}, {60, 60}};
    for (unsigned n = 0; n < 3; ++n) {
        size_t at = ((size_t)samples[n][1] * W + samples[n][0]) * 4;
        printf("pixel %u,%u = %u %u %u %u\n", samples[n][0], samples[n][1],
               pixels[at], pixels[at+1], pixels[at+2], pixels[at+3]);
        for (unsigned c = 0; c < 4; ++c) {
            int diff = (int)pixels[at+c] - (int)expected[c];
            if (diff < -2 || diff > 2) {
                fprintf(stderr, "pixel readback mismatch at %u,%u channel %u\n",
                        samples[n][0], samples[n][1], c);
                goto done;
            }
        }
    }
    printf("PASS: PanVK rendered a triangle and returned the expected RGBA pixels.\n");
    puts("done");
    rc = 0;

done:
    if (mapped && d.unmapMemory) d.unmapMemory(device, readMemory);
    if (device) {
        if (pool && d.destroyCommandPool) d.destroyCommandPool(device, pool, NULL);
        if (readBuffer && d.destroyBuffer) d.destroyBuffer(device, readBuffer, NULL);
        if (readMemory && d.freeMemory) d.freeMemory(device, readMemory, NULL);
        if (pipeline && d.destroyPipeline) d.destroyPipeline(device, pipeline, NULL);
        if (layout && d.destroyPipelineLayout) d.destroyPipelineLayout(device, layout, NULL);
        if (vs && d.destroyShaderModule) d.destroyShaderModule(device, vs, NULL);
        if (fs && d.destroyShaderModule) d.destroyShaderModule(device, fs, NULL);
        if (framebuffer && d.destroyFramebuffer) d.destroyFramebuffer(device, framebuffer, NULL);
        if (renderPass && d.destroyRenderPass) d.destroyRenderPass(device, renderPass, NULL);
        if (view && d.destroyImageView) d.destroyImageView(device, view, NULL);
        if (image && d.destroyImage) d.destroyImage(device, image, NULL);
        if (imageMemory && d.freeMemory) d.freeMemory(device, imageMemory, NULL);
        if (d.destroyDevice) d.destroyDevice(device, NULL);
    }
    if (instance && i.destroyInstance) i.destroyInstance(instance, NULL);
    free(vertWords); free(fragWords);
    dlclose(loader);
    return rc;
}
