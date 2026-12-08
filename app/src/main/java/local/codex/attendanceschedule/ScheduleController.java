package local.codex.attendanceschedule;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

final class ScheduleController {
    static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    static final String CHANNEL = "schedule-alarm";
    static final String TAG = "DingTalkSchedule";
    static final String ACTION_ALARM = "local.codex.attendanceschedule.ALARM";
    static final String EXTRA_TEST = "test";
    static final String EXTRA_DUE = "due";
    static final String EXTRA_SCREEN_WAS_ON = "screen_was_on";

    private static final int DEFAULT_MORNING = 8 * 60 + 20;
    private static final int DEFAULT_EVENING = 17 * 60 + 40;
    private static final String TIME_SEED = "time_seed";
    private static final long TEST_DELAY_MS = 15_000;
    private static final long NAVIGATION_TEST_DELAY_MS = 25_000;
    private static final long DELIVERY_WINDOW_MS = 60_000;
    private static final DateTimeFormatter DISPLAY_TIME =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.CHINA).withZone(ZONE);

    private static final String ENABLED = "enabled";
    private static final String DUE = "production_due";
    private static final String TEST_DUE = "test_due";
    private static final String TEST_NAVIGATE = "test_navigate";
    private static final String PENDING = "production_presenting";
    private static final String TEST_PENDING = "test_presenting";
    private static final String STATUS = "production_result";
    private static final String TEST_STATUS = "test_result";
    private static final String LAST_MORNING = "morning_last_claimed";
    private static final String LAST_EVENING = "evening_last_claimed";

    private ScheduleController() {
    }

    static void createChannel(Context context) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "定时启动", NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(null, null);
        channel.enableVibration(false);
        context.getSystemService(NotificationManager.class).createNotificationChannel(channel);
    }

    static boolean notificationsReady(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        NotificationChannel channel = manager.getNotificationChannel(CHANNEL);
        return manager.areNotificationsEnabled() && channel != null
                && channel.getImportance() >= NotificationManager.IMPORTANCE_HIGH;
    }

    static boolean isEnabled(Context context) {
        return state(context).getBoolean(ENABLED, false);
    }

    static synchronized void setEnabled(Context context, boolean enabled) {
        SharedPreferences.Editor editor = state(context).edit().putBoolean(ENABLED, enabled);
        if (!enabled) editor.remove(DUE).remove(PENDING).remove(STATUS);
        if (!editor.commit()) {
            Log.e(TAG, "Could not persist enabled state");
            return;
        }
        if (enabled) {
            reschedule(context);
        } else {
            cancelAlarm(context, false);
            cancelNotification(context, false);
        }
    }

    static long nextScheduled(Context context) {
        return state(context).getLong(DUE, 0);
    }

    static boolean isEveningSlot(Context context, long due) {
        return LAST_EVENING.equals(claimKey(state(context), due));
    }

    static boolean hasTodayEveningLaunch(Context context) {
        long launch = state(context).getLong(LAST_EVENING, 0);
        return launch > 0 && ScheduleTimes.day(launch, ZONE).equals(LocalDate.now(ZONE));
    }

    static synchronized boolean clearTodayEveningLaunch(Context context) {
        if (!hasTodayEveningLaunch(context)) return false;
        SharedPreferences prefs = state(context);
        SharedPreferences.Editor reset = prefs.edit().remove(LAST_EVENING);
        if (prefs.getLong(LAST_EVENING, 0) >= prefs.getLong(LAST_MORNING, 0)) reset.remove(STATUS);
        if (!reset.commit()) return false;
        restoreSchedule(context);
        Log.i(TAG, "Today's evening launch record was cleared");
        return true;
    }

    static ScheduleWindow window(Context context, boolean morning) {
        return window(state(context), morning);
    }

    static synchronized boolean saveTimes(Context context, ScheduleWindow morning, ScheduleWindow evening) {
        if (!morning.precedes(evening)) return false;
        SharedPreferences prefs = state(context);
        if (morning.sameAs(window(prefs, true)) && evening.sameAs(window(prefs, false))) return true;
        SharedPreferences.Editor settings = prefs.edit()
                .putInt("morning_start", morning.start).putInt("morning_end", morning.end)
                .putInt("evening_start", evening.start).putInt("evening_end", evening.end);
        if (!prefs.contains(TIME_SEED)) settings.putLong(TIME_SEED, new SecureRandom().nextLong());
        if (!settings.commit()) return false;
        long pending = prefs.getLong(PENDING, 0);
        if (pending > 0 && claimKey(prefs, pending) == null) {
            prefs.edit().remove(PENDING).apply();
            cancelNotification(context, false);
        }
        reschedule(context);
        return true;
    }

    private static ScheduleWindow window(SharedPreferences prefs, boolean morning) {
        String prefix = morning ? "morning" : "evening";
        int fallback = morning ? DEFAULT_MORNING : DEFAULT_EVENING;
        return new ScheduleWindow(prefs.getInt(prefix + "_start", fallback),
                prefs.getInt(prefix + "_end", fallback));
    }

    private static long dailySeed(SharedPreferences prefs, boolean morning) {
        long seed = prefs.getLong(TIME_SEED, 0);
        return morning ? seed : seed ^ 0xD1B54A32D192ED03L;
    }

    static String status(Context context) {
        return status(context, false);
    }

    static String testStatus(Context context) {
        return status(context, true);
    }

    private static String status(Context context, boolean test) {
        SharedPreferences prefs = state(context);
        long pending = prefs.getLong(pendingKey(test), 0);
        if (pending != 0 && !isTimely(pending)) {
            return "闹钟已触发，未在一分钟内打开界面。请检查通知横幅和后台弹窗权限。";
        }
        String status = prefs.getString(statusKey(test), "");
        if (test && prefs.getLong(TEST_DUE, 0) != 0 && !isTimelyOrFuture(prefs.getLong(TEST_DUE, 0))) {
            return "测试闹钟已超时。请检查后台运行权限后重试。";
        }
        return status;
    }

    static synchronized void reschedule(Context context) {
        reschedule(context, true);
    }

    static synchronized void restoreSchedule(Context context) {
        reschedule(context, false);
    }

    private static void reschedule(Context context, boolean keepDueAlarm) {
        SharedPreferences prefs = state(context);
        if (!isEnabled(context)) {
            cancelAlarm(context, false);
            return;
        }

        long now = System.currentTimeMillis();
        WorkdayCalendar calendar = WorkdayCalendar.load(context);
        long previous = prefs.getLong(DUE, 0);
        // A refresh may arrive while AlarmManager is delivering the due broadcast.
        if (keepDueAlarm && isTimely(previous) && productionAllowed(prefs, calendar, previous)) return;

        ScheduleWindow morningWindow = window(prefs, true);
        ScheduleWindow eveningWindow = window(prefs, false);
        long morningSeed = dailySeed(prefs, true);
        long eveningSeed = dailySeed(prefs, false);
        long morning = ScheduleTimes.next(now, date -> morningWindow.minute(date, morningSeed),
                calendar::isWorkday, ZONE, prefs.getLong(LAST_MORNING, 0));
        long evening = ScheduleTimes.next(now, date -> eveningWindow.minute(date, eveningSeed),
                calendar::isWorkday, ZONE, prefs.getLong(LAST_EVENING, 0));
        long next = morning == 0 ? evening : evening == 0 ? morning : Math.min(morning, evening);
        SharedPreferences.Editor plan = prefs.edit().putLong(DUE, next);
        if (previous > 0 && now - previous >= DELIVERY_WINDOW_MS) {
            plan.putString(STATUS, DISPLAY_TIME.format(Instant.ofEpochMilli(previous))
                    + " 的定时未在有效时间内送达。");
            Log.w(TAG, "missed scheduled alarm due=" + previous);
        }
        if (!plan.commit()) return;
        if (next == 0) {
            cancelAlarm(context, false);
        } else if (!arm(context, false, next)) {
            prefs.edit().remove(DUE).putString(STATUS, "系统未能设置定时闹钟。").commit();
        }
    }

    static synchronized long scheduleTest(Context context, boolean navigate) {
        createChannel(context);
        cancelTest(context);
        SharedPreferences prefs = state(context);
        long now = System.currentTimeMillis();
        long due = now + (navigate ? NAVIGATION_TEST_DELAY_MS : TEST_DELAY_MS);
        long testWindow = navigate ? NAVIGATION_TEST_DELAY_MS + AttendanceEvidence.OBSERVATION_TIMEOUT_MS : 90_000;
        if (testOverlapsSchedule(prefs, now, testWindow)) {
            prefs.edit().putString(TEST_STATUS, "正式任务接近触发时间，请稍后再测试。").apply();
            return 0;
        }

        if (!prefs.edit().putLong(TEST_DUE, due).putBoolean(TEST_NAVIGATE, navigate).putString(TEST_STATUS,
                "测试预计于 " + DISPLAY_TIME.format(Instant.ofEpochMilli(due)) + " 触发。").commit()) return 0;
        if (arm(context, true, due)) return due;
        prefs.edit().remove(TEST_DUE).remove(TEST_NAVIGATE)
                .putString(TEST_STATUS, "系统未能设置测试闹钟。").commit();
        return 0;
    }

    static synchronized boolean prepareFullFlowTest(Context context) {
        long testWindow = AttendanceEvidence.OBSERVATION_TIMEOUT_MS + WeChatImageSender.LIMIT_MS;
        if (AttendanceEvidence.isBusy() || WeChatImageSender.isBusy()
                || testOverlapsSchedule(state(context), System.currentTimeMillis(), testWindow)) {
            return false;
        }
        cancelTest(context);
        return true;
    }

    private static boolean testOverlapsSchedule(SharedPreferences prefs, long now, long testWindow) {
        long next = prefs.getLong(DUE, 0);
        return isTimely(prefs.getLong(PENDING, 0)) || (next > 0 && Math.abs(next - now) < testWindow);
    }

    static synchronized void cancelTest(Context context) {
        cancelAlarm(context, true);
        cancelNotification(context, true);
        state(context).edit().remove(TEST_DUE).remove(TEST_PENDING).remove(TEST_NAVIGATE)
                .remove(TEST_STATUS).commit();
    }

    static boolean isNavigationTest(Context context) {
        return state(context).getBoolean(TEST_NAVIGATE, false);
    }

    static PendingIntent statusIntent(Context context) {
        return PendingIntent.getActivity(context, 21, new Intent(context, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
    }

    static int notificationId(boolean test) {
        return test ? 32 : 31;
    }

    static void cancelNotification(Context context, boolean test) {
        context.getSystemService(NotificationManager.class).cancel(notificationId(test));
    }

    static synchronized boolean receiveAlarm(Context context, boolean test, long due) {
        SharedPreferences prefs = state(context);
        String dueKey = test ? TEST_DUE : DUE;
        if (due <= 0 || due != prefs.getLong(dueKey, 0)) return false;

        boolean valid = isTimely(due) && (test || productionAllowed(prefs, WorkdayCalendar.load(context), due));
        SharedPreferences.Editor editor = prefs.edit().remove(dueKey);
        if (valid) {
            editor.putLong(pendingKey(test), due)
                    .putString(statusKey(test), "闹钟已触发，等待系统打开界面。");
        } else {
            editor.remove(pendingKey(test))
                    .putString(statusKey(test), "闹钟已过触发时间，或当天未确认为工作日。");
            if (test) editor.remove(TEST_NAVIGATE);
        }
        if (!editor.commit()) return false;
        if (!test) reschedule(context);
        return valid;
    }

    static boolean mayPresent(Context context, boolean test, long due) {
        SharedPreferences prefs = state(context);
        return isTimely(due) && due == prefs.getLong(pendingKey(test), 0)
                && (test || productionAllowed(prefs, WorkdayCalendar.load(context), due));
    }

    static synchronized void presentationFailed(Context context, boolean test, long due, String reason) {
        SharedPreferences prefs = state(context);
        if (due == 0 || due != prefs.getLong(pendingKey(test), 0)) return;
        SharedPreferences.Editor editor = prefs.edit().remove(pendingKey(test)).putString(statusKey(test), reason);
        if (test) editor.remove(TEST_NAVIGATE);
        editor.commit();
        Log.i(TAG, (test ? "test" : "production") + " presentation failed: " + reason);
    }

    static synchronized boolean claimLaunch(Context context, boolean test, long due, boolean screenWasOn) {
        if (!mayPresent(context, test, due)) return false;
        SharedPreferences.Editor editor = state(context).edit().remove(pendingKey(test));
        boolean wakeOnly = test && !isNavigationTest(context);
        if (test) editor.remove(TEST_NAVIGATE);
        else editor.putLong(claimKey(state(context), due), due);
        String result = wakeOnly ? testResult(screenWasOn) : "正在请求打开钉钉。";
        return editor.putString(statusKey(test), result).commit();
    }

    static String testResult(boolean screenWasOn) {
        return screenWasOn ? "测试界面已打开。触发时屏幕已亮，可在锁屏后重试。" : "息屏唤醒测试通过。";
    }

    static void launchResult(Context context, boolean test, String status) {
        state(context).edit().putString(statusKey(test), status).apply();
        Log.i(TAG, (test ? "navigation test: " : "production: ") + status);
    }

    private static boolean productionAllowed(SharedPreferences prefs, WorkdayCalendar calendar, long due) {
        if (!prefs.getBoolean(ENABLED, false)) return false;
        String key = claimKey(prefs, due);
        if (key == null) return false;
        LocalDate date = ScheduleTimes.day(due, ZONE);
        long last = prefs.getLong(key, 0);
        return (last == 0 || date.isAfter(ScheduleTimes.day(last, ZONE))) && calendar.isWorkday(date);
    }

    private static boolean arm(Context context, boolean test, long due) {
        Intent delivery = alarmIntent(context, test).putExtra(EXTRA_DUE, due);
        PendingIntent operation = PendingIntent.getBroadcast(context, requestCode(test), delivery,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        AlarmManager manager = context.getSystemService(AlarmManager.class);
        try {
            manager.setAlarmClock(new AlarmManager.AlarmClockInfo(due, statusIntent(context)), operation);
            Log.i(TAG, (test ? "test" : "production") + " armed due=" + due);
            return true;
        } catch (SecurityException error) {
            operation.cancel();
            Log.w(TAG, "AlarmManager rejected alarm", error);
            return false;
        }
    }

    private static void cancelAlarm(Context context, boolean test) {
        PendingIntent operation = PendingIntent.getBroadcast(context, requestCode(test), alarmIntent(context, test),
                PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE);
        if (operation == null) return;
        context.getSystemService(AlarmManager.class).cancel(operation);
        operation.cancel();
    }

    private static Intent alarmIntent(Context context, boolean test) {
        return new Intent(context, AlarmReceiver.class).setAction(ACTION_ALARM).putExtra(EXTRA_TEST, test);
    }

    private static int requestCode(boolean test) {
        return test ? 12 : 11;
    }

    private static boolean isTimely(long due) {
        long now = System.currentTimeMillis();
        return due > 0 && now >= due && now - due < DELIVERY_WINDOW_MS;
    }

    private static boolean isTimelyOrFuture(long due) {
        return due > 0 && System.currentTimeMillis() - due < DELIVERY_WINDOW_MS;
    }

    private static String claimKey(SharedPreferences prefs, long due) {
        LocalDate date = ScheduleTimes.day(due, ZONE);
        int morning = window(prefs, true).minute(date, dailySeed(prefs, true));
        if (due == ScheduleTimes.at(date, morning, ZONE)) return LAST_MORNING;
        int evening = window(prefs, false).minute(date, dailySeed(prefs, false));
        return due == ScheduleTimes.at(date, evening, ZONE) ? LAST_EVENING : null;
    }

    private static String pendingKey(boolean test) {
        return test ? TEST_PENDING : PENDING;
    }

    private static String statusKey(boolean test) {
        return test ? TEST_STATUS : STATUS;
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences("schedule-state", Context.MODE_PRIVATE);
    }
}
