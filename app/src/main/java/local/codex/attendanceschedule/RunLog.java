package local.codex.attendanceschedule;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.TreeMap;

final class RunLog {
    private static final String CHANNEL = "run-attention";
    static final String HEALTH = "local.codex.attendanceschedule.HEALTH";
    static final String SHOW = "local.codex.attendanceschedule.LOG";
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static long cleanedDay = -1;

    private RunLog() {}

    static void step(Context context, boolean test, String message) {
        write(context, test ? "测试" : "定时", message);
    }

    static synchronized void write(Context context, String kind, String message) {
        ZonedDateTime now = ZonedDateTime.now(ScheduleController.ZONE);
        String line = CLOCK.format(now) + "  " + kind + " · " + message + "\n";
        Log.i(ScheduleController.TAG, line.trim());
        File folder = new File(context.getFilesDir(), "run-log");
        if (!folder.isDirectory() && !folder.mkdirs()) return;
        long today = now.toLocalDate().toEpochDay();
        if (today != cleanedDay) {
            days(context);
            cleanedDay = today;
        }
        try (FileOutputStream out = new FileOutputStream(new File(folder, Long.toString(today)), true)) {
            out.write(line.getBytes(StandardCharsets.UTF_8));
        } catch (IOException e) {
            Log.w(ScheduleController.TAG, "Cannot append run log", e);
        }
    }

    static TreeMap<LocalDate,File> days(Context context) {
        TreeMap<LocalDate,File> days = new TreeMap<>();
        File[] files = new File(context.getFilesDir(), "run-log").listFiles();
        long today = LocalDate.now(ScheduleController.ZONE).toEpochDay();
        if (files != null) for (File file : files) {
            try {
                long day = Long.parseLong(file.getName());
                if (Reliability.kept(today, day)) days.put(LocalDate.ofEpochDay(day), file);
                else if (day < today) file.delete();
            } catch (NumberFormatException ignored) {}
        }
        return days;
    }

    static String read(File file) {
        try {
            return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8).trim();
        } catch (IOException e) { return "无法读取这一天的记录。"; }
    }

    static void alert(Context context, String reason) {
        notify(context, 36, "任务需要核对", reason);
    }

    static void notify(Context context, int id, String title, String reason) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, "任务异常和预检", NotificationManager.IMPORTANCE_DEFAULT));
        Intent target = new Intent(context, MainActivity.class).setAction(id == 37 ? HEALTH : SHOW);
        TaskBook.Entry last = TaskBook.find(context,TaskBook.current(context,false));
        boolean linked = id == 36 && last != null && last.detail.equals(reason)
                && System.currentTimeMillis() - last.updated < 60000;
        if (linked) {
            target.putExtra("record",last.id).setIdentifier(last.id);
            title = last.period() + " · " + ("VERIFY".equals(last.status) ? "发送待核对" : "任务异常");
            reason = DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(ScheduleController.ZONE)
                    .format(java.time.Instant.ofEpochMilli(last.due)) + "  " + reason;
        }
        PendingIntent details = PendingIntent.getActivity(context, id + 100, target,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification.Builder alert = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_alert).setContentTitle(title)
                .setContentText(reason).setStyle(new Notification.BigTextStyle().bigText(reason))
                .setContentIntent(details).setAutoCancel(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_PRIVATE);
        alert.addAction(new Notification.Action.Builder(null,
                id == 37 ? "检查状态" : linked ? "查看任务" : "查看日志",details).build());
        manager.notify(linked ? last.id : null, id, alert.build());
    }
}
