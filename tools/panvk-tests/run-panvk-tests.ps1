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
        throw "adb.exe was not found. Add Android platform-tools to PATH or place this test kit beside adb.exe."
    }
}
$adbPrefix = @()
if ($Serial) { $adbPrefix = @("-s", $Serial) }

$state = (& $adb @adbPrefix get-state 2>&1 | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $state -ne "device") {
    throw "ADB does not see one ready device. Connect the phone, unlock it, and approve USB debugging."
}

$running = (& $adb @adbPrefix shell pidof $Package 2>$null | Out-String).Trim()
if ($LASTEXITCODE -eq 0 -and $running) {
    throw "Aurora is still running (PID $running). Force-stop Aurora from Android Settings, then run this test again."
}

$packagePaths = & $adb @adbPrefix shell pm path $Package
if ($LASTEXITCODE -ne 0) { throw "Could not query the installed APK for $Package." }
$baseLine = $packagePaths | ForEach-Object { $_.Trim() } |
    Where-Object { $_ -match '^package:.+/base\.apk$' } | Select-Object -First 1
if (-not $baseLine) { throw "Could not locate the installed base APK for $Package." }
$baseApk = $baseLine.Substring("package:".Length)
$appDirectory = $baseApk.Substring(0, $baseApk.LastIndexOf("/"))
$appLibs = "$appDirectory/lib/arm64"
$files = "/data/user/0/$Package/files"

$check = "test -r '$appLibs/libgpuhost.so' -a -r '$appLibs/libikernel.so' -a -r '$appLibs/libreims_vgpu.so' -a -r '$appLibs/libidroid_vulkan.so' -a -r '$appLibs/libvulkan_panfrost.so' -a -d '$files/root'"
& $adb @adbPrefix shell run-as $Package sh -c $check
if ($LASTEXITCODE -ne 0) {
    throw "The installed app does not expose the required PanVK libraries or iDroid firmware root."
}

$names = @("metaltri", "metalsurf", "metalfetch")
foreach ($name in $names) {
    $path = Join-Path $PSScriptRoot $name
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Missing $path. Extract the complete PanVK test-kit ZIP first."
    }
}
foreach ($name in @("run-device.sh", "README.txt")) {
    $path = Join-Path $PSScriptRoot $name
    if (-not (Test-Path -LiteralPath $path -PathType Leaf)) {
        throw "Missing $path. Extract the complete PanVK test-kit ZIP first."
    }
}

$stage = "/data/local/tmp/panvk-test-kit"
$testExit = 1
try {
    & $adb @adbPrefix shell rm -rf $stage
    & $adb @adbPrefix shell mkdir -p $stage
    if ($LASTEXITCODE -ne 0) { throw "Could not create the temporary ADB staging directory." }

    foreach ($name in $names) {
        & $adb @adbPrefix push (Join-Path $PSScriptRoot $name) "$stage/$name"
        if ($LASTEXITCODE -ne 0) { throw "Could not push $name." }
    }

    & $adb @adbPrefix push (Join-Path $PSScriptRoot "run-device.sh") "$stage/run-device.sh"
    if ($LASTEXITCODE -ne 0) { throw "Could not push the device test runner." }

    Write-Host "Running PanVK graphics tests on $Package. No APK will be installed."
    $command = "run-as $Package sh $stage/run-device.sh '$appLibs' '$files' '$stage'"
    & $adb @adbPrefix shell $command
    $testExit = $LASTEXITCODE
}
finally {
    & $adb @adbPrefix shell rm -rf $stage 2>$null | Out-Null
}

if ($testExit -ne 0) {
    throw "The PanVK test run failed (exit $testExit). Share the printed host diagnostics and failing case logs."
}
Write-Host "PanVK regression tests completed successfully."
