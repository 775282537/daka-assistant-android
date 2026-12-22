package local.codex.attendanceschedule;

import android.app.AlarmManager;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobParameters;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

import java.util.List;

public final class HealthCheck extends JobService {
    static final String PRE = "local.codex.attendanceschedule.PREFLIGHT";
    static final String BACKUP = "local.codex.attendanceschedule.BACKUP";
    static final String PRESENT = "local.codex.attendanceschedule.PRESENT";
    static final String EXPIRED = "local.codex.attendanceschedule.EXPIRED";
    private static final int JOB = 20;

    static boolean online(Context context) {
        try {
            ConnectivityManager manager = context.getSystemService(ConnectivityManager.class);
            NetworkCapabilities caps = manager.getNetworkCapabilities(manager.getActiveNetwork());
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        } catch (RuntimeException ignored) { return false; }
    }

    static void plan(Context context, long due) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (!ScheduleController.isEnabled(context)) {
            scheduler.cancel(JOB);
            for (String key : new String[]{PRE, BACKUP, PRESENT, EXPIRED}) cancel(context, key);
            context.getSystemService(NotificationManager.class).cancel(37);
            return;
        }
        if (scheduler.getPendingJob(JOB) == null) {
            int result = scheduler.schedule(new JobInfo.Builder(JOB, new ComponentName(context, HealthCheck.class))
                    .setPeriodic(30 * 60_000L).setPersisted(true).build());
            if (result == JobScheduler.RESULT_FAILURE) RunLog.write(context, "巡检", "系统未接受周期检查。");
        }
        if (due <= 0) {
            cancel(context, PRE);
            cancel(context, BACKUP);
            return;
        }
        if (Reliability.preflight(due) > System.currentTimeMillis())
            set(context, PRE, due, Reliability.preflight(due));
        else cancel(context, PRE);
        set(context, BACKUP, due, Reliability.backup(due));
    }

    static void watchPresentation(Context context, long due) {
        long now = System.currentTimeMillis();
        if (now < Reliability.backup(due)) set(context, PRESENT, due, Reliability.backup(due));
        set(context, EXPIRED, due, due + 61_000);
    }

    static void endPresentation(Context context) {
        cancel(context, PRESENT);
        cancel(context, EXPIRED);
    }

    private static PendingIntent operation(Context context, String action, long due, int flags) {
        return PendingIntent.getBroadcast(context, 50, new Intent(context, AlarmReceiver.class)
                .setAction(action).putExtra(ScheduleController.EXTRA_DUE, due), flags | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void cancel(Context context, String action) {
        PendingIntent pending = operation(context, action, 0, PendingIntent.FLAG_NO_CREATE);
        if (pending != null) {
            context.getSystemService(AlarmManager.class).cancel(pending);
            pending.cancel();
        }
    }

    private static void set(Context context, String action, long due, long at) {
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        PendingIntent pending = operation(context, action, due, PendingIntent.FLAG_UPDATE_CURRENT);
        try {
            if (PRE.equals(action) || EXPIRED.equals(action)) {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending);
            } else {
                alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(at, ScheduleController.statusIntent(context)), pending);
            }
        } catch (SecurityException error) {
            RunLog.write(context, "巡检", "系统拒绝辅助闹钟 " + action);
            RunLog.alert(context, "请检查闹钟权限。");
        }
    }

    static void inspect(Context context, boolean before) {
        TaskBook.cleanup(context);
        if (!ScheduleController.isEnabled(context)) return;
        ScheduleService.update(context);
        if (!AttendanceEvidence.isBusy() && !WeChatImageSender.isBusy())
            AttendanceNavigationService.restoreShareCapture();
        WeChatImageSender.recover(context);
        long now = System.currentTimeMillis();
        long due = ScheduleController.nextScheduled(context);
        if (due == 0 || due > now + 5000 || now - due >= 60000) ScheduleController.reschedule(context);
        ScheduleController.expirePresentation(context);
        DeviceStatus device = new DeviceStatus(context);
        List<String> issues = device.issues;
        String label = before ? "打卡前预检" : "定时巡检";
        String result = issues.isEmpty() ? "服务与权限正常，已核对定时计划。" : String.join("、", issues);
        android.content.SharedPreferences prefs = context.getSharedPreferences("health", MODE_PRIVATE);
        prefs.edit().putLong("checked", now).apply();
        boolean changed = !result.equals(prefs.getString("last",""));
        if (before || !result.equals(prefs.getString("last", "")) || now - prefs.getLong("logged", 0) >= 21600000) {
            RunLog.write(context, label, result);
            prefs.edit().putString("last", result).putLong("logged", now).apply();
        }
        if (issues.isEmpty()) context.getSystemService(NotificationManager.class).cancel(37);
        else if (before || changed) {
            RunLog.notify(context, 37, label + " · " + device.label(), result);
        }
    }

    @Override public boolean onStartJob(JobParameters params) {
        inspect(this, false);
        return false;
    }

    @Override public boolean onStopJob(JobParameters params) { return false; }
}
