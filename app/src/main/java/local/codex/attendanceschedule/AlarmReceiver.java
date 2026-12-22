package local.codex.attendanceschedule;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

public final class AlarmReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action) || Intent.ACTION_TIME_CHANGED.equals(action)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(action) || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            Log.i(ScheduleController.TAG, "restoring schedule from " + action);
            RunLog.write(context, "系统", "恢复定时计划 · " + action.substring(action.lastIndexOf('.') + 1));
            ScheduleController.restoreSchedule(context);
            ScheduleController.restorePresentation(context);
            RefreshJob.ensureScheduled(context);
            ScheduleService.update(context);
            return;
        }
        long due = intent.getLongExtra(ScheduleController.EXTRA_DUE, 0);
        long now = System.currentTimeMillis();
        boolean test = intent.getBooleanExtra(ScheduleController.EXTRA_TEST, false);
        if (HealthCheck.PRE.equals(action)) {
            if (due == ScheduleController.nextScheduled(context) && now >= Reliability.preflight(due) && now < due)
                HealthCheck.inspect(context, true);
            return;
        }
        if (HealthCheck.EXPIRED.equals(action)) {
            ScheduleController.expirePresentation(context);
            return;
        }
        if (HealthCheck.PRESENT.equals(action)) {
            if (!ScheduleController.mayPresent(context, false, due)) {
                ScheduleController.expirePresentation(context);
                return;
            }
            RunLog.step(context, false, "任务尚未启动，再次请求唤醒。");
        } else {
            boolean backup = HealthCheck.BACKUP.equals(action);
            if (backup) {
                if (now < Reliability.backup(due) || due != ScheduleController.nextScheduled(context)) return;
                RunLog.step(context, false, "主闹钟未送达，检查备用任务。");
            } else if (!ScheduleController.ACTION_ALARM.equals(action)) return;
            if (!ScheduleController.receiveAlarm(context, test, due)) return;
        }
        if (!ScheduleController.notificationsReady(context)) {
            ScheduleController.presentationFailed(context, test, due, "闹钟已触发，请允许本工具发送通知及显示横幅。");
            return;
        }

        PowerManager power = context.getSystemService(PowerManager.class);
        boolean interactive = power.isInteractive();
        Log.i(ScheduleController.TAG, (test ? "test" : "production") + " received delayMs="
                + (System.currentTimeMillis() - due) + " interactive=" + interactive);

        Intent launch = new Intent(context, LaunchActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(ScheduleController.EXTRA_TEST, test)
                .putExtra(ScheduleController.EXTRA_DUE, due)
                .putExtra(ScheduleController.EXTRA_SCREEN_WAS_ON, interactive);
        PendingIntent display = PendingIntent.getActivity(context, ScheduleController.notificationId(test), launch,
                PendingIntent.FLAG_CANCEL_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        boolean wakeOnly = test && !ScheduleController.isNavigationTest(context);
        Notification alarm = new Notification.Builder(context, ScheduleController.CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(wakeOnly ? "息屏唤醒测试"
                        : context.getApplicationInfo().loadLabel(context.getPackageManager()))
                .setContentText(wakeOnly ? "点按查看测试界面" : "点按打开钉钉")
                .setCategory(Notification.CATEGORY_ALARM)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(display)
                .setFullScreenIntent(display, true)
                .setAutoCancel(true)
                .setTimeoutAfter(60_000)
                .build();
        context.getSystemService(NotificationManager.class).notify(ScheduleController.notificationId(test), alarm);

        if (!interactive) pulseDisplay(context, power, test, due);
    }

    @SuppressWarnings("deprecation")
    private void pulseDisplay(Context context, PowerManager power, boolean test, long due) {
        PendingResult broadcast = goAsync();
        Handler handler = new Handler(Looper.getMainLooper());
        // Give System UI the opportunity to present the notification while the display is off.
        handler.postDelayed(() -> {
            try {
                if (power.isInteractive() || !ScheduleController.mayPresent(context, test, due)) return;
                PowerManager.WakeLock pulse = power.newWakeLock(
                        PowerManager.SCREEN_DIM_WAKE_LOCK | PowerManager.ACQUIRE_CAUSES_WAKEUP,
                        "DingTalkSchedule:display");
                pulse.acquire(8_000);
                handler.postDelayed(() -> {
                    if (pulse.isHeld()) pulse.release();
                }, 8_000);
                Log.i(ScheduleController.TAG, "requested short display wake");
            } catch (SecurityException exception) {
                Log.w(ScheduleController.TAG, "Display wake rejected", exception);
            } finally {
                broadcast.finish();
            }
        }, 500);
    }
}
