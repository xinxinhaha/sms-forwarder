#!/system/bin/sh
# Run on phone with root: sh /data/local/tmp/sf_install.sh
set -e
MOD=/data/adb/modules/smsforwarder_privapp
PKG=com.dx.smsforwarder

echo "[1/6] Stop app if running..."
am force-stop $PKG 2>/dev/null || true

echo "[2/6] Create Magisk module dir (systemless, reboot to mount)..."
mkdir -p $MOD/system/priv-app/SmsForwarder
mkdir -p $MOD/system/etc/permissions

echo "[3/6] Install APK into priv-app..."
cp /data/local/tmp/sf.apk $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk
chmod 644 $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk
chown root:root $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk
chcon u:object_r:system_file:s0 $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk

echo "[4/6] Install privapp-permissions..."
cp /data/local/tmp/sfperm.xml $MOD/system/etc/permissions/privapp-permissions-smsforwarder.xml
chmod 644 $MOD/system/etc/permissions/privapp-permissions-smsforwarder.xml
chcon u:object_r:system_file:s0 $MOD/system/etc/permissions/privapp-permissions-smsforwarder.xml

echo "[5/6] Whitelist battery optimization (Doze)..."
dumpsys deviceidle whitelist +$PKG || true
settings put global device_idle_constants 2>/dev/null || true

echo "[6/6] Grant runtime permissions..."
pm grant $PKG android.permission.RECEIVE_SMS
pm grant $PKG android.permission.SEND_SMS
pm grant $PKG android.permission.READ_SMS
pm grant $PKG android.permission.POST_NOTIFICATIONS

echo "DONE. Reboot to activate priv-app (persistent)."
