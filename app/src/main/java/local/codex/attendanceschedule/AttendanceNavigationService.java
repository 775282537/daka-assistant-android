package local.codex.attendanceschedule;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class AttendanceNavigationService extends AccessibilityService {
    private static final String PACKAGE = "com.alibaba.android.rimet";
    private static final String WORKBENCH = "工作台";
    private static final String ENTRY = "考勤打卡";
    private static final String H5_TAB_LABEL = PACKAGE + ":id/h5_tabbaritem_txticon";
    private static final String H5_CLOSE = PACKAGE + ":id/close_layout";
    private static final Set<String> OTHER_TABS = new HashSet<>();
    private static final Set<String> ATTENDANCE_MARKERS = new HashSet<>();
    private static final long LIMIT_MS = 32_000;
    private static final long POLL_MS = 450;
    private static final long TRANSITION_MS = 900;
    private static final int MAX_NODES = 650;

    static {
        java.util.Collections.addAll(OTHER_TABS,
                "消息", "通讯录", "文档", "协作", "钉盘", "我的", "我的钉钉", "待办", "会议", "闪记");
        java.util.Collections.addAll(ATTENDANCE_MARKERS,
                "打卡记录", "打卡统计", "考勤统计", "上班打卡", "下班打卡", "今天打卡", "今日打卡");
    }

    private static AttendanceNavigationService connected;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable poll = this::inspect;
    private long deadline;
    private long lastForeground;
    private boolean testSession;
    private boolean directEntry;
    private boolean requestedWorkbench;
    private boolean requestedEntry;
    private boolean requestedAttendanceTab;
    private AttendancePageReload reload;
    private String launcherPackage;

    static boolean isEnabled(Context context) {
        AccessibilityManager manager = context.getSystemService(AccessibilityManager.class);
        for (AccessibilityServiceInfo info : manager.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK)) {
            ServiceInfo service = info.getResolveInfo().serviceInfo;
            if (context.getPackageName().equals(service.packageName)
                    && AttendanceNavigationService.class.getName().equals(service.name)) {
                return true;
            }
        }
        return false;
    }

    static boolean begin(Context context, boolean test) {
        if (connected == null || !isEnabled(context)) return false;
        connected.clear();
        connected.testSession = test;
        connected.reload = new AttendancePageReload();
        ResolveInfo launcher = context.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY);
        if (launcher != null && launcher.activityInfo != null && !"android".equals(launcher.activityInfo.packageName)) {
            connected.launcherPackage = launcher.activityInfo.packageName;
        }
        connected.deadline = SystemClock.elapsedRealtime() + LIMIT_MS;
        connected.main.post(connected.poll);
        return true;
    }

    static void cancel() {
        if (connected != null) connected.clear();
    }

    static void observeDirectEntry() {
        if (connected != null && connected.deadline != 0) {
            connected.directEntry = true;
        }
    }

    static AttendanceNavigationService activeAttendancePage(int windowId) {
        AttendanceNavigationService service = connected;
        return service != null && service.isAttendanceTabActive(windowId) ? service : null;
    }

    static void requestScreenshotTest(Context context) {
        if (connected == null) {
            android.widget.Toast.makeText(context, "请开启考勤导航权限后再测试。",
                    android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        AttendanceEvidence.testCapture(connected);
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        connected = this;
        restoreShareCapture();
    }

    static void restoreShareCapture() {
        if (connected != null) ShareCaptureRecoveryActivity.request(connected);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // Foreground checks are bounded to the active navigation request.
    }

    @Override
    public void onInterrupt() {
        if (deadline != 0) end("考勤导航已中断。");
    }

    @Override
    public void onDestroy() {
        clear();
        if (connected == this) connected = null;
        super.onDestroy();
    }

    private void inspect() {
        if (deadline == 0) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= deadline) {
            if (reload.waitingForClose()) end("未确认旧考勤页已退出，本次没有截图。");
            else end(directEntry || requestedEntry ? "已请求打开考勤入口，未确认进入考勤页。"
                        : "考勤导航超时，未找到可确认的考勤入口。");
            return;
        }
        if (!testSession && !ScheduleController.isEnabled(this)) {
            clear();
            return;
        }

        AccessibilityNodeInfo root = getRootInActiveWindow();
        long delay = POLL_MS;
        try {
            if (root != null && TextUtils.equals(PACKAGE, root.getPackageName())) {
                lastForeground = now;
                try (Screen screen = new Screen(root)) {
                    if (SystemClock.elapsedRealtime() < deadline) delay = navigate(screen);
                }
            } else if (root != null && reload.shouldReopenFrom(
                    root.getWindowId(), root.getPackageName(), getPackageName(), launcherPackage)) {
                delay = reopenAttendancePage();
            } else if (root != null && lastForeground != 0 && now - lastForeground > TRANSITION_MS) {
                end("钉钉已离开前台，考勤导航已停止。");
            }
        } finally {
            if (root != null) root.recycle();
        }
        if (deadline != 0) main.postDelayed(poll, delay);
    }

    private long navigate(Screen screen) {
        boolean attendance = screen.hasAttendanceTabs() || screen.confirmedAttendancePage();
        boolean mainPage = screen.closeControls == 0 && screen.otherTabs.size() >= 2;
        AttendancePageReload.Step step = reload.next(screen.windowId, attendance, mainPage);
        switch (step) {
            case CLOSE:
                if (screen.clickAttendanceClose()) {
                    reload.closeIssued(screen.windowId);
                    ScheduleController.launchResult(this, testSession, "已请求关闭旧考勤页。");
                    return TRANSITION_MS;
                }
                return POLL_MS;
            case OPEN:
                return reopenAttendancePage();
            case LIMIT:
                end("旧考勤页仍叠在前台，已停止重新打开。");
                return POLL_MS;
            case WAIT:
                if (attendance || reload.waitingForClose()) return POLL_MS;
                break;
            case READY:
                return confirmFreshPage(screen);
        }

        if (requestedEntry || screen.otherTabs.size() < 2 || screen.workbenchTabs.count != 1) {
            return POLL_MS;
        }

        if (screen.workbenchTabs.selected || screen.hasWorkbenchHeader) {
            if (screen.attendanceEntries.clickUnique()) {
                requestedEntry = true;
                ScheduleController.launchResult(this, testSession, "已请求打开考勤入口，正在确认页面。");
                return TRANSITION_MS;
            }
        } else if (!requestedWorkbench && screen.workbenchTabs.clickUnique()) {
            requestedWorkbench = true;
            ScheduleController.launchResult(this, testSession, "已请求切换到钉钉工作台。");
            return TRANSITION_MS;
        }
        return POLL_MS;
    }

    private long reopenAttendancePage() {
        if (!LaunchActivity.openAttendanceLink(this)) {
            end("旧考勤页已退出，但系统未能重新打开考勤页。");
            return POLL_MS;
        }
        reload.openIssued();
        directEntry = true;
        requestedWorkbench = false;
        requestedEntry = false;
        requestedAttendanceTab = false;
        ScheduleController.launchResult(this, testSession, "旧考勤页已退出，正在重新打开考勤页。");
        return TRANSITION_MS;
    }

    private long confirmFreshPage(Screen screen) {
        if (screen.hasAttendanceTabs()) {
            if (screen.attendanceTabSelected) {
                reachedAttendancePage(screen.windowId);
            } else if (!requestedAttendanceTab && screen.attendanceMainTab.clickUnique()) {
                requestedAttendanceTab = true;
                ScheduleController.launchResult(this, testSession, "已请求切换到钉钉考勤的「打卡」标签。");
                return TRANSITION_MS;
            }
            return POLL_MS;
        }
        if (screen.confirmedAttendancePage()) {
            reachedAttendancePage(screen.windowId);
        }
        return POLL_MS;
    }

    private void reachedAttendancePage(int windowId) {
        AttendanceEvidence.onAttendancePage(this, windowId);
        end("已重新进入钉钉考勤的「打卡」页。");
    }

    private boolean isAttendanceTabActive(int windowId) {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root == null) return false;
        try {
            if (root.getWindowId() != windowId || !TextUtils.equals(PACKAGE, root.getPackageName())) return false;
            try (Screen screen = new Screen(root)) {
                return screen.confirmedAttendancePage();
            }
        } finally {
            root.recycle();
        }
    }

    private void end(String status) {
        boolean test = testSession;
        clear();
        ScheduleController.launchResult(this, test, status);
        AttendanceEvidence.navigationFailed(this, status);
    }

    private void clear() {
        deadline = 0;
        lastForeground = 0;
        testSession = false;
        directEntry = false;
        requestedWorkbench = false;
        requestedEntry = false;
        requestedAttendanceTab = false;
        reload = null;
        launcherPackage = null;
        main.removeCallbacks(poll);
    }

    private static boolean hasLabel(AccessibilityNodeInfo node, String label) {
        return label.equals(normalized(node.getText())) || label.equals(normalized(node.getContentDescription()));
    }

    private static String normalized(CharSequence label) {
        return label == null ? "" : label.toString().trim();
    }

    private static final class Screen implements AutoCloseable {
        final Rect window = new Rect();
        final Set<String> otherTabs = new HashSet<>();
        final Set<String> attendanceTabs = new HashSet<>();
        final Targets workbenchTabs = new Targets();
        final Targets attendanceEntries = new Targets();
        final Targets attendanceMainTab = new Targets();
        final int windowId;
        private AccessibilityNodeInfo closeButton;
        private int closeControls;
        boolean hasWorkbenchHeader;
        boolean hasAttendanceHeader;
        boolean hasAttendanceMarker;
        boolean attendanceTabSelected;

        boolean confirmedAttendancePage() {
            return otherTabs.size() < 2 && (hasAttendanceTabs()
                    ? attendanceTabSelected : hasAttendanceHeader && hasAttendanceMarker);
        }

        boolean hasAttendanceTabs() {
            return otherTabs.size() < 2 && attendanceTabs.size() == 3;
        }

        Screen(AccessibilityNodeInfo root) {
            windowId = root.getWindowId();
            root.getBoundsInScreen(window);
            if (window.isEmpty()) return;

            List<AccessibilityNodeInfo> nodes = new ArrayList<>();
            nodes.add(root);
            int visited = 0;
            try {
                while (visited < nodes.size() && visited < MAX_NODES) {
                    AccessibilityNodeInfo node = nodes.get(visited++);
                    read(node);
                    for (int i = 0; i < node.getChildCount() && nodes.size() < MAX_NODES; i++) {
                        AccessibilityNodeInfo child = node.getChild(i);
                        if (child != null) nodes.add(child);
                    }
                }
            } finally {
                for (int i = 1; i < nodes.size(); i++) nodes.get(i).recycle();
            }
        }

        private void read(AccessibilityNodeInfo node) {
            if (!node.isVisibleToUser() || !TextUtils.equals(PACKAGE, node.getPackageName()) || node.isEditable()) return;
            if (H5_TAB_LABEL.equals(node.getViewIdResourceName())) {
                String text = normalized(node.getText());
                if ("打卡".equals(text) || "统计".equals(text) || "设置".equals(text)) {
                    attendanceTabs.add(text);
                }
                if ("打卡".equals(text)) {
                    attendanceMainTab.add(node, window, "打卡", true);
                    attendanceTabSelected |= node.isSelected() || attendanceMainTab.selected;
                }
            }
            Rect bounds = new Rect();
            node.getBoundsInScreen(bounds);
            if (bounds.isEmpty() || !Rect.intersects(window, bounds)) return;

            double position = (bounds.exactCenterY() - window.top) / window.height();
            if (H5_CLOSE.equals(node.getViewIdResourceName())) {
                closeControls++;
                if (closeButton == null && position <= .17 && bounds.exactCenterX() > window.left + .8 * window.width()
                        && hasLabel(node, "关闭") && node.isClickable() && node.isEnabled()) {
                    closeButton = AccessibilityNodeInfo.obtain(node);
                }
            }
            boolean workbench = hasLabel(node, WORKBENCH);
            boolean entry = hasLabel(node, ENTRY);
            if (position <= .17) {
                hasWorkbenchHeader |= workbench;
                hasAttendanceHeader |= entry;
            } else if (position >= .84) {
                if (workbench) {
                    workbenchTabs.add(node, window, WORKBENCH, true);
                } else {
                    String text = normalized(node.getText());
                    String description = normalized(node.getContentDescription());
                    if (OTHER_TABS.contains(text)) otherTabs.add(text);
                    else if (OTHER_TABS.contains(description)) otherTabs.add(description);
                }
            } else if (entry) {
                attendanceEntries.add(node, window, ENTRY, false);
            }

            hasAttendanceMarker |= ATTENDANCE_MARKERS.contains(normalized(node.getText()))
                    || ATTENDANCE_MARKERS.contains(normalized(node.getContentDescription()));
        }

        boolean clickAttendanceClose() {
            return closeControls == 1 && closeButton != null && closeButton.refresh()
                    && closeButton.isEnabled() && closeButton.isVisibleToUser() && closeButton.isClickable()
                    && closeButton.getWindowId() == windowId && TextUtils.equals(PACKAGE, closeButton.getPackageName())
                    && H5_CLOSE.equals(closeButton.getViewIdResourceName()) && hasLabel(closeButton, "关闭")
                    && closeButton.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }

        @Override
        public void close() {
            if (closeButton != null) closeButton.recycle();
            workbenchTabs.close();
            attendanceEntries.close();
            attendanceMainTab.close();
        }
    }

    private static final class Targets implements AutoCloseable {
        AccessibilityNodeInfo target;
        AccessibilityNodeInfo labelNode;
        String label;
        int count;
        boolean selected;

        void add(AccessibilityNodeInfo source, Rect window, String expectedLabel, boolean tab) {
            if (count > 1) return;
            AccessibilityNodeInfo node = AccessibilityNodeInfo.obtain(source);
            boolean isSelected = false;
            for (int step = 0; node != null && step < 4; step++) {
                Rect bounds = new Rect();
                node.getBoundsInScreen(bounds);
                if (!safeTarget(node, window, bounds, tab)) break;
                isSelected |= node.isSelected();
                if (node.isClickable()) {
                    if (target == null) {
                        target = node;
                        labelNode = AccessibilityNodeInfo.obtain(source);
                        label = expectedLabel;
                        count = 1;
                        selected = isSelected;
                        return;
                    }
                    if (target.equals(node)) {
                        selected |= isSelected;
                    } else {
                        count = 2;
                    }
                    break;
                }
                AccessibilityNodeInfo parent = node.getParent();
                node.recycle();
                node = parent;
            }
            if (node != null) node.recycle();
        }

        private boolean safeTarget(AccessibilityNodeInfo node, Rect window, Rect bounds, boolean tab) {
            if (!node.isVisibleToUser() || !node.isEnabled() || node.isEditable() || node.isScrollable()
                    || !TextUtils.equals(PACKAGE, node.getPackageName()) || !window.contains(bounds)) {
                return false;
            }
            // Bound ancestor lookup to an individual label, tab or tile, never an entire content row/page.
            double position = (bounds.exactCenterY() - window.top) / window.height();
            return tab ? position >= .84 && bounds.width() < window.width() * .45
                    && bounds.height() < window.height() * .17
                    : position > .17 && position < .84 && bounds.width() < window.width() * .94
                    && bounds.height() < window.height() * .28;
        }

        boolean clickUnique() {
            return count == 1 && labelNode.refresh() && target.refresh()
                    && labelNode.isVisibleToUser() && target.isVisibleToUser() && target.isEnabled()
                    && hasLabel(labelNode, label) && target.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }

        @Override
        public void close() {
            if (target != null) target.recycle();
            if (labelNode != null) labelNode.recycle();
        }
    }
}
