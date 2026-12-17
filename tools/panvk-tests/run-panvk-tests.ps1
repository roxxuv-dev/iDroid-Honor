param(
    [string]$Serial = "",
    [string]$Package = "dev.roxxuv.aurora"
)

$ErrorActionPreference = "Stop"
$adbCommand = Get-Command adb.exe -ErrorAction SilentlyContinue
if ($adbCommand) {
    $adb = $adbCommand.Source
} else {
    $localAdb = Join-Path $PSScriptRoot "adb.exe"
    if (Test-Path -LiteralPath $localAdb -PathType Leaf) {
        $adb = $localAdb
    } else {
        throw "adb.exe was not found. Add Android platform-tools to PATH or place this folder beside adb.exe."
    }
}
$adbPrefix = @()
if ($Serial) { $adbPrefix = @("-s", $Serial) }

$state = (& $adb @adbPrefix get-state 2>&1 | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $state -ne "device") {
    throw "ADB does not see one ready device. Unlock the phone and approve USB debugging."
}

$running = (& $adb @adbPrefix shell pidof $Package 2>$null | Out-String).Trim()
if ($LASTEXITCODE -eq 0 -and $running) {
    throw "Aurora is still running (PID $running). Force-stop it from Android Settings first."
}

$packagePaths = & $adb @adbPrefix shell pm path $Package
if ($LASTEXITCODE -ne 0) { throw "Could not query installed APK paths for $Package." }
$baseLine = $packagePaths | ForEach-Object { $_.Trim() } |
    Where-Object { $_ -match '^package:.+/base\.apk$' } | Select-Object -First 1
if (-not $baseLine) { throw "Could not locate the installed base APK for $Package." }
$baseApk = $baseLine.Substring("package:".Length)
$appDirectory = $baseApk.Substring(0, $baseApk.LastIndexOf("/"))
$appLibs = "$appDirectory/lib/arm64"
$files = "/data/user/0/$Package/files"

$required = @(
    "libidroid_vulkan.so",
    "libvulkan_panfrost.so",
    "libhook_impl.so",
    "libgsl_alloc_hook.so",
    "libfile_redirect_hook.so",
    "libmain_hook.so"
)
foreach ($name in $required) {
    & $adb @adbPrefix shell run-as $Package sh -c "test -r '$appLibs/$name'"
    if ($LASTEXITCODE -ne 0) {
        throw "The installed APK is missing $name. This test needs an Aurora build that includes PanVK."
    }
}

$kitFiles = @(
    "panvk-vk-probe",
    "shaders/triangle.vert.spv",
    "shaders/triangle.frag.spv",
    "run-device.sh",
    "README.txt"
)
foreach ($name in $kitFiles) {
    $path = Join-Path $PSScriptRoot ($name -replace "/", [IO.Path]::DirectorySeparatorChar)
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Missing $path. Extract the complete PanVK Ubuntu test-kit ZIP first."
    }
}

$stage = "/data/local/tmp/panvk-vulkan-probe"
$testExit = 1
try {
    & $adb @adbPrefix shell rm -rf $stage
    & $adb @adbPrefix shell mkdir -p "$stage/shaders"
    if ($LASTEXITCODE -ne 0) { throw "Could not create temporary ADB staging folder." }

    & $adb @adbPrefix push (Join-Path $PSScriptRoot "panvk-vk-probe") "$stage/panvk-vk-probe"
    if ($LASTEXITCODE -ne 0) { throw "Could not push the PanVK test executable." }
    foreach ($name in @("triangle.vert.spv", "triangle.frag.spv")) {
        & $adb @adbPrefix push (Join-Path $PSScriptRoot "shaders/$name") "$stage/shaders/$name"
        if ($LASTEXITCODE -ne 0) { throw "Could not push shader $name." }
    }
    & $adb @adbPrefix push (Join-Path $PSScriptRoot "run-device.sh") "$stage/run-device.sh"
    if ($LASTEXITCODE -ne 0) { throw "Could not push the device runner." }

    Write-Host "Running a direct Vulkan render/readback test through Aurora's PanVK shim."
    Write-Host "No APK install, firmware boot, or backup modification is performed."
    $command = "run-as $Package sh $stage/run-device.sh '$appLibs' '$files' '$stage'"
    & $adb @adbPrefix shell $command
    $testExit = $LASTEXITCODE
}
finally {
    & $adb @adbPrefix shell rm -rf $stage 2>$null | Out-Null
}

if ($testExit -ne 0) {
    throw "PanVK Vulkan probe failed (exit $testExit). Copy the complete output from this window."
}
Write-Host "PanVK Vulkan probe completed successfully."
