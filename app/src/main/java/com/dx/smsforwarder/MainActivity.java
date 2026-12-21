package com.dx.smsforwarder;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {

    private static final int REQ_PERMS = 1;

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

        etTargets.setText(Prefs.targets(this));
        refreshStatus();

        btnSave.setOnClickListener(v -> saveAndStart());
        btnTest.setOnClickListener(v -> testSend());
        btnKill.setOnClickListener(v -> killSelf());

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
        boolean all = true;
        for (int r : results) if (r != PackageManager.PERMISSION_GRANTED) all = false;
        if (!all) {
            tvStatus.setText("⚠ 短信权限未全部授予，转发不会生效！\n若授权失败，请用安装脚本里的 root 授权命令。");
        }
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
            // root 直接 force-stop：进程不再被拉起
            try {
                Process p = Runtime.getRuntime().exec(
                        new String[]{"su", "-c", "am force-stop com.dx.smsforwarder"});
                int code = p.waitFor();
                if (code == 0) return; // 成功，进程已被杀
            } catch (Exception ignored) { }
            // 无 root 兜底：禁用组件防自启，然后自杀（重启设备后也不会转发）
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

    private void refreshStatus() {
        boolean en = Prefs.enabled(this);
        String[] ts = Prefs.targetList(this);
        int pending = Db.pendingCount(this);
        int failed = Db.failedCount(this);
        String s = en ? "✅ 转发已开启" : "⛔ 转发未开启";
        if (ts.length == 0) s += "（未配置目标号码）";
        else s += "（目标：" + Prefs.targets(this) + "）";
        if (pending > 0) s += "\n待发送队列：" + pending + " 条";
        if (failed > 0) s += "\n❌ 彻底失败：" + failed + " 条";
        tvStatus.setText(s);
    }
}
