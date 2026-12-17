PanVK Mali-G57 test kit
=======================

1. Extract this entire ZIP into one folder.
2. Close Aurora fully on the phone (force-stop it from Android Settings if needed). Keep the phone unlocked and connected with USB debugging enabled.
3. Make sure `adb.exe` is on PATH, or put this folder beside `adb.exe` from Android platform-tools.
4. Open PowerShell in this folder and run:

   .\run-panvk-tests.ps1

   Use -Serial YOUR_ADB_SERIAL if more than one Android device is connected.

The runner uses the PanVK, Vulkan shim, GPU host and iDroid kernel already present in the
installed Aurora APK. It does not install or update an APK, import or overwrite an iDroid
backup, or change the driver's persistent setting.

It starts a separate off-screen iDroid test instance, writes three temporary test executables
under the firmware root, runs six Metal tests, then removes those executables. Detailed logs
remain under files/dev/panvk-tests-* in the app's private files directory. The PowerShell
runner prints the host diagnostics and any failing test output.

Do not run while Aurora is open. The app and test process must not use the same firmware root
at the same time.
