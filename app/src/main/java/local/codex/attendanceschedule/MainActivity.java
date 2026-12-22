package local.codex.attendanceschedule;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.WindowManager;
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
    private AppLock appLock;
    private boolean appLocked;
    private boolean lockSettingsOpen;
    private DetailUi.Page screenshotPage;
    private Dialog sheet;
    private PlannerUi planner;

    @Override public void tools(String name) {
        boolean fromSettings = settings != null;
        planner = new PlannerUi(this, fromSettings ? this::openSettings : this::showHome);
        planner.open(name);
    }

    boolean active(PlannerUi page) {
        return planner == page && !appLocked && !isFinishing() && !isDestroyed();
    }

    void allowScreenshots() { requestScreenshotAccess(); }


    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ScheduleController.createChannel(this);
        RefreshJob.ensureScheduled(this);
        appLock = new AppLock(getSharedPreferences("app_lock", MODE_PRIVATE));
        home = new ScheduleHome(this, this::openSettings, this::toggleSchedule,
                () -> openEditor(null), this::setAutoSend);
        if (appLock.isEnabled()) {
            showLockScreen();
        } else if (savedInstanceState != null && savedInstanceState.containsKey(EDITOR_DRAFT)) {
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
        TaskBook.cleanup(this);
        if (!appLocked) showRequestedLog();
    }

    @Override
    protected void onPause() {
        main.removeCallbacks(update);
        if (appLock.isEnabled()) showLockScreen();
        else if (lockSettingsOpen) openSettings();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (planner != null) planner.back.run();
        else if (lockSettingsOpen || screenshotPage != null) openSettings();
        else if (editor != null || settings != null) showHome();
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
        planner = null;
        home.animate().cancel();
        home.setAlpha(1f);
        appLocked = false;
        lockSettingsOpen = false;
        screenshotPage = null;
        editor = null;
        settings = null;
        setContentView(home);
        setSecureWindow(appLock.isEnabled());
        render();
    }

    private void openEditor(int[] draft) {
        editor = new ScheduleEditor(this, this::showHome, draft);
        setContentView(editor.page);
    }

    private void openSettings() {
        planner = null;
        lockSettingsOpen = false;
        screenshotPage = null;
        settings = new ScheduleSettings(this, this::showHome, appLock, this);
        setContentView(settings.page);
        setSecureWindow(appLock.isEnabled());
    }

    void trackSheet(Dialog dialog) {
        if (sheet != null) sheet.dismiss();
        sheet = dialog;
        if (appLock.isEnabled()) dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        dialog.setOnDismissListener(dismissed -> {
            if (sheet == dialog) sheet = null;
        });
    }

    private void showLockScreen() {
        planner = null;
        if (sheet != null) sheet.dismiss();
        setSecureWindow(true);
        appLocked = true;
        lockSettingsOpen = false;
        screenshotPage = null;
        editor = null;
        settings = null;
        setContentView(new AppLockView(this, appLock, "应用已锁定", true, this::unlockToHome, null));
    }

    private void unlockToHome() {
        showHome();
        if (showRequestedLog()) return;
        home.setAlpha(.86f);
        home.animate().alpha(1f).setDuration(140).start();
    }

    private boolean showRequestedLog() {
        if (RunLog.HEALTH.equals(getIntent().getAction())) {
            getIntent().setAction(null);
            tools("health");
            return true;
        }
        if (!RunLog.SHOW.equals(getIntent().getAction())) return false;
        String task = getIntent().getStringExtra("record");
        if (Planner.validId(task) && TaskBook.find(this,task) != null) {
            getIntent().setAction(null);
            planner = new PlannerUi(this,this::showHome);
            planner.showTask(task);
            return true;
        }
        getIntent().setAction(null);
        openSettings();
        settings.showLog();
        return true;
    }

    private void setSecureWindow(boolean secure) {
        if (secure) getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
    }

    @Override
    public void setAppLock(boolean enabled) {
        render();
        if (enabled == appLock.isEnabled()) return;
        if (enabled) {
            openPinSetup("设置密码");
        } else {
            verifyCurrentPin("关闭应用锁", () -> {
                if (appLock.disable()) {
                    openSettings();
                    message("应用锁已关闭");
                } else {
                    openSettings();
                    message("无法关闭应用锁，请重试。");
                }
            });
        }
    }

    @Override
    public void changeAppPin() {
        if (appLock.isEnabled()) verifyCurrentPin("修改密码", () -> openPinSetup("修改密码"));
    }

    private void verifyCurrentPin(String title, Runnable onVerified) {
        openLockSettings(new AppLockView(this, appLock, title, false, onVerified, this::openSettings));
    }

    private void openPinSetup(String title) {
        openLockSettings(AppLockView.passwordPage(this, title, this::openSettings, appLock::savePin));
    }

    private void openLockSettings(android.view.View page) {
        settings = null;
        lockSettingsOpen = true;
        setSecureWindow(true);
        setContentView(page);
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
        showAttendanceTest(false);
    }

    @Override
    public void fullFlowTest() {
        showAttendanceTest(true);
    }

    private void showAttendanceTest(boolean immediate) {
        if (!immediate && !ScheduleController.notificationsReady(this)) {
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
        if (immediate && !autoSend) {
            message("请先开启首页的微信截图开关，完整流程会发送一张测试截图。");
            return;
        }
        if (autoSend && !ShareCaptureService.isReady()) {
            shareAccess();
            return;
        }
        LinearLayout content = DetailUi.column(this);
        LinearLayout steps = DetailUi.card(this);
        steps.setBackground(DetailUi.shape(this, ScheduleHome.BACKGROUND, 15, DetailUi.LINE));
        content.addView(steps);
        testStep(steps, "重新打开考勤页", immediate ? "立即开始" : "25 秒后开始");
        testStep(steps, "保存原始截图", "进入打卡页后 " + AttendanceEvidence.PAGE_SETTLE_SECONDS + " 秒");
        if (autoSend) testStep(steps, "通过微信 2 发送", "我自己的微信");
        TextView note = DetailUi.text(this, "测试时，钉钉可能触发极速打卡。", 14, DetailUi.MUTED, false);
        DetailUi.add(content, note, 15);
        DetailUi.sheet(this, immediate ? "完整流程测试" : "测试打开考勤页", content, "取消", "开始测试",
                immediate ? this::startFullFlowTest : () -> startTest(true));
    }

    private void startFullFlowTest() {
        if (!ScheduleController.prepareFullFlowTest(this)) {
            message("已有任务正在运行或即将触发，请稍后再试。");
            return;
        }
        String failure = LaunchActivity.openDingTalk(this, System.currentTimeMillis(), true);
        if (failure != null) message(failure);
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
                    "关闭", "结束授权", () -> {
                        AttendanceEvidence.setAutoSendEnabled(this, false);
                        stopService(new Intent(this, ShareCaptureService.class));
                    });
            return;
        }
        DetailUi.confirm(this, "授权微信自动发送",
                "允许屏幕捕获后，工具会在内存中核对钉钉截图和微信分享界面。配置持久授权后，重启时可自动恢复。",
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
        if (appLock.isEnabled()) {
            showSafeScreenshotTest();
            return;
        }
        showHome();
        home.postOnAnimation(() -> AttendanceNavigationService.requestScreenshotTest(this));
    }

    private void showSafeScreenshotTest() {
        settings = null;
        DetailUi.Page page = new DetailUi.Page(this, "系统截屏测试", this::openSettings);
        screenshotPage = page;
        DetailUi.add(page.content, DetailUi.text(this, "这张测试图用于检查系统截屏。", 16, DetailUi.INK, false), 20);
        setContentView(page);
        setSecureWindow(false);
        page.postDelayed(() -> {
            if (screenshotPage == page) AttendanceNavigationService.requestScreenshotTest(this);
        }, 250);
    }

    private void requestScreenshotAccess() {
        DetailUi.confirm(this, "允许读取截图",
                "请允许工具读取保存在相册里的钉钉截图。授权后可重新开始测试。",
                "取消", "继续", () -> requestPermissions(new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 41));
    }

    @Override
    public void sharePreview(boolean formal) {
        if (WeChatImageSender.isBusy() || AttendanceEvidence.isBusy()) {
            message("自动任务正在执行，请稍后再分享");
            return;
        }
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
        if (appLocked || lockSettingsOpen || screenshotPage != null) return;
        if (planner != null) planner.refresh();
        else if (settings != null) settings.render();
        else if (editor == null) home.render();
    }

    private void message(String value) {
        Toast.makeText(this, value, Toast.LENGTH_LONG).show();
    }
}
