package local.codex.attendanceschedule;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.util.Log;

public final class ScheduleService extends Service {
    private static final String CHANNEL = "schedule-background";
    private static final int NOTIFICATION = 33;
    private static boolean running;

    static void update(Context context) {
        Intent service = new Intent(context, ScheduleService.class);
        if (!ScheduleController.isEnabled(context)) {
            AttendanceNavigationService.cancel();
            context.stopService(service);
        } else if (!isRunning()) {
            try {
                context.startForegroundService(service);
            } catch (IllegalStateException | SecurityException error) {
                Log.w(ScheduleController.TAG, "Background service was not started", error);
            }
        }
    }

    static boolean isRunning() {
        return running;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager manager = getSystemService(NotificationManager.class);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL, "后台运行状态", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        manager.createNotificationChannel(channel);

        Notification notification = new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("钉钉定时已启用")
                .setContentText("法定工作日 · 点按查看时间设置")
                .setContentIntent(ScheduleController.statusIntent(this))
                .setOngoing(true)
                .build();
        startForeground(NOTIFICATION, notification);
        if (!ScheduleController.isEnabled(this)) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }

        running = true;
        if (intent == null) {
            ScheduleController.restoreSchedule(this);
            ScheduleController.restorePresentation(this);
            RefreshJob.ensureScheduled(this);
        }
        AttendanceNavigationService.restoreShareCapture();
        WeChatImageSender.recover(this);
        Log.i(ScheduleController.TAG, intent == null ? "background service restored" : "background service started");
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
