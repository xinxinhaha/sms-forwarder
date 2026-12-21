package com.dx.smsforwarder;

import android.content.Context;
import android.content.SharedPreferences;

public class Prefs {
    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    public static String targets(Context c) { return sp(c).getString("targets", ""); }

    public static String[] targetList(Context c) {
        String t = targets(c).trim();
        if (t.isEmpty()) return new String[0];
        return t.split("[,;，；\\s]+");
    }

    public static boolean enabled(Context c) { return sp(c).getBoolean("enabled", false); }
    public static void setEnabled(Context c, boolean v) { sp(c).edit().putBoolean("enabled", v).apply(); }

    /** 已扫描过的收件箱最大 date，ContentObserver 只转发其后的新短信 */
    public static long lastSeen(Context c) { return sp(c).getLong("last_seen", 0); }
    public static void setLastSeen(Context c, long v) { sp(c).edit().putLong("last_seen", v).apply(); }
}
