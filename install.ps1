# SmsForwarder one-click install (PC side, requires: USB debugging on, Magisk root on phone)
# Usage: powershell -ExecutionPolicy Bypass -File install.ps1
$ErrorActionPreference = "Stop"

$ADB = Join-Path $PSScriptRoot "..\android-env\sdk\platform-tools\adb.exe"
if (-not (Test-Path $ADB)) { $ADB = "adb" }

Write-Host "[1/6] Checking device..."
& $ADB wait-for-device
& $ADB get-state

Write-Host "[2/6] Installing APK (data version, for first-time config)..."
& $ADB install -r (Join-Path $PSScriptRoot "SmsForwarder.apk")

Write-Host "[3/6] Granting runtime permissions..."
$PKG = "com.dx.smsforwarder"
& $ADB shell pm grant $PKG android.permission.RECEIVE_SMS
& $ADB shell pm grant $PKG android.permission.SEND_SMS
& $ADB shell pm grant $PKG android.permission.READ_SMS
& $ADB shell pm grant $PKG android.permission.POST_NOTIFICATIONS

Write-Host "[4/6] Pushing priv-app files..."
& $ADB push (Join-Path $PSScriptRoot "SmsForwarder.apk") /data/local/tmp/sf.apk
& $ADB push (Join-Path $PSScriptRoot "privapp-permissions-smsforwarder.xml") /data/local/tmp/sfperm.xml
& $ADB push (Join-Path $PSScriptRoot "module.prop") /data/local/tmp/sf_module.prop

Write-Host "[5/6] Running root installer on phone..."
$SH = Join-Path $PSScriptRoot "sf_install_phone.sh"
& $ADB push $SH /data/local/tmp/sf_install.sh
& $ADB shell "su -c 'sh /data/local/tmp/sf_install.sh'"
if ($LASTEXITCODE -ne 0) { throw "Root install failed - check Magisk superuser prompt on phone" }
# put module.prop into module dir
& $ADB shell "su -c 'cp /data/local/tmp/sf_module.prop /data/adb/modules/smsforwarder_privapp/module.prop && chmod 644 /data/adb/modules/smsforwarder_privapp/module.prop'"

Write-Host "[6/6] Rebooting phone to activate priv-app (persistent, unkillable)..."
& $ADB reboot
Write-Host "DONE. After reboot: open SmsForwarder app, set target number, tap 'Save & Start'."
Write-Host "Verify persistent: adb shell dumpsys activity processes | findstr smsforwarder  (look for 'persistent')"
