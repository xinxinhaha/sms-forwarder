package com.dx.smsforwarder;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileWriter;
import java.util.Date;
import java.util.List;

public class MainActivity extends Activity {

    private static final int REQ_PERMS = 1;
    private static final String PKG = "com.dx.smsforwarder";

    private EditText etTargets;
    private TextView tvStatus;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etTargets = findViewById(R.id.et_targets);
        tvStatus = findViewById(R.id.tv_status);
        Button btnSave = findViewById(R.id.btn_save);
        Button btnTest = findViewById(R.id.btn_test);
        Button btnKill = findViewById(R.id.btn_kill);
        Button btnQueue = findViewById(R.id.btn_queue);
        Button btnHistory = findViewById(R.id.btn_history);
        Button btnRoot = findViewById(R.id.btn_root);

        etTargets.setText(Prefs.targets(this));
        refreshStatus();

        btnSave.setOnClickListener(v -> saveAndStart());
        btnTest.setOnClickListener(v -> testSend());
        btnKill.setOnClickListener(v -> killSelf());
        btnQueue.setOnClickListener(v -> showQueue());
        btnHistory.setOnClickListener(v -> showHistory());
        btnRoot.setOnClickListener(v -> rootKeepalive());

        requestPerms();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void requestPerms() {
        String[] perms = {
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.READ_SMS,
                Manifest.permission.POST_NOTIFICATIONS
        };
        boolean need = false;
        for (String p : perms) {
            if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) { need = true; break; }
        }
        if (need) requestPermissions(perms, REQ_PERMS);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_PERMS) return;
        refreshStatus();
    }

    private String permState() {
        String[] names = {"收短信", "发短信", "读短信", "通知"};
        String[] perms = {
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.READ_SMS,
                Manifest.permission.POST_NOTIFICATIONS
        };
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < perms.length; i++) {
            boolean ok = checkSelfPermission(perms[i]) == PackageManager.PERMISSION_GRANTED;
            sb.append(ok ? "✅" : "❌").append(names[i]).append(' ');
        }
        return sb.toString();
    }

    private void saveAndStart() {
        String t = etTargets.getText().toString().trim();
        if (t.isEmpty()) {
            Toast.makeText(this, "请先填写转发目标号码", Toast.LENGTH_SHORT).show();
            return;
        }
        getSharedPreferences("cfg", MODE_PRIVATE).edit().putString("targets", t).apply();
        Prefs.setEnabled(this, true);
        startForegroundService(new Intent(this, ForwardService.class));
        // 清除 root 守护脚本的停用标记（若有）
        new Thread(() -> {
            if (RootShell.available()) RootShell.exec("rm -f /data/local/tmp/sf_disabled");
        }).start();
        Toast.makeText(this, "已保存并启动转发", Toast.LENGTH_SHORT).show();
        refreshStatus();
    }

    private void testSend() {
        String[] ts = Prefs.targetList(this);
        if (ts.length == 0) {
            Toast.makeText(this, "请先保存目标号码", Toast.LENGTH_SHORT).show();
            return;
        }
        Sender.sendTest(this, ts[0]);
        Toast.makeText(this, "测试消息已入队，发送到 " + ts[0], Toast.LENGTH_SHORT).show();
    }

    private void killSelf() {
        Prefs.setEnabled(this, false);
        stopService(new Intent(this, ForwardService.class));
        Toast.makeText(this, "转发已停止，正在清除进程…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            // root：停用守护 + force-stop，进程不再被拉起
            if (RootShell.available()) {
                String out = RootShell.exec(
                        "touch /data/local/tmp/sf_disabled; am force-stop " + PKG);
                if (!out.contains("[ERR]") && !out.contains("[EXC]")) return;
            }
            // 无 root 兜底：禁用组件防自启，然后自杀
            try {
                getPackageManager().setComponentEnabledSetting(
                        new android.content.ComponentName(this, BootReceiver.class),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
                getPackageManager().setComponentEnabledSetting(
                        new android.content.ComponentName(this, SmsReceiver.class),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP);
            } catch (Exception ignored) { }
            android.os.Process.killProcess(android.os.Process.myPid());
        }).start();
    }

    /** 队列详情 */
    private void showQueue() {
        new Thread(() -> {
            List<Db.Entry> items = Db.listRecent(this, 50);
            StringBuilder sb = new StringBuilder();
            if (items.isEmpty()) sb.append("队列为空");
            for (Db.Entry e : items) {
                String st = e.status == 1 ? "✅已发" : e.status == 2 ? "❌放弃" : e.status == 3 ? "⏳发送中" : "⌛待发";
                sb.append(st).append(" → ").append(e.target)
                        .append(" (重试").append(e.retries).append(")\n")
                        .append("  来源: ").append(e.address)
                        .append(' ').append(android.text.format.DateFormat.format("MM-dd HH:mm", new Date(e.date)))
                        .append('\n')
                        .append("  内容: ").append(e.body.length() > 40 ? e.body.substring(0, 40) + "…" : e.body)
                        .append('\n');
                if (e.lastError != null && !e.lastError.isEmpty()) {
                    sb.append("  ⚠ ").append(e.lastError).append('\n');
                }
                sb.append('\n');
            }
            String text = sb.toString();
            runOnUiThread(() -> new AlertDialog.Builder(this)
                    .setTitle("发送队列（最近 50 条）")
                    .setMessage(text)
                    .setPositiveButton("清空已发送记录", (d, w) -> {
                        Db.get(this).getWritableDatabase()
                                .execSQL("DELETE FROM msg WHERE status=1");
                        showQueue();
                    })
                    .setNegativeButton("关闭", null)
                    .show());
        }).start();
    }

    /** 转发历史短信 */
    private void showHistory() {
        if (!Prefs.enabled(this) || Prefs.targetList(this).length == 0) {
            Toast.makeText(this, "请先保存目标号码并开启转发", Toast.LENGTH_SHORT).show();
            return;
        }
        final EditText input = new EditText(this);
        input.setHint("转发最近多少条？留空=全部历史短信");
        new AlertDialog.Builder(this)
                .setTitle("批量转发收件箱历史短信")
                .setView(input)
                .setPositiveButton("开始", (d, w) -> {
                    String s = input.getText().toString().trim();
                    final int limit;
                    try {
                        limit = s.isEmpty() ? 0 : Integer.parseInt(s);
                    } catch (NumberFormatException nfe) {
                        Toast.makeText(this, "请输入数字", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    new Thread(() -> {
                        Cursor cur = null;
                        int n = 0;
                        try {
                            Uri uri = Uri.parse("content://sms/inbox");
                            String sortOrder = limit > 0 ? "date DESC LIMIT " + limit : "date DESC";
                            cur = getContentResolver().query(uri,
                                    new String[]{"address", "body", "date"}, null, null, sortOrder);
                            while (cur != null && cur.moveToNext()) {
                                SmsReceiver.dispatch(this,
                                        cur.getString(0) == null ? "" : cur.getString(0),
                                        cur.getString(1) == null ? "" : cur.getString(1),
                                        cur.getLong(2));
                                n++;
                            }
                        } catch (Exception ex) {
                            final String err = ex.getMessage();
                            runOnUiThread(() -> Toast.makeText(this,
                                    "读取失败: " + err, Toast.LENGTH_LONG).show());
                        } finally {
                            if (cur != null) cur.close();
                        }
                        final int count = n;
                        runOnUiThread(() -> {
                            Toast.makeText(this, "已入队 " + count + " 条，开始发送", Toast.LENGTH_LONG).show();
                            refreshStatus();
                        });
                    }).start();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 一键 root 保活：授权 + 绕省电 + 自装 priv-app + 守护脚本 */
    private void rootKeepalive() {
        if (!RootShell.available()) {
            Toast.makeText(this, "❌ 无 root 权限：请先在 Magisk 中授权本应用", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, "正在执行 root 保活配置…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            // 1. 写脚本到 app 私有目录（避免长命令转义）
            String script = buildKeepaliveScript();
            try {
                File f = new File(getFilesDir(), "keepalive.sh");
                FileWriter w = new FileWriter(f);
                w.write(script);
                w.close();
            } catch (Exception ex) {
                showResult("写脚本失败: " + ex.getMessage());
                return;
            }
            // 2. root 执行
            String out = RootShell.exec("sh " + getFilesDir().getAbsolutePath() + "/keepalive.sh");
            showResult(out.isEmpty() ? "（无输出）" : out);
        }).start();
    }

    private String buildKeepaliveScript() {
        String apkPath = getApplicationInfo().sourceDir;
        return "#!/system/bin/sh\n"
                + "PKG=" + PKG + "\n"
                + "MOD=/data/adb/modules/smsforwarder_privapp\n"
                + "echo '[1/5] grant permissions...'\n"
                + "pm grant $PKG android.permission.RECEIVE_SMS\n"
                + "pm grant $PKG android.permission.SEND_SMS\n"
                + "pm grant $PKG android.permission.READ_SMS\n"
                + "pm grant $PKG android.permission.POST_NOTIFICATIONS\n"
                + "echo '[2/5] battery/doze whitelist...'\n"
                + "dumpsys deviceidle whitelist +$PKG\n"
                + "cmd appops set $PKG RUN_IN_BACKGROUND ignore\n"
                + "cmd appops set $PKG RUN_ANY_IN_BACKGROUND ignore\n"
                + "cmd appops set $PKG START_FOREGROUND ignore\n"
                + "rm -f /data/local/tmp/sf_disabled\n"
                + "echo '[3/5] install priv-app module...'\n"
                + "mkdir -p $MOD/system/priv-app/SmsForwarder $MOD/system/etc/permissions\n"
                + "cp " + apkPath + " $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk\n"
                + "chmod 644 $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk\n"
                + "chown root:root $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk\n"
                + "chcon u:object_r:system_file:s0 $MOD/system/priv-app/SmsForwarder/SmsForwarder.apk\n"
                + "cat > $MOD/system/etc/permissions/privapp-permissions-smsforwarder.xml << 'XEOF'\n"
                + "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n"
                + "<permissions>\n"
                + "  <privapp-permissions package=\"com.dx.smsforwarder\">\n"
                + "    <permission name=\"android.permission.RECEIVE_SMS\" />\n"
                + "    <permission name=\"android.permission.SEND_SMS\" />\n"
                + "    <permission name=\"android.permission.READ_SMS\" />\n"
                + "    <permission name=\"android.permission.RECEIVE_BOOT_COMPLETED\" />\n"
                + "    <permission name=\"android.permission.FOREGROUND_SERVICE\" />\n"
                + "    <permission name=\"android.permission.POST_NOTIFICATIONS\" />\n"
                + "  </privapp-permissions>\n"
                + "</permissions>\n"
                + "XEOF\n"
                + "chmod 644 $MOD/system/etc/permissions/privapp-permissions-smsforwarder.xml\n"
                + "chcon u:object_r:system_file:s0 $MOD/system/etc/permissions/privapp-permissions-smsforwarder.xml\n"
                + "cat > $MOD/module.prop << 'XEOF'\n"
                + "id=smsforwarder_privapp\n"
                + "name=SmsForwarder PrivApp\n"
                + "version=1.1\n"
                + "versionCode=2\n"
                + "author=Dx\n"
                + "description=SMS Forwarder persistent priv-app + watch daemon\n"
                + "XEOF\n"
                + "echo '[4/5] write watch daemon (service.sh)...'\n"
                + "cat > $MOD/service.sh << 'XEOF'\n"
                + "#!/system/bin/sh\n"
                + "PKG=com.dx.smsforwarder\n"
                + "(while true; do\n"
                + "  if ! pidof $PKG > /dev/null; then\n"
                + "    if [ ! -f /data/local/tmp/sf_disabled ]; then\n"
                + "      am start-foreground-service -n $PKG/com.dx.smsforwarder.ForwardService\n"
                + "    fi\n"
                + "  fi\n"
                + "  sleep 30\n"
                + "done) &\n"
                + "XEOF\n"
                + "chmod 755 $MOD/service.sh\n"
                + "chown root:root $MOD/service.sh\n"
                + "echo '[5/5] done'\n"
                + "echo ROOT_KEEPALIVE_OK\n";
    }

    private void showResult(String text) {
        runOnUiThread(() -> new AlertDialog.Builder(this)
                .setTitle("root 保活配置结果")
                .setMessage(text.contains("ROOT_KEEPALIVE_OK")
                        ? "✅ 配置完成！请重启手机使 priv-app + 守护进程生效。\n\n重启后：\n1. 打开本 App 点「保存并开启转发」\n2. MyOS 设置里如有「自启动管理」，把本应用也设为允许（双保险）\n\n" + text
                        : "❌ 未完成，输出如下：\n\n" + text)
                .setPositiveButton("知道了", null)
                .show());
    }

    private void refreshStatus() {
        boolean en = Prefs.enabled(this);
        String[] ts = Prefs.targetList(this);
        int pending = Db.pendingCount(this);
        int failed = Db.failedCount(this);
        String s = (en ? "✅ 转发已开启" : "⛔ 转发未开启")
                + (ts.length == 0 ? "（未配置目标号码）" : "（目标：" + Prefs.targets(this) + "）")
                + "\n权限：" + permState();
        if (pending > 0) s += "\n待发送队列：" + pending + " 条（点「查看队列」看详情/失败原因）";
        if (failed > 0) s += "\n❌ 彻底失败：" + failed + " 条";
        tvStatus.setText(s);
    }
}
