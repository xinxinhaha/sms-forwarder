package com.dx.smsforwarder;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

/** 发送队列：SQLite 持久化，断电/重启不丢，失败自动退避重试 */
public class Db extends SQLiteOpenHelper {

    public static class Entry {
        public long id, date;
        public String address, target, body, lastError;
        public int status, retries, parts, partsOk;
    }

    private static Db inst;

    public static synchronized Db get(Context c) {
        if (inst == null) inst = new Db(c.getApplicationContext());
        return inst;
    }

    private Db(Context c) { super(c, "forward.db", null, 2); }

    @Override
    public void onCreate(SQLiteDatabase db) {
        // status: 0=pending 1=sent 2=gave up 3=sending
        db.execSQL("CREATE TABLE msg(id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "address TEXT, body TEXT, date INTEGER, target TEXT,"
                + "status INTEGER DEFAULT 0, retries INTEGER DEFAULT 0,"
                + "next_retry INTEGER DEFAULT 0, parts INTEGER DEFAULT 1, parts_ok INTEGER DEFAULT 0,"
                + "last_error TEXT DEFAULT '')");
        // 全量转发去重：同一来源短信 + 同一目标 只入队一次
        db.execSQL("CREATE UNIQUE INDEX idx_dedup ON msg(address, body, date, target)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int o, int n) {
        if (o < 2) {
            db.execSQL("ALTER TABLE msg ADD COLUMN last_error TEXT DEFAULT ''");
        }
    }

    /** 入队，重复返回 -1 */
    public static long enqueue(Context c, String address, String body, long date, String target) {
        ContentValues v = new ContentValues();
        v.put("address", address);
        v.put("body", body);
        v.put("date", date);
        v.put("target", target);
        try {
            return get(c).getWritableDatabase()
                    .insertWithOnConflict("msg", null, v, SQLiteDatabase.CONFLICT_IGNORE);
        } catch (Exception e) {
            return -1;
        }
    }

    public static Entry nextPending(Context c) {
        Cursor cur = null;
        try {
            cur = get(c).getReadableDatabase().rawQuery(
                    "SELECT id, address, target, body, date, retries, parts, parts_ok FROM msg"
                            + " WHERE status=0 AND next_retry<=? ORDER BY id LIMIT 1",
                    new String[]{String.valueOf(System.currentTimeMillis())});
            if (cur != null && cur.moveToFirst()) {
                Entry e = new Entry();
                e.id = cur.getLong(0);
                e.address = cur.getString(1);
                e.target = cur.getString(2);
                e.body = cur.getString(3);
                e.date = cur.getLong(4);
                e.retries = cur.getInt(5);
                e.parts = cur.getInt(6);
                e.partsOk = cur.getInt(7);
                return e;
            }
            return null;
        } finally {
            if (cur != null) cur.close();
        }
    }

    private static void update(Context c, ContentValues v, long id) {
        get(c).getWritableDatabase().update("msg", v, "id=?", new String[]{String.valueOf(id)});
    }

    public static void markSending(Context c, long id, int parts) {
        ContentValues v = new ContentValues();
        v.put("status", 3);
        v.put("parts", parts);
        v.put("parts_ok", 0);
        // 30 秒内无回执视为发送卡死，允许周期任务恢复
        v.put("next_retry", System.currentTimeMillis() + 30_000L);
        update(c, v, id);
    }

    public static void markSent(Context c, long id) {
        ContentValues v = new ContentValues();
        v.put("status", 1);
        update(c, v, id);
    }

    /** 单片回执成功，累计到 parts 则整条成功；返回是否已凑齐 */
    public static boolean countPartOk(Context c, long id, int parts) {
        get(c).getWritableDatabase()
                .execSQL("UPDATE msg SET parts_ok=parts_ok+1 WHERE id=? AND status=3",
                        new Object[]{id});
        Cursor cur = null;
        try {
            cur = get(c).getReadableDatabase().rawQuery(
                    "SELECT parts_ok FROM msg WHERE id=?", new String[]{String.valueOf(id)});
            return cur.moveToFirst() && cur.getInt(0) >= parts;
        } finally {
            if (cur != null) cur.close();
        }
    }

    /** 重试：指数退避 1m → 2m → 4m ... 最长 6h；超过 12 次放弃 */
    public static void retry(Context c, long id) {
        Cursor cur = null;
        try {
            cur = get(c).getReadableDatabase().rawQuery(
                    "SELECT retries FROM msg WHERE id=?", new String[]{String.valueOf(id)});
            if (!cur.moveToFirst()) return;
            int retries = cur.getInt(0);
            ContentValues v = new ContentValues();
            if (retries >= 12) {
                v.put("status", 2);
            } else {
                long backoff = Math.min(60_000L << retries, 6 * 3600_000L);
                v.put("status", 0);
                v.put("retries", retries + 1);
                v.put("next_retry", System.currentTimeMillis() + backoff);
            }
            update(c, v, id);
        } finally {
            if (cur != null) cur.close();
        }
    }

    /** 记录最近失败原因，供队列详情诊断 */
    public static void setLastError(Context c, long id, String err) {
        ContentValues v = new ContentValues();
        v.put("last_error", err == null ? "" : err);
        update(c, v, id);
    }

    /** 队列详情：最近 limit 条（含已发/失败） */
    public static java.util.List<Entry> listRecent(Context c, int limit) {
        java.util.List<Entry> out = new java.util.ArrayList<>();
        Cursor cur = null;
        try {
            cur = get(c).getReadableDatabase().rawQuery(
                    "SELECT id, address, target, body, date, status, retries, last_error"
                            + " FROM msg ORDER BY id DESC LIMIT " + limit, null);
            while (cur != null && cur.moveToNext()) {
                Entry e = new Entry();
                e.id = cur.getLong(0);
                e.address = cur.getString(1);
                e.target = cur.getString(2);
                e.body = cur.getString(3);
                e.date = cur.getLong(4);
                e.status = cur.getInt(5);
                e.retries = cur.getInt(6);
                e.lastError = cur.getString(7);
                out.add(e);
            }
        } finally {
            if (cur != null) cur.close();
        }
        return out;
    }

    /** 恢复卡死的 sending 状态（回执丢失） */
    public static void recoverStale(Context c) {
        get(c).getWritableDatabase().execSQL(
                "UPDATE msg SET status=0 WHERE status=3 AND next_retry<=?",
                new Object[]{System.currentTimeMillis()});
    }

    public static int pendingCount(Context c) {
        Cursor cur = null;
        try {
            cur = get(c).getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM msg WHERE status=0 OR status=3", null);
            return cur.moveToFirst() ? cur.getInt(0) : 0;
        } finally {
            if (cur != null) cur.close();
        }
    }

    public static int failedCount(Context c) {
        Cursor cur = null;
        try {
            cur = get(c).getReadableDatabase().rawQuery(
                    "SELECT COUNT(*) FROM msg WHERE status=2", null);
            return cur.moveToFirst() ? cur.getInt(0) : 0;
        } finally {
            if (cur != null) cur.close();
        }
    }
}
