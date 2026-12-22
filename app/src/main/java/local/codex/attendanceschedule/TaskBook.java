package local.codex.attendanceschedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import java.io.*;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class TaskBook {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private TaskBook() {}

    static final class Entry {
        final String id, status, detail, image, hash;
        final long due, started, updated;
        Entry(String key, String stored) {
            id = key;
            String[] fields = stored.split("\\t", -1);
            due = Long.parseLong(key.substring(1));
            started = Long.parseLong(fields[0]);
            updated = Long.parseLong(fields[1]);
            status = fields[2];
            detail = fields[3];
            image = fields[4];
            hash = fields[5];
        }
        LocalDate day() { return ScheduleTimes.day(due, ScheduleController.ZONE); }
        String period() { return id.startsWith("T") ? "测试" : id.startsWith("A") ? "上班" : "下班"; }
        String state() {
            if (status.equals("RUN") && System.currentTimeMillis() - updated > 420000) return "VERIFY";
            return status;
        }
    }

    static String id(Context context, long due, boolean test) {
        return (test ? "T" : ScheduleController.isEveningSlot(context,due) ? "P" : "A") + due;
    }

    private static SharedPreferences book(Context context) {
        return context.getSharedPreferences("task-book", Context.MODE_PRIVATE);
    }

    private static String key(boolean test) { return test ? "test" : "formal"; }
    static String current(Context context, boolean test) {
        return book(context).getString(key(test), "");
    }

    static Entry find(Context context, String id) {
        if (!Planner.validId(id)) return null;
        String raw = book(context).getString(id,null);
        if (raw == null) return null;
        try { return new Entry(id,raw); }
        catch (RuntimeException invalid) { return null; }
    }

    static List<Entry> list(Context context) {
        List<Entry> entries = new ArrayList<>();
        for (String id : book(context).getAll().keySet()) {
            Entry entry = find(context,id);
            if (entry != null) entries.add(entry);
        }
        entries.sort((a,b) -> Long.compare(b.due, a.due));
        return entries;
    }

    static synchronized void begin(Context c, long due, boolean test) {
        String id = id(c,due,test);
        long time = System.currentTimeMillis();
        book(c).edit().putString(key(test), id)
                .putString(id, time + "\t" + time + "\tRUN\t任务已启动\t\t").commit();
    }

    static void failure(Context c, long due, String reason) {
        String id = id(c,due,false);
        if (find(c,id) == null) begin(c,due,false);
        result(c,id,"ERROR",reason);
    }

    static synchronized void result(Context c, String id, String state, String message) {
        Entry entry = find(c,id);
        if (entry != null) write(c,entry,state,message,entry.image,entry.hash);
    }

    private static void write(Context c, Entry entry, String state, String message, String image, String digest) {
        String record = entry.started + "\t" + System.currentTimeMillis() + "\t" + state + "\t"
                + message.replace('\t',' ') + "\t" + image + "\t" + digest;
        book(c).edit().putString(entry.id,record).commit();
    }

    static void shareResult(Context c, boolean proof, Uri image, String status, String message) {
        Entry entry = find(c,current(c,!proof));
        if (entry != null && image.toString().equals(entry.image)) result(c,entry.id,status,message);
    }

    // Keep the archive independent of the screenshot URI used for automatic sharing.
    static void captured(Context context, String id, Uri uri, boolean send, String message) {
        Context c = context.getApplicationContext();
        Entry entry = find(c,id);
        if (entry == null) return;
        String digest = ShareCheckpoint.hash(c,uri);
        write(c,entry,send ? "RUN" : "SAVED",message,uri.toString(),digest == null ? "" : digest);
        if (digest == null) {
            RunLog.write(c,"归档","无法校验图片，未归档。");
            return;
        }
        IO.execute(() -> {
            File target = file(c,id);
            File temp = new File(target.getPath() + ".tmp");
            try {
                File folder = target.getParentFile();
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException();
                try (InputStream source = c.getContentResolver().openInputStream(uri);
                     FileOutputStream output = new FileOutputStream(temp)) {
                    if (source == null) throw new IOException();
                    byte[] buffer = new byte[32768];
                    int read;
                    while ((read = source.read(buffer)) != -1) output.write(buffer,0,read);
                }
                if (!digest.equals(checksum(temp)) || !temp.renameTo(target)) throw new IOException();
            } catch (Exception ex) {
                temp.delete();
                RunLog.write(c,"归档","保存副本失败，系统相册原图不受影响。");
                RunLog.alert(c,"截图归档失败，请检查可用空间和相册。");
            }
        });
    }

    static File file(Context c,String id) {
        if (!Planner.validId(id)) throw new IllegalArgumentException();
        return new File(new File(c.getFilesDir(),"task-images"), id + ".jpg");
    }

    private static String checksum(File f) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (FileInputStream in = new FileInputStream(f)) {
            byte[] b = new byte[32768];
            int n;
            while ((n = in.read(b)) != -1) digest.update(b,0,n);
        }
        return Base64.encodeToString(digest.digest(),Base64.NO_WRAP);
    }

    static boolean verified(Context c,Entry entry) {
        if (entry == null || entry.hash.isEmpty()) return false;
        try { return entry.hash.equals(checksum(file(c, entry.id))); }
        catch (Exception invalid) { return false; }
    }

    static int retention(Context c) { return book(c).getInt("retention",0); }

    static void retention(Context c, int days) {
        book(c).edit().putInt("retention",days).commit();
        cleanup(c);
    }

    static void cleanup(Context context) {
        Context c = context.getApplicationContext();
        if (retention(c) == 0) return;
        IO.execute(() -> {
            long today = LocalDate.now(ScheduleController.ZONE).toEpochDay();
            int removed = 0;
            for (Entry entry : list(c)) {
                if (entry.image.isEmpty() || !Planner.expired(retention(c), today, entry.day().toEpochDay())) continue;
                File f = file(c,entry.id);
                if (f.isFile() && f.delete()) removed++;
            }
            if (removed > 0) RunLog.write(c,"归档","已清理 " + removed + " 张过期副本。");
        });
    }
}
