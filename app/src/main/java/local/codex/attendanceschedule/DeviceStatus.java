package local.codex.attendanceschedule;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.res.Configuration;
import android.util.DisplayMetrics;
import android.view.WindowManager;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

final class DeviceStatus {
    static final int AMBER = 0xffa65c00;
    static final int RED = 0xffbd3436;
    static final class Layout {
        final String version, build, display;
        final boolean supported, changed;

        Layout(Context c) {
            String name = "", code = "";
            try {
                PackageInfo p = c.getPackageManager().getPackageInfo("com.tencent.mm",0);
                name = p.versionName == null ? "" : p.versionName;
                code = name + "/" + p.getLongVersionCode();
            } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
            version = name;
            build = code;
            DisplayMetrics m = new DisplayMetrics();
            c.getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(m);
            Configuration config = c.getResources().getConfiguration();
            boolean night = (config.uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            display = m.widthPixels + " × " + m.heightPixels + "  ·  " + m.densityDpi + " dpi  ·  字体 "
                    + Math.round(config.fontScale * 100) + "%" + (night ? "  ·  深色" : "  ·  浅色");
            supported = Planner.layout(m.widthPixels,m.heightPixels,m.densityDpi,config.fontScale,night);
            changed = !version.isEmpty() && !build.equals(c.getSharedPreferences("health",0)
                    .getString("verified_build","8.0.80/3220"));
        }

        String problem() {
            if (version.isEmpty()) return "未检测到微信";
            if (!supported) return "显示设置与微信识别样本不符";
            if (changed) return "微信已更新至 " + version + "，分享界面待核对";
            return "";
        }
    }

    final boolean enabled, auto, service, navigation, capture, read, calendar, alarm, online, notifications;
    final long checked;
    final Layout layout;
    final List<String> issues = new ArrayList<>();

    DeviceStatus(Context c) {
        enabled = ScheduleController.isEnabled(c);
        auto = AttendanceEvidence.isAutoSendEnabled(c);
        service = ScheduleService.isRunning();
        navigation = AttendanceNavigationService.current() != null && AttendanceNavigationService.isEnabled(c);
        capture = ShareCaptureService.isReady();
        read = AttendanceEvidence.canRead(c);
        calendar = WorkdayCalendar.load(c).hasYear(LocalDate.now(ScheduleController.ZONE).getYear());
        long due = ScheduleController.nextScheduled(c);
        alarm = due > System.currentTimeMillis() - 60000 && PendingIntent.getBroadcast(c,11,
                new Intent(c,AlarmReceiver.class).setAction(ScheduleController.ACTION_ALARM),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_NO_CREATE) != null;
        online = HealthCheck.online(c);
        notifications = ScheduleController.notificationsReady(c);
        layout = new Layout(c);
        checked = c.getSharedPreferences("health",0).getLong("checked",0);
        if (enabled && !service) issues.add("后台未运行");
        if (enabled && !alarm) issues.add("定时计划待恢复");
        if (!calendar) issues.add("班休待同步");
        if (!navigation) issues.add("考勤导航未连接");
        if (!notifications) issues.add("通知横幅不可用");
        if (!read) issues.add("缺少截图读取权限");
        if (auto && !capture) issues.add("截图授权待恢复");
        if (auto && !layout.problem().isEmpty()) issues.add(layout.problem());
        if (!online) issues.add("网络未就绪");
    }

    String label() {
        if (!enabled) return "定时已暂停";
        return issues.isEmpty() ? "运行正常" : issues.size() + " 项待处理";
    }

    int color() {
        if (!enabled) return DetailUi.MUTED;
        if (!alarm || !navigation || !service || !notifications) return RED;
        return issues.isEmpty() ? DetailUi.GREEN : AMBER;
    }
}
