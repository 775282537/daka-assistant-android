package local.codex.attendanceschedule;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.time.LocalDate;

public final class MainActivity extends Activity implements ScheduleSettings.Actions {
    private static final String DINGTALK = "com.alibaba.android.rimet";
    private static final int SHARE_CAPTURE_REQUEST = 43;
    private static final int SHARE_SWITCH_REQUEST = 44;
    private static final String EDITOR_DRAFT = "editor_draft";
    private static final String SETTINGS_OPEN = "settings_open";

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable update = new Runnable() {
        @Override public void run() {
            render();
            main.postDelayed(this, 2000);
        }
    };

    private ScheduleHome home;
    private ScheduleEditor editor;
    private ScheduleSettings settings;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScheduleController.createChannel(this);
        RefreshJob.ensureScheduled(this);
        home = new ScheduleHome(this, this::openSettings, this::toggleSchedule,
                () -> openEditor(null), this::setAutoSend);
        if (savedInstanceState != null && savedInstanceState.containsKey(EDITOR_DRAFT)) {
            openEditor(savedInstanceState.getIntArray(EDITOR_DRAFT));
        } else if (savedInstanceState != null && savedInstanceState.getBoolean(SETTINGS_OPEN)) {
            openSettings();
        } else {
            showHome();
        }
        if (!hasCurrentYear()) RefreshJob.fetch(this, this::render);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        if (editor != null) out.putIntArray(EDITOR_DRAFT, editor.draft());
        if (settings != null) out.putBoolean(SETTINGS_OPEN, true);
        super.onSaveInstanceState(out);
    }

    @Override
    protected void onResume() {
        super.onResume();
        ScheduleController.reschedule(this);
        ScheduleService.update(this);
        main.post(update);
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(update);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (editor != null || settings != null) showHome();
        else super.onBackPressed();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != SHARE_CAPTURE_REQUEST && requestCode != SHARE_SWITCH_REQUEST) return;
        if (resultCode != RESULT_OK || data == null) return;
        try {
            ShareCaptureService.authorize(this, data);
            if (requestCode == SHARE_SWITCH_REQUEST) AttendanceEvidence.setAutoSendEnabled(this, true);
        } catch (IllegalStateException | SecurityException error) {
            message("无法启动微信屏幕捕获授权");
        }
    }

    private void setAutoSend(boolean enabled) {
        if (!enabled) {
            render();
            DetailUi.confirm(this, "关闭微信自动发送？", "关闭后，钉钉截图仅保存到相册。",
                    "取消", "关闭发送", () -> {
                        AttendanceEvidence.setAutoSendEnabled(this, false);
                        render();
                    });
            return;
        }
        if (!ShareCaptureService.isReady()) {
            render();
            requestShareCapture(SHARE_SWITCH_REQUEST);
            return;
        }
        AttendanceEvidence.setAutoSendEnabled(this, true);
        render();
    }

    private void showHome() {
        editor = null;
        settings = null;
        setContentView(home);
        render();
    }

    private void openEditor(int[] draft) {
        editor = new ScheduleEditor(this, this::showHome, draft);
        setContentView(editor.page);
    }

    private void openSettings() {
        settings = new ScheduleSettings(this, this::showHome, this);
        setContentView(settings.page);
    }

    @Override
    public void syncCalendar() {
        if (RefreshJob.isFetching()) return;
        RefreshJob.fetch(this, () -> {
            render();
            message(WorkdayCalendar.status(this));
        });
        render();
    }

    private boolean hasCurrentYear() {
        int year = LocalDate.now(ScheduleController.ZONE).getYear();
        return WorkdayCalendar.load(this).hasYear(year);
    }

    private void toggleSchedule() {
        if (ScheduleController.isEnabled(this)) {
            render();
            DetailUi.confirm(this, "暂停定时？", "暂停期间需手动打开钉钉。",
                    "取消", "暂停定时", () -> setSchedule(false));
            return;
        }
        render();
        if (!hasCurrentYear()) {
            message("请先同步本年度班休");
            return;
        }
        if (getPackageManager().getLaunchIntentForPackage(DINGTALK) == null) {
            message("手机上找不到钉钉");
            return;
        }
        if (!ScheduleController.notificationsReady(this)) {
            message("请开启工具的闹钟通知和横幅");
            return;
        }
        setSchedule(true);
    }

    private void setSchedule(boolean enabled) {
        try {
            ScheduleController.setEnabled(this, enabled);
            ScheduleService.update(this);
        } catch (SecurityException error) {
            message("系统未允许设置定时闹钟");
        }
        render();
    }

    @Override
    public void resetEvening() {
        DetailUi.confirm(this, "清除今日下班打开记录",
                "清除工具中的下班打开记录后，会按当前下班时间重新安排今天的任务。",
                "取消", "清除记录", () -> {
                    if (ScheduleController.clearTodayEveningLaunch(this)) {
                        message("已清除今日下班打开记录");
                    }
                    render();
                });
    }

    @Override
    public void attendanceTest() {
        if (!ScheduleController.notificationsReady(this)) {
            message("请先开启闹钟通知和横幅");
            return;
        }
        if (!AttendanceNavigationService.isEnabled(this)) {
            navigation();
            return;
        }
        if (!AttendanceEvidence.canRead(this)) {
            requestScreenshotAccess();
            return;
        }
        boolean autoSend = AttendanceEvidence.isAutoSendEnabled(this);
        if (autoSend && !ShareCaptureService.isReady()) {
            shareAccess();
            return;
        }
        LinearLayout content = DetailUi.column(this);
        LinearLayout steps = DetailUi.card(this);
        steps.setBackground(DetailUi.shape(this, ScheduleHome.BACKGROUND, 15, DetailUi.LINE));
        content.addView(steps);
        testStep(steps, "打开钉钉", "25 秒后");
        testStep(steps, "保存原始截图", "进入打卡页后 10 秒");
        if (autoSend) testStep(steps, "通过微信 2 发送", "我自己的微信");
        TextView note = DetailUi.text(this, "测试时，钉钉可能触发极速打卡。", 14, DetailUi.MUTED, false);
        DetailUi.add(content, note, 15);
        DetailUi.sheet(this, "测试打开考勤页", content, "取消", "开始测试", () -> startTest(true));
    }

    private void testStep(LinearLayout group, String label, String value) {
        if (group.getChildCount() > 0) DetailUi.divider(group);
        LinearLayout row = DetailUi.row(this);
        DetailUi.inset(row, 13, 14);
        group.addView(row);
        DetailUi.equal(row, DetailUi.text(this, label, 14, DetailUi.INK, true), 0);
        row.addView(DetailUi.text(this, value, 13, DetailUi.MUTED, false));
    }

    @Override
    public void shareAccess() {
        if (ShareCaptureService.isReady()) {
            DetailUi.confirm(this, "微信自动发送已授权",
                    "可以在首页开关自动发送。结束授权后，下次开启需要重新确认系统提示。",
                    "关闭", "结束授权", () -> stopService(new Intent(this, ShareCaptureService.class)));
            return;
        }
        DetailUi.confirm(this, "授权微信自动发送",
                "允许屏幕捕获后，工具会在内存中核对微信分享界面。相册只保存钉钉原图。手机重启后需要重新授权。",
                "取消", "继续", () -> requestShareCapture(SHARE_CAPTURE_REQUEST));
    }

    private void requestShareCapture(int requestCode) {
        Intent capture = getSystemService(MediaProjectionManager.class).createScreenCaptureIntent();
        startActivityForResult(capture, requestCode);
    }

    @Override
    public void wakeTest() {
        if (ScheduleController.notificationsReady(this)) startTest(false);
        else message("请先开启闹钟通知和横幅");
    }

    @Override
    public void screenshotTest() {
        if (!AttendanceEvidence.canRead(this)) {
            requestScreenshotAccess();
            return;
        }
        showHome();
        home.postOnAnimation(() -> AttendanceNavigationService.requestScreenshotTest(this));
    }

    private void requestScreenshotAccess() {
        DetailUi.confirm(this, "允许读取截图",
                "请允许工具读取保存在相册里的钉钉截图。授权后可重新开始测试。",
                "取消", "继续", () -> requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 41));
    }

    @Override
    public void sharePreview(boolean formal) {
        AttendanceEvidence.openPreview(this, formal);
    }

    private void startTest(boolean navigation) {
        try {
            long due = ScheduleController.scheduleTest(this, navigation);
            if (due > 0) {
                message(navigation ? "请熄屏，等待钉钉考勤页" : "请按电源键熄屏，等待测试页面");
            }
        } catch (SecurityException error) {
            message("系统未允许设置测试闹钟");
        }
        render();
    }

    @Override
    public void notifications() {
        Intent channel = new Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName())
                .putExtra(Settings.EXTRA_CHANNEL_ID, ScheduleController.CHANNEL);
        try {
            startActivity(channel);
        } catch (ActivityNotFoundException error) {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        }
    }

    @Override
    public void navigation() {
        DetailUi.confirm(this, "开启考勤导航",
                "在系统无障碍服务里开启「打开钉钉考勤页」，工具才能进入打卡页并操作微信分享界面。",
                "取消", "前往设置", () -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
    }

    private void render() {
        if (settings != null) settings.render();
        else if (editor == null) home.render();
    }

    private void message(String value) {
        Toast.makeText(this, value, Toast.LENGTH_LONG).show();
    }
}
