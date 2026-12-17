#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
# Runs a direct Vulkan render/readback test through Aurora's PanVK loader.
set -eu

APP_LIBS=$1
FILES=$2
STAGE=$3
# The shim concatenates IDROID_VULKAN_DRIVER_DIR and DRIVER_NAME; normalize the slash here.
case "$APP_LIBS" in
    */) ;;
    *) APP_LIBS="${APP_LIBS}/" ;;
esac
STAMP="$(date +%Y%m%d-%H%M%S)-$$"
TEST=$FILES/dev/panvk-vulkan-probe-$STAMP

cleanup() {
    rm -rf "$TEST"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

for f in libidroid_vulkan.so libvulkan_panfrost.so libhook_impl.so \
         libgsl_alloc_hook.so libfile_redirect_hook.so libmain_hook.so; do
    [ -r "$APP_LIBS$f" ] || { echo "Missing APK PanVK component: $APP_LIBS$f"; exit 1; }
done
for f in panvk-vk-probe shaders/triangle.vert.spv shaders/triangle.frag.spv; do
    [ -s "$STAGE/$f" ] || { echo "Missing staged test file: $STAGE/$f"; exit 1; }
done

mkdir -p "$TEST/shaders"
cp "$STAGE/panvk-vk-probe" "$TEST/panvk-vk-probe"
cp "$STAGE/shaders/triangle.vert.spv" "$TEST/shaders/"
cp "$STAGE/shaders/triangle.frag.spv" "$TEST/shaders/"
chmod 700 "$TEST/panvk-vk-probe"

export LD_LIBRARY_PATH="$APP_LIBS:$TEST"
export IDROID_VULKAN_DRIVER_DIR="$APP_LIBS"
export IDROID_VULKAN_HOOK_DIR="$APP_LIBS"
export IDROID_VULKAN_DRIVER_NAME=libvulkan_panfrost.so
export PAN_I_WANT_A_BROKEN_VULKAN_DRIVER=1
export MESA_VK_ENABLE_SUBMIT_THREAD=1
export M2V_SMALL_FLOOR=1
export HOME="$TEST"
export TMPDIR="$TEST"

echo "Loading the installed Aurora Vulkan shim with PanVK explicitly selected..."
"$TEST/panvk-vk-probe" "$APP_LIBS" "$TEST/shaders"
