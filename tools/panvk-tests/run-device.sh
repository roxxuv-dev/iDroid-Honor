#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later
set -eu

APP_LIBS=$1
FILES=$2
STAGE=$3
ROOT=$FILES/root
STAMP=$(date +%Y%m%d-%H%M%S)
TEST=$FILES/dev/panvk-tests-$STAMP
GUEST_BIN=$ROOT/usr/local/bin/.panvk-tests-$STAMP
SOCKET=@dev.roxxuv.aurora.panvk-test
HPID=

host_stop() {
    if [ -n "$HPID" ]; then
        kill "$HPID" 2>/dev/null || true
        wait "$HPID" 2>/dev/null || true
        HPID=
    fi
}
cleanup() {
    host_stop
    rm -rf "$GUEST_BIN"
}
trap cleanup EXIT
trap 'exit 129' HUP
trap 'exit 130' INT
trap 'exit 143' TERM

[ -d "$ROOT/sbin" ] || { echo "No iDroid root at $ROOT"; exit 1; }
[ ! -e "$GUEST_BIN" ] || { echo "Temporary guest-test path already exists: $GUEST_BIN"; exit 1; }
for f in libgpuhost.so libikernel.so libreims_vgpu.so libidroid_vulkan.so libvulkan_panfrost.so; do
    [ -r "$APP_LIBS/$f" ] || { echo "Missing installed APK library: $APP_LIBS/$f"; exit 1; }
done

mkdir -p "$TEST/tmp" "$TEST/.cache/mesa" "$TEST/logs" "$TEST/scratch" "$GUEST_BIN"
for name in metaltri metalsurf metalfetch; do
    [ -s "$STAGE/$name" ] || { echo "Missing test executable: $STAGE/$name"; exit 1; }
    cp "$STAGE/$name" "$GUEST_BIN/$name"
    chmod 755 "$GUEST_BIN/$name"
done

echo "Starting the installed APK's PanVK host..."
LD_LIBRARY_PATH="$APP_LIBS" HOME="$TEST" XDG_CACHE_HOME="$TEST/.cache" \
    MESA_SHADER_CACHE_DIR="$TEST/.cache/mesa" MESA_SHADER_CACHE_MAX_SIZE=512M TMPDIR="$TEST/tmp" \
    "$APP_LIBS/libgpuhost.so" -v \
    --env IDROID_VULKAN_DRIVER_NAME=libvulkan_panfrost.so \
    --env PAN_I_WANT_A_BROKEN_VULKAN_DRIVER=1 \
    --env MESA_VK_ENABLE_SUBMIT_THREAD=1 \
    --env M2V_SMALL_FLOOR=1 \
    --driver "$APP_LIBS" "$SOCKET" > "$TEST/host.log" 2>&1 &
HPID=$!

i=0
while ! grep -q 'listening on' "$TEST/host.log" 2>/dev/null; do
    if ! kill -0 "$HPID" 2>/dev/null; then
        echo "PanVK host exited before listening:"
        cat "$TEST/host.log"
        exit 1
    fi
    if [ "$i" -ge 150 ]; then
        echo "PanVK host did not become ready:"
        cat "$TEST/host.log"
        exit 1
    fi
    sleep 0.1
    i=$((i + 1))
done

grep -q 'libvulkan_panfrost.so' "$TEST/host.log" || { echo "Host did not select libvulkan_panfrost.so"; exit 1; }
grep -qi 'panvk' "$TEST/host.log" || { echo "Host log does not identify PanVK"; exit 1; }
echo "PanVK is selected. Running off-screen Metal tests..."

failures=0
run_test() {
    name=$1
    program=$2
    shift 2
    scratch="$TEST/scratch/$name"
    log="$TEST/logs/$name.log"
    mkdir -p "$scratch"
    echo "=== $name ($program) ==="
    if LD_LIBRARY_PATH="$APP_LIBS" "$APP_LIBS/libikernel.so" \
        --root "$ROOT" --scratch "$scratch" --panel-port 0 --gpu "$SOCKET" \
        "/usr/local/bin/.panvk-tests-$STAMP/$program" "$@" > "$log" 2>&1; then
        if grep -q '^done
    else
        status=$?
        echo "FAIL: $name (ikernel exit $status)"
    fi
    tail -18 "$log"
    failures=$((failures + 1))
    return 0
}

run_test metaltri metaltri
run_test metalsurf metalsurf
run_test fetch-half metalfetch 256 256 115 2 2
run_test fetch-three-surface metalfetch 512 512 80 2 2 0 1 1
run_test fetch-noseed-blend metalfetch 256 256 80 2 2 0 1 1 0 0 1 0 1 1
run_test fetch-read0-tiles metalfetch 256 256 80 1 2 0 1 1 0 0 1 0 0 0 1 4 8

host_stop
echo "=== PanVK regression summary: $((6 - failures))/6 passed, $failures failed ==="
echo "Detailed logs remain at: $TEST/logs"
echo "--- host diagnostics ---"
grep -E 'Vulkan through|WARNING: panvk|PanVK|gpu-host: the GPU:|pipeline|degradation counts|acquire fence' "$TEST/host.log" | tail -28 || true
for f in "$TEST"/logs/*.log; do
    if ! grep -q '^done$' "$f"; then
        echo "--- $f ---"
        cat "$f"
    fi
done
[ "$failures" -eq 0 ]
 "$log"; then
            echo "PASS: $name"
            return 0
        fi
        echo "FAIL: $name (no done marker)"
    else
        status=$?
        echo "FAIL: $name (ikernel exit $status)"
    fi
    tail -18 "$log"
    failures=$((failures + 1))
    return 0
}

run_test metaltri metaltri
run_test metalsurf metalsurf
run_test fetch-half metalfetch 256 256 115 2 2
run_test fetch-three-surface metalfetch 512 512 80 2 2 0 1 1
run_test fetch-noseed-blend metalfetch 256 256 80 2 2 0 1 1 0 0 1 0 1 1
run_test fetch-read0-tiles metalfetch 256 256 80 1 2 0 1 1 0 0 1 0 0 0 1 4 8

host_stop
echo "=== PanVK regression summary: $((6 - failures))/6 passed, $failures failed ==="
echo "Detailed logs remain at: $TEST/logs"
echo "--- host diagnostics ---"
grep -E 'Vulkan through|WARNING: panvk|PanVK|gpu-host: the GPU:|pipeline|degradation counts|acquire fence' "$TEST/host.log" | tail -28 || true
for f in "$TEST"/logs/*.log; do
    if ! grep -q '^done$' "$f"; then
        echo "--- $f ---"
        cat "$f"
    fi
done
[ "$failures" -eq 0 ]
