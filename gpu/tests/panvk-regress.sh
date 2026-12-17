#!/system/bin/sh
# SPDX-License-Identifier: GPL-3.0-or-later

# Mali/PanVK graphics regression run. Invoke from the development machine:
#   IDROID_TARGET=app GPU_DRIVER=panvk scripts/test-gpu.sh --script gpu/tests/panvk-regress.sh
# The installed APK supplies PanVK and its Vulkan shim; build/guest supplies metaltri,
# metalsurf and metalfetch. This runs short, off-screen tests in a separate ikernel instance.
# The wrapper may sync the test bundle into the firmware root when its existing safety checks
# permit it; it never exports, overwrites or deletes the user's iDroid backup.

host_start
mkdir -p "$T/panvk-tests"
failures=0

if ! grep -q 'libvulkan_panfrost.so' test-host.log ||
   ! grep -qi 'panvk' test-host.log; then
    echo "FAIL: the host did not identify PanVK; refusing to run this suite"
    tail -20 test-host.log
    host_stop
    exit 1
fi
echo "OK: the test host selected PanVK"

run_test() {
    name=$1
    program=$2
    shift 2
    scratch="$T/panvk-tests/$name"
    log="$T/panvk-tests/$name.log"
    mkdir -p "$scratch"
    echo "=== $name ==="
    if "$IK" --root "$ROOT" --scratch "$scratch" --panel-port 0 --gpu "$SOCKET" \
        "/usr/local/bin/$program" "$@" > "$log" 2>&1; then
        if grep -q '^done$' "$log"; then
            echo "PASS: $name"
            return
        fi
        echo "FAIL: $name (program exited without its done marker)"
    else
        status=$?
        echo "FAIL: $name (ikernel exit $status)"
    fi
    tail -18 "$log"
    failures=$((failures + 1))
}

# Triangle/compute/readback and IOSurface aliasing establish the basic Metal path.
run_test metaltri metaltri
run_test metalsurf metalsurf

# Core Animation-style framebuffer-fetch paths: RGBA16Float, BGRA8 with three attachments
# over an IOSurface, uninitialized scratch reads with blending, then repeated/tiled reads of
# the framebuffer across multiple draws. The smaller extents keep the first Mali run bounded.
run_test fetch-half metalfetch 256 256 115 2 2
run_test fetch-three-surface metalfetch 512 512 80 2 2 0 1 1
run_test fetch-noseed-blend metalfetch 256 256 80 2 2 0 1 1 0 0 1 0 1 1
run_test fetch-read0-tiles metalfetch 256 256 80 1 2 0 1 1 0 0 1 0 0 0 1 4 8

host_stop
echo "=== PanVK regression summary: $((6 - failures))/6 passed, $failures failed ==="
[ "$failures" -eq 0 ]
