package local.codex.attendanceschedule;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

final class ScheduleSettings {
    interface Actions {
        void setAppLock(boolean enabled);
        void changeAppPin();
        void syncCalendar();
        void navigation();
        void shareAccess();
        void notifications();
        void fullFlowTest();
        void attendanceTest();
        void wakeTest();
        void screenshotTest();
        void sharePreview(boolean formal);
        void resetEvening();
    }

    final DetailUi.Page page;
    private final Context context;
    private final AppLock appLock;
    private final Switch lockSwitch;
    private final Setting changePin;
    private final TextView calendar;
    private final Setting sync;
    private final Setting navigation;
    private final Setting share;
    private final Setting service;
    private final Setting testShare;
    private final Setting proofShare;
    private final Setting resetEvening;

    ScheduleSettings(Context context, Runnable back, AppLock appLock, Actions actions) {
        this.context = context;
        this.appLock = appLock;
        page = new DetailUi.Page(context, "设置", back);

        LinearLayout lock = section("应用锁", 0);
        Setting toggle = new Setting(lock, "开启应用锁", null);
        lockSwitch = ScheduleHome.createSwitch(context, "应用锁");
        lockSwitch.setOnClickListener(view -> actions.setAppLock(lockSwitch.isChecked()));
        toggle.row.addView(lockSwitch);
        changePin = new Setting(lock, "修改密码", actions::changeAppPin);
        TextView lockHint = DetailUi.text(context, "开启后，进入应用需解锁。", 13, DetailUi.MUTED, false);
        DetailUi.add(page.content, lockHint, 8);

        LinearLayout dates = section("班休日历", 22);
        calendar = DetailUi.text(context, "", 14, DetailUi.MUTED, false);
        DetailUi.inset(calendar, 15, 13);
        dates.addView(calendar);
        sync = new Setting(dates, "同步班休", actions::syncCalendar);

        LinearLayout access = section("权限与通知", 22);
        navigation = new Setting(access, "考勤导航", actions::navigation);
        share = new Setting(access, "微信自动发送", actions::shareAccess);
        new Setting(access, "通知设置", actions::notifications);

        LinearLayout tools = section("测试工具", 22);
        new Setting(tools, "完整流程测试", actions::fullFlowTest);
        new Setting(tools, "测试打开考勤页", actions::attendanceTest);
        new Setting(tools, "测试息屏启动", actions::wakeTest);
        new Setting(tools, "测试系统截屏", actions::screenshotTest);
        testShare = new Setting(tools, "打开测试截图分享预览", () -> actions.sharePreview(false));

        LinearLayout records = section("运行记录", 22);
        service = new Setting(records, "后台服务", null);
        new Setting(records, "查看运行与测试记录", this::showRecords);
        proofShare = new Setting(records, "分享本次打卡截图", () -> actions.sharePreview(true));
        resetEvening = new Setting(records, "清除今日下班打开记录", actions::resetEvening);
        render();
    }

    void render() {
        boolean lockEnabled = appLock.isEnabled();
        lockSwitch.setChecked(lockEnabled);
        changePin.container.setVisibility(lockEnabled ? View.VISIBLE : View.GONE);
        boolean fetching = RefreshJob.isFetching();
        DetailUi.update(calendar, WorkdayCalendar.status(context));
        sync.state(fetching ? "同步中" : "", false);
        sync.row.setEnabled(!fetching);
        boolean navigationReady = AttendanceNavigationService.isEnabled(context);
        navigation.state(navigationReady ? "已开启" : "待授权", navigationReady);
        boolean autoSend = AttendanceEvidence.isAutoSendEnabled(context);
        boolean shareReady = ShareCaptureService.isReady();
        share.state(autoSend ? (shareReady ? "已开启" : "待授权") : "已关闭", autoSend && shareReady);
        boolean running = ScheduleService.isRunning();
        service.state(running ? "运行中" : ScheduleController.isEnabled(context) ? "启动中" : "已暂停", running);
        testShare.container.setVisibility(AttendanceEvidence.hasImage(context, false) ? View.VISIBLE : View.GONE);
        proofShare.container.setVisibility(AttendanceEvidence.hasImage(context, true) ? View.VISIBLE : View.GONE);
        resetEvening.container.setVisibility(ScheduleController.hasTodayEveningLaunch(context) ? View.VISIBLE : View.GONE);
    }

    private LinearLayout section(String title, int top) {
        DetailUi.add(page.content, DetailUi.heading(context, title, 17), top);
        LinearLayout group = DetailUi.card(context);
        DetailUi.add(page.content, group, 9);
        return group;
    }

    private void showRecords() {
        LinearLayout entries = DetailUi.column(context);
        String formal = ScheduleController.status(context);
        String test = ScheduleController.testStatus(context);
        addRecord(entries, "正式定时", formal.isEmpty() ? "暂无打开记录" : formal, 0);
        addRecord(entries, "单次测试", test.isEmpty() ? "暂无测试记录" : test, 15);
        addRecord(entries, "截图发送", AttendanceEvidence.status(context), 15);
        DetailUi.sheet(context, "运行与测试记录", entries, null, "完成", () -> {});
    }

    private void addRecord(LinearLayout parent, String title, String detail, int top) {
        DetailUi.add(parent, DetailUi.heading(context, title, 15), top);
        DetailUi.add(parent, DetailUi.text(context, detail, 14, DetailUi.MUTED, false), 5);
    }

    private final class Setting {
        final LinearLayout container;
        final LinearLayout row;
        final TextView detail;

        Setting(LinearLayout group, String label, Runnable action) {
            container = DetailUi.column(context);
            if (group.getChildCount() > 0) DetailUi.divider(container);
            DetailUi.add(group, container, 0);
            row = DetailUi.row(context);
            DetailUi.inset(row, 14, 9);
            row.setMinimumHeight(DetailUi.dp(context, 52));
            container.addView(row, new LinearLayout.LayoutParams(-1, -2));
            TextView title = DetailUi.text(context, label, 15, DetailUi.INK, false);
            DetailUi.equal(row, title, 0);
            detail = DetailUi.text(context, "", 13, DetailUi.MUTED, true);
            LinearLayout.LayoutParams detailSize = new LinearLayout.LayoutParams(-2, -2);
            detailSize.setMarginStart(DetailUi.dp(context, 8));
            row.addView(detail, detailSize);
            detail.setVisibility(View.GONE);
            if (action != null) {
                row.setBackground(DetailUi.ripple(context, Color.TRANSPARENT, 13, 0));
                row.setOnClickListener(view -> action.run());
                row.setFocusable(true);
                ImageView chevron = new ImageView(context);
                chevron.setImageResource(DetailUi.icon(context, "detail_chevron"));
                LinearLayout.LayoutParams chevronSize = new LinearLayout.LayoutParams(DetailUi.dp(context, 16), DetailUi.dp(context, 16));
                chevronSize.setMarginStart(DetailUi.dp(context, 7));
                row.addView(chevron, chevronSize);
            }
        }

        void state(String state, boolean ready) {
            DetailUi.update(detail, state);
            detail.setVisibility(state.isEmpty() ? View.GONE : View.VISIBLE);
            detail.setTextColor(ready ? DetailUi.GREEN : DetailUi.MUTED);
        }
    }
}
