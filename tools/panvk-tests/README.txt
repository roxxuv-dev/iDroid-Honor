PanVK Mali-G57 Ubuntu test kit
==============================

This test kit is built on Ubuntu with the Android NDK and glslang-tools.
It does not use Xcode, an Apple SDK, a Mac runner, or Apple's Metal compiler.

Build output
------------
GitHub Actions publishes a ZIP named PanVK-G57-Ubuntu-Test-Kit. Download and
extract the whole ZIP into one folder on Windows.

Run it
------
1. Close Aurora fully on the phone (force-stop it in Android Settings).
2. Keep the phone unlocked and connect USB debugging.
3. Make sure adb.exe is on PATH, or place this folder beside adb.exe.
4. Open PowerShell in this folder and run:

   .\run-panvk-tests.ps1

For more than one connected Android device:

   .\run-panvk-tests.ps1 -Serial YOUR_ADB_SERIAL

What it tests
-------------
The Android-native probe loads the Vulkan shim already installed in Aurora,
explicitly selects libvulkan_panfrost.so, and refuses to continue unless the
reported Vulkan driver ID is Mesa PanVK. It creates a Vulkan device, builds a
graphics pipeline from SPIR-V shaders, renders a 64x64 image, copies it to
host-visible memory, and checks three pixel samples against expected RGBA
values.

This confirms basic PanVK device creation, graphics pipeline compilation,
rendering, image transfer, and readback on the phone.

Important limitation
--------------------
This is a Vulkan-driver smoke/regression test. It does NOT run the six iOS
guest Metal tests (metaltri, metalsurf, metalfetch) and does not validate
Metal-to-Vulkan translation or the iDroid guest display path. Those tests
still require the iPhoneOS SDK and Apple's Metal compiler; pretending that a
Linux shader compiler can build Apple's Metal source would give a false result.
The Ubuntu kit is a useful independent check of the PanVK driver underneath
that path, not a replacement for the guest Metal suite.

Safety / what it changes
------------------------
The runner uses the PanVK libraries from the installed Aurora APK. It does
not install or update an APK, boot iDroid, import/export/overwrite a firmware
backup, change Aurora's saved driver selection, or modify the firmware root.

It creates a temporary working directory under /data/local/tmp and removes
the staging folder when the test exits. It runs as the ADB shell user so it can
read APK-installed native libraries and write to the temporary test directory.
Keep Aurora closed while testing.
