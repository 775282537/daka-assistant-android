package local.codex.attendanceschedule;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Base64;

import java.io.InputStream;
import java.security.MessageDigest;

// One outstanding production image. Tests never write to this slot.
final class ShareCheckpoint {
    final Uri uri;
    final long created;
    final String digest;
    final String record;
    int round;
    boolean submitted;
    long nextTry;

    private ShareCheckpoint(Uri uri, long created, String digest, String record) {
        this.record = record;
        this.uri = uri;
        this.created = created;
        this.digest = digest;
    }

    static ShareCheckpoint create(Context context, Uri image, boolean proof) {
        String hash = hash(context, image);
        String record = TaskBook.current(context,!proof);
        TaskBook.Entry entry = TaskBook.find(context,record);
        if (entry == null || !entry.image.equals(image.toString())
                || !Planner.bound(record,entry.id,proof,hash,entry.hash)) return null;
        return new ShareCheckpoint(image, System.currentTimeMillis(), hash,record);
    }

    static ShareCheckpoint load(Context context) {
        SharedPreferences prefs = prefs(context);
        String image = prefs.getString("image", "");
        if (image.isEmpty()) return null;
        ShareCheckpoint task = new ShareCheckpoint(Uri.parse(image), prefs.getLong("time", 0),
                prefs.getString("sha256", ""), prefs.getString("record",""));
        task.round = prefs.getInt("round", 0);
        task.submitted = prefs.getBoolean("submitted", false);
        task.nextTry = prefs.getLong("next", 0);
        return task;
    }

    boolean save(Context context) {
        return prefs(context).edit().putString("record",record).putString("image", uri.toString()).putLong("time", created)
                .putString("sha256", digest).putBoolean("submitted", submitted)
                .putInt("round", round).putLong("next", nextTry).commit();
    }

    static void clear(Context context) {
        prefs(context).edit().clear().commit();
    }

    long age() { return System.currentTimeMillis() - created; }

    boolean matches(Context context, boolean proof) {
        TaskBook.Entry entry = TaskBook.find(context,record);
        return entry != null && Planner.bound(record,TaskBook.current(context,!proof),proof,digest,entry.hash)
                && entry.image.equals(uri.toString()) && AttendanceEvidence.isCurrent(context, uri, proof)
                && digest.equals(hash(context, uri));
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("pending-wechat-share", Context.MODE_PRIVATE);
    }

    static String hash(Context context, Uri uri) {
        try (InputStream in = context.getContentResolver().openInputStream(uri)) {
            if (in == null) return null;
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[32768];
            int n;
            while ((n = in.read(buffer)) != -1) digest.update(buffer, 0, n);
            return Base64.encodeToString(digest.digest(), Base64.NO_WRAP);
        } catch (Exception error) { return null; }
    }
}
