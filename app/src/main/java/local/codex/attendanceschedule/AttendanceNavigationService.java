package local.codex.attendanceschedule;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.graphics.Path;
import android.view.accessibility.AccessibilityWindowInfo;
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
    private int dialogWindow = -1;
    private int nativeDialog = -1;
    private PopupRules.Guard popups = new PopupRules.Guard();
    private long blockedSince;
    private boolean photoPending, photoSaved;
    private String iconMatch;
    private long returnGraceUntil;
    private boolean sawDialog;
    private WorkbenchRoute route;
    private boolean sampling, retriedLink, loggedHome;
    private int workbenchAttempts;
    private long nextAction, retryLinkAt;
    private boolean requestedAttendanceTab;
    private AttendancePageReload reload;
    private AttendancePageReload.Exit oldPage;
    private int observedMiniApp = -1;
    private long rootMissingSince;
    private boolean loggedMissingRoot;
    private String launcherPackage;

    int foregroundWindow() {
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return -1;
        try { return root.getWindowId(); }
        finally { root.recycle(); }
    }

    static AttendanceNavigationService current() { return connected; }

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
        connected.resetPopups();
        connected.testSession = test;
        connected.reload = new AttendancePageReload();
        ResolveInfo launcher = context.getPackageManager().resolveActivity(
                new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_DEFAULT_ONLY);
        if (launcher != null && launcher.activityInfo != null && !"android".equals(launcher.activityInfo.packageName)) {
            connected.launcherPackage = launcher.activityInfo.packageName;
        }
        connected.deadline = SystemClock.elapsedRealtime() + LIMIT_MS;
        connected.resetRoute();
        connected.main.post(connected.poll);
        return true;
    }

    static void cancel() {
        if (connected != null) connected.clear();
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
        WeChatImageSender.recover(this);
        main.postDelayed(() -> {
            if (connected == this) AttendanceEvidence.resumeCapture(this);
        }, 1200);
    }

    static void restoreShareCapture() {
        if (connected != null) ShareCaptureRecoveryActivity.request(connected);
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if ((deadline != 0 || AttendanceEvidence.monitoring()) && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && TextUtils.equals(event.getPackageName(), PACKAGE)) {
            String cls = String.valueOf(event.getClassName());
            if (cls.endsWith("Dialog") || cls.endsWith("DialogActivity") || cls.endsWith("PopupWindow")) {
                nativeDialog = event.getWindowId();
            } else if (cls.endsWith("Activity") && nativeDialog == event.getWindowId()) nativeDialog = -1;
        }
        if (event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && TextUtils.equals(event.getPackageName(), "com.tencent.mm")) {
            WeChatImageSender.windowChanged(String.valueOf(event.getClassName()));
        } else if (deadline != 0 && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && TextUtils.equals(event.getPackageName(), PACKAGE)
                && TextUtils.equals(event.getClassName(), "com.alibaba.lightapp.runtime.ariver.TheOneActivityMainTask")) {
            observedMiniApp = event.getWindowId();
        } else if (deadline != 0 && event.getEventType() == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
                && TextUtils.equals(event.getPackageName(), PACKAGE)
                && TextUtils.equals(event.getClassName(), "com.alibaba.lightapp.runtime.activity.WebViewDialogActivity")) {
            dialogWindow = event.getWindowId();
            if (!sawDialog) RunLog.step(this, testSession, "检测到钉钉网页弹窗，等待返回工作台。");
            sawDialog = true;
        }
    }

    // Only observe WeChat window class changes while checking a submitted gesture.
    void observeShareResult(boolean enabled) {
        try {
            AccessibilityServiceInfo info = getServiceInfo();
            if (info == null) return;
            info.packageNames = enabled ? new String[]{PACKAGE, "com.tencent.mm"} : new String[]{PACKAGE};
            info.eventTypes = enabled ? AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED :
                    AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED | AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED;
            info.notificationTimeout = enabled ? 0 : 250;
            setServiceInfo(info);
        } catch (RuntimeException ignored) {
            // No receipt will be inferred when window events are unavailable.
        }
    }

    @Override
    public void onInterrupt() {
        if (deadline != 0) end("考勤导航已中断。");
    }

    @Override
    public void onDestroy() {
        clear();
        WeChatImageSender.disconnected(this);
        if (connected == this) connected = null;
        super.onDestroy();
    }

    private AccessibilityNodeInfo activeRoot() {
        AccessibilityNodeInfo root = getRootInActiveWindow();
        if (root != null) return root;
        List<AccessibilityWindowInfo> windows = getWindows();
        try {
            for (AccessibilityWindowInfo w : windows) {
                if (w.isActive() && w.isFocused() && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
                    return w.getRoot();
                }
            }
            return null;
        } finally {
            for (AccessibilityWindowInfo w : windows) w.recycle();
        }
    }

    private void inspect() {
        if (deadline == 0) return;
        long now = SystemClock.elapsedRealtime();
        if (now >= deadline) {
            if (blockedSince != 0) end("钉钉弹窗仍在遮挡，未确认安全关闭，已停止截图。");
            else if (oldPage != null || reload.waitingForClose()) end("未确认旧考勤页已退出，本次没有截图。");
            else if (rootMissingSince != 0) end("无法读取前台窗口，未能确认新考勤页。");
            else if (sawDialog) end("导航期间出现钉钉网页弹窗，未确认新考勤页，本次没有截图。");
            else if (loggedHome) end("已到钉钉首页，未确认进入新考勤页，本次没有截图。");
            else end("考勤导航超时，未找到可确认的考勤入口。");
            return;
        }
        if (!testSession && !ScheduleController.isEnabled(this)) {
            clear();
            return;
        }

        AccessibilityNodeInfo root = activeRoot();
        long delay = POLL_MS;
        try {
            if (root != null) rootMissingSince = 0;
            if (root == null) {
                popups.reset();
                if (rootMissingSince == 0) rootMissingSince = now;
                if (oldPage != null) oldPage.poll(now, -1, false);
                route.stable(-1, -1);
                if (now - rootMissingSince >= 1800 && !loggedMissingRoot) {
                    loggedMissingRoot = true;
                    RunLog.step(this, testSession, "前台窗口暂时不可读，等待核对钉钉页面。");
                }
                if (observedMiniApp >= 0 && focusedApplication(observedMiniApp)
                        && reload.needsHome(observedMiniApp, now, false)) {
                    delay = requestHome(false, "钉钉小程序窗口持续不可读");
                }
            } else if (TextUtils.equals(PACKAGE, root.getPackageName())) {
                lastForeground = now;
                returnGraceUntil = 0;
                try (Screen screen = new Screen(root)) {
                    if (SystemClock.elapsedRealtime() < deadline) delay = navigate(screen);
                }
            } else if (reload.shouldReopenFrom(
                    root.getWindowId(), root.getPackageName(), getPackageName(), launcherPackage)) {
                delay = requestHome(false, "旧考勤页已退回桌面或小助手");
            } else {
                popups.reset();
                reload.resetStall();
                route.stable(-1, -1);
                if (oldPage != null) oldPage.poll(now, -1, false);
                if (lastForeground != 0 && now - lastForeground > TRANSITION_MS) {
                    boolean returning = TextUtils.equals(root.getPackageName(), launcherPackage)
                            || TextUtils.equals(root.getPackageName(), getPackageName());
                    if (!returning || now >= returnGraceUntil) end("钉钉已离开前台，考勤导航已停止。");
                }
            }
        } finally {
            if (root != null) root.recycle();
        }
        if (deadline != 0) main.postDelayed(poll, delay);
    }

    void resetPopups() {
        popups = new PopupRules.Guard();
        nativeDialog = -1;
        blockedSince = 0;
        photoPending = photoSaved = false;
        iconMatch = null;
    }

    // While waiting for the scheduled screenshot, only dismiss overlays. Never navigate
    // to another page or change the window that was accepted by the workbench route.
    boolean popupOnOriginalWindow(int original) {
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return false;
        try {
            if (!TextUtils.equals(PACKAGE,root.getPackageName())) return false;
            try (Screen screen = new Screen(root)) {
                return screen.obstructed() || screen.windowId != original;
            }
        } finally { root.recycle(); }
    }

    String monitorPopup(int original, boolean test) {
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) { popups.reset(); return null; }
        try {
            if (!TextUtils.equals(PACKAGE,root.getPackageName()) || !focusedApplication(root.getWindowId())) {
                popups.reset();
                return null;
            }
            try (Screen screen = new Screen(root)) {
                if (screen.blocker != null) return screen.blocker;
                if (original == screen.windowId || screen.popup.rules.dialog || screen.popup.rules.update
                        || screen.popup.rules.promotion()) handlePopup(screen,test);
            }
        } finally { root.recycle(); }
        return null;
    }

    private boolean handlePopup(Screen screen, boolean test) {
        long now = SystemClock.elapsedRealtime();
        PopupControls controls = screen.popup;
        PopupRules rules = controls.rules;
        if (!rules.blocks()) {
            popups.reset();
            iconMatch = null;
            if (blockedSince != 0) {
                RunLog.step(this,test,"弹窗已消失，重新核对钉钉页面。");
                blockedSince = 0;
                if (deadline != 0) {
                    reload.resetStall();
                    nextAction = now + 500;
                    retryLinkAt = now + 10000;
                    retriedLink = false;
                    workbenchAttempts = 0;
                }
                return true;
            }
            return popups.settling(now);
        }
        if (blockedSince == 0) {
            blockedSince = now;
            RunLog.step(this,test,rules.update ? "检测到升级提示，查找稍后升级按钮。" :
                    rules.promotion() ? "检测到推广或开屏提示，核对关闭按钮。" : "发现钉钉弹窗，等待安全关闭。");
        }
        if (!focusedApplication(screen.windowId) || popups.settling(now)) {
            popups.reset();
            return true;
        }
        String key = controls.key();
        boolean ready = popups.ready(key,now);
        if (!photoPending && ready && !controls.visual()) {
            dismiss(screen,test,key);
        } else if (!photoPending && key != null && controls.visual() && now - blockedSince < 4000) {
            getPopupFrame(screen,test,key,ready);
        } else if (now - blockedSince >= (rules.splash ? 7000 : 4000)) diagnose(screen,test);
        return true;
    }

    private void dismiss(Screen screen, boolean test, String key) {
        if (!focusedApplication(screen.windowId) || (!test && !ScheduleController.isEnabled(this))) return;
        popups.issued(key,SystemClock.elapsedRealtime());
        boolean clicked = screen.popup.click();
        RunLog.step(this,test, clicked ? "已请求关闭钉钉弹窗，等待确认。" : "关闭按钮已变化或不可用，未重复点击。");
    }

    private void diagnose(Screen screen, boolean test) {
        if (!photoSaved && !photoPending && !screen.popup.privateContent && !screen.popup.rules.sensitive
                && focusedApplication(screen.windowId)) getPopupFrame(screen,test,null,false);
    }

    private void getPopupFrame(Screen before, boolean test, String icon, boolean ready) {
        if (!AttendanceEvidence.isAutoSendEnabled(this) || !ShareCaptureService.isReady()) return;
        final int window = before.windowId;
        final boolean overlay = before.popup.rules.blocks();
        final PopupRules.Guard session = popups;
        photoPending = true;
        ShareCaptureService.capture(frame -> {
            try {
                if (popups != session) return;
                photoPending = false;
                if (frame == null || connected != this || !AttendanceEvidence.isAutoSendEnabled(this)
                        || (!test && !ScheduleController.isEnabled(this))
                        || !(deadline > SystemClock.elapsedRealtime() || AttendanceEvidence.monitoring())
                        || !focusedApplication(window)) return;
                AccessibilityNodeInfo root = activeRoot();
                if (root == null) return;
                try {
                    if (root.getWindowId() != window || !TextUtils.equals(PACKAGE,root.getPackageName())) return;
                    try (Screen current = new Screen(root)) {
                        PopupControls c = current.popup;
                        if (current.blocker != null || c.privateContent || c.rules.sensitive
                                || c.rules.blocks() != overlay) return;
                        if (icon != null) {
                            boolean match = icon.equals(c.key()) && c.visual() && c.matches(frame);
                            if (match && ready && icon.equals(iconMatch)) dismiss(current,test,icon);
                            iconMatch = match ? icon : null;
                        } else if (overlay || current.onWorkbench()) {
                            photoSaved = true;
                            PopupHistory.save(this,frame,test);
                        }
                    }
                } finally { root.recycle(); }
            } finally { if (frame != null) frame.recycle(); }
        });
    }

    private long navigate(Screen screen) {
        if (screen.blocker != null) {
            end(screen.blocker);
            return POLL_MS;
        }
        long now = SystemClock.elapsedRealtime();
        if (handlePopup(screen,testSession)) {
            route.stable(-1,-1);
            if (screen.windowId == dialogWindow && blockedSince > 0 && now - blockedSince >= 4000
                    && !popups.settling(now) && reload.needsHome(screen.windowId,now,true)) {
                return requestHome(reload.recoveries() == 1,"钉钉网页弹窗仍在遮挡");
            }
            return POLL_MS;
        }
        boolean dialog = screen.windowId == dialogWindow;
        boolean attendance = !dialog && (screen.hasAttendanceTabs() || screen.confirmedAttendancePage());
        boolean mainPage = !dialog && screen.isHome();
        if (!mainPage) route.stable(-1, -1);
        if (!mainPage && !attendance) {
            if (oldPage != null) oldPage.poll(now, -1, false);
            if (reload.needsHome(screen.windowId, now, dialog)) {
                return requestHome(reload.recoveries() == 1, dialog ? "钉钉网页弹窗未消失" : "钉钉页面未切换");
            }
            return POLL_MS;
        }
        AttendancePageReload.Step step = reload.next(screen.windowId, attendance, mainPage);
        if (attendance && (step == AttendancePageReload.Step.CLOSE || step == AttendancePageReload.Step.WAIT)) {
            if (step == AttendancePageReload.Step.CLOSE) {
                // Retire the stale ID even if the close control is missing.
                reload.closeIssued(screen.windowId);
                oldPage = new AttendancePageReload.Exit(screen.windowId, now);
                RunLog.step(this, testSession, "发现旧考勤窗口，先核对并退出，禁止使用旧页面截图。");
            }
            return leaveOldPage(screen, now);
        }
        reload.resetStall();
        if (mainPage && oldPage != null) {
            oldPage = null;
            RunLog.step(this, testSession, "已确认离开旧考勤窗口，回到钉钉首页。");
        }
        switch (step) {
            case OPEN:
                // Already back at the real home page. A request to open home is not a fresh check-in.
                reload.homeRequested();
                break;
            case LIMIT:
                end("旧考勤页仍叠在前台，已停止重新打开。");
                return POLL_MS;
            case WAIT:
                if (attendance || reload.waitingForClose()) return POLL_MS;
                break;
            case READY:
                return confirmFreshPage(screen);
        }

        if (!mainPage || now < nextAction || sampling) return POLL_MS;
        if (retriedLink && deadline - now < 3500 && screen.onWorkbench()) diagnose(screen,testSession);
        if (!loggedHome) {
            loggedHome = true;
            RunLog.step(this, testSession, "已确认钉钉首页，正在检查工作台入口。");
        }
        if (screen.onWorkbench() && route.canEnter(now)) {
            if (screen.attendanceEntries.clickUnique()) {
                entered("已点击工作台的考勤入口。");
                return TRANSITION_MS;
            }
            if (now < retryLinkAt && AttendanceEvidence.isAutoSendEnabled(this)
                    && ShareCaptureService.isReady()) {
                sampleTile(screen.windowId, route);
                return POLL_MS;
            }
        } else if (!screen.onWorkbench() && workbenchAttempts < 2
                && screen.workbenchTabs.clickUnique()) {
            workbenchAttempts++;
            nextAction = now + 2300;
            ScheduleController.launchResult(this, testSession, "已请求切换到钉钉工作台。");
            return TRANSITION_MS;
        }
        if (now >= retryLinkAt && !retriedLink) {
            retriedLink = true;
            nextAction = now + 3000;
            retryLinkAt = deadline;
            route.stable(-1, -1);
            if (LaunchActivity.openWorkbench(this)) {
                RunLog.step(this, testSession, "仍在钉钉首页，重新请求工作台。");
                return TRANSITION_MS;
            }
        }
        return POLL_MS;
    }

    private long leaveOldPage(Screen screen, long now) {
        if (oldPage == null || oldPage.window != screen.windowId) {
            // Never send BACK twice to an already retired window.
            if (reload.needsHome(screen.windowId, now, true)) return requestHome(false, "旧考勤窗口再次出现");
            return POLL_MS;
        }
        // Give the initial workbench link time to replace the old activity by itself.
        if (now < nextAction && now < deadline - LIMIT_MS + 1500) return POLL_MS;
        int verified = focusedApplication(screen.windowId) ? screen.windowId : -1;
        AttendancePageReload.Exit.Action action = oldPage.poll(now, verified, false);
        if (action == AttendancePageReload.Exit.Action.LEAVE) {
            RunLog.step(this, testSession, "退出旧考勤页 · " + exitAttendance(screen.windowId, false));
            return TRANSITION_MS;
        }
        if (action == AttendancePageReload.Exit.Action.WORKBENCH) {
            return requestHome(false, "退出后仍显示旧考勤窗口");
        }
        if (action == AttendancePageReload.Exit.Action.STOP && reload.needsHome(screen.windowId, now, true)) {
            return requestHome(reload.recoveries() == 1, "旧考勤窗口持续未退出");
        }
        return POLL_MS;
    }

    private void resetRoute() {
        route = new WorkbenchRoute();
        sampling = retriedLink = loggedHome = false;
        workbenchAttempts = 0;
        nextAction = SystemClock.elapsedRealtime() + 1500;
        retryLinkAt = nextAction + 11500;
    }

    private void entered(String message) {
        route.entered(SystemClock.elapsedRealtime());
        reload.openIssued();
        nextAction = SystemClock.elapsedRealtime() + 6500;
        ScheduleController.launchResult(this, testSession, message);
    }

    private void sampleTile(int window, WorkbenchRoute session) {
        sampling = true;
        ShareCaptureService.capture(frame -> {
            try {
                if (route != session) return;
                sampling = false;
                int target = -1;
                if (frame != null && frame.getWidth() == 1080 && frame.getHeight() == 2400) {
                    int[] pixels = new int[1080 * 2400];
                    frame.getPixels(pixels, 0, 1080, 0, 0, 1080, 2400);
                    target = WorkbenchRoute.find(pixels, 1080, 2400);
                }
                if (!session.stable(window, target) || SystemClock.elapsedRealtime() >= deadline
                        || !AttendanceEvidence.isAutoSendEnabled(this)
                        || (!testSession && !ScheduleController.isEnabled(this))) return;
                tapVerifiedTile(window, target);
            } finally {
                if (frame != null) frame.recycle();
            }
        });
    }

    private void tapVerifiedTile(int window, int target) {
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return;
        try {
            if (root.getWindowId() != window || !TextUtils.equals(PACKAGE, root.getPackageName())) return;
            try (Screen current = new Screen(root)) {
                if (!current.onWorkbench() || current.obstructed() || popups.settling(SystemClock.elapsedRealtime())
                        || !current.window.contains(target % 1080, target / 1080)) return;
                Path tap = new Path();
                tap.moveTo(target % 1080, target / 1080);
                GestureDescription gesture = new GestureDescription.Builder()
                        .addStroke(new GestureDescription.StrokeDescription(tap, 0, 65)).build();
                if (dispatchGesture(gesture, null, main)) entered("已连续确认工作台的「考勤打卡」图标并请求点击。");
            }
        } finally {
            root.recycle();
        }
    }

    private long requestHome(boolean viaLauncher, String reason) {
        boolean sent = viaLauncher && LaunchActivity.bringHomeForward(this);
        if (!sent && !LaunchActivity.openWorkbench(this)) {
            end(reason + "，未能重新打开工作台。");
            return POLL_MS;
        }
        reload.homeRequested();
        observedMiniApp = -1;
        resetRoute();
        requestedAttendanceTab = false;
        returnGraceUntil = SystemClock.elapsedRealtime() + 5500;
        ScheduleController.launchResult(this, testSession, reason + (sent ? "，重新请求钉钉首页。" : "，重新请求工作台。"));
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

    private boolean focusedApplication(int id) {
        List<AccessibilityWindowInfo> windows = getWindows();
        try {
            for (AccessibilityWindowInfo w : windows) {
                if (w.getId() == id && w.isActive() && w.isFocused()
                        && w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION) return true;
            }
            return false;
        } finally {
            for (AccessibilityWindowInfo w : windows) w.recycle();
        }
    }

    // Synchronous on the main looper. Never schedule an unguarded BACK across an app switch.
    private String exitAttendance(int windowId, boolean captured) {
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return "没有可核对的前台窗口，未操作。";
        try {
            if (root.getWindowId() != windowId || !TextUtils.equals(PACKAGE, root.getPackageName())
                    || windowId == dialogWindow) return "窗口已变化，未操作。";
            try (Screen page = new Screen(root)) {
                boolean attendance = page.confirmedAttendancePage() || (!captured && page.hasAttendanceTabs());
                if (page.obstructed() || !focusedApplication(windowId) || !attendance) {
                    return "未确认原窗口仍是前台考勤页，未操作。";
                }
                if (page.clickAttendanceClose()) return "已请求关闭，等待确认退出。";
                if (page.clickBack()) return "已点左上角返回，等待确认退出。";
                if (page.hasAttendanceTabs() && page.confirmedAttendancePage() && focusedApplication(windowId)
                        && performGlobalAction(GLOBAL_ACTION_BACK)) {
                    return "已核对打卡页，执行一次系统返回。";
                }
                return "无法安全返回，等待重进工作台。";
            }
        } finally {
            root.recycle();
        }
    }

    AttendancePageReload.Exit.Action cleanupBeforeShare(AttendancePageReload.Exit exit, boolean test) {
        long now = SystemClock.elapsedRealtime();
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return exit.poll(now, -1, false);
        try {
            if (!TextUtils.equals(PACKAGE, root.getPackageName())) {
                if (TextUtils.equals("com.android.systemui", root.getPackageName())
                        || TextUtils.equals("com.huawei.HwMultiScreenShot", root.getPackageName())) {
                    return exit.poll(now, -1, false);
                }
                return AttendancePageReload.Exit.Action.STOP;
            }
            try (Screen page = new Screen(root)) {
                if (page.obstructed()) return AttendancePageReload.Exit.Action.STOP;
                boolean focused = focusedApplication(page.windowId);
                int verified = focused && page.confirmedAttendancePage() ? page.windowId : -1;
                AttendancePageReload.Exit.Action action = exit.poll(now, verified, focused && page.isHome());
                if (action == AttendancePageReload.Exit.Action.LEAVE) {
                    RunLog.step(this, test, "截图后退出 · " + exitAttendance(exit.window, true));
                } else if (action == AttendancePageReload.Exit.Action.WORKBENCH) {
                    if (LaunchActivity.openWorkbench(this)) RunLog.step(this, test, "原打卡页仍在，已请求返回工作台。");
                }
                return action;
            }
        } finally {
            root.recycle();
        }
    }

    private boolean isAttendanceTabActive(int windowId) {
        AccessibilityNodeInfo root = activeRoot();
        if (root == null) return false;
        try {
            if (root.getWindowId() != windowId || !TextUtils.equals(PACKAGE, root.getPackageName())) return false;
            try (Screen screen = new Screen(root)) {
                return !screen.obstructed() && !popups.settling(SystemClock.elapsedRealtime())
                        && screen.confirmedAttendancePage();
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
        dialogWindow = -1;
        sawDialog = false;
        returnGraceUntil = 0;
        route = null;
        requestedAttendanceTab = false;
        reload = null;
        oldPage = null;
        observedMiniApp = -1;
        rootMissingSince = 0;
        loggedMissingRoot = false;
        launcherPackage = null;
        main.removeCallbacks(poll);
    }

    private static boolean hasLabel(AccessibilityNodeInfo node, String label) {
        return label.equals(normalized(node.getText())) || label.equals(normalized(node.getContentDescription()));
    }

    private static String normalized(CharSequence label) {
        return label == null ? "" : label.toString().trim();
    }

    private final class Screen implements AutoCloseable {
        final PopupControls popup = new PopupControls();
        boolean obstructed() { return blocker != null || popup.rules.blocks(); }
        final Rect window = new Rect();
        final Set<String> otherTabs = new HashSet<>();
        final Set<String> attendanceTabs = new HashSet<>();
        final Targets workbenchTabs = new Targets();
        final Targets attendanceEntries = new Targets();
        final Targets attendanceMainTab = new Targets();
        final int windowId;
        private AccessibilityNodeInfo closeButton;
        private AccessibilityNodeInfo backButton;
        private int backControls;
        private int closeControls;
        int homeTabs;
        boolean hasWorkbenchHeader;

        boolean isHome() {
            return closeControls == 0 && (homeTabs >= 3 || otherTabs.size() >= 2);
        }

        boolean onWorkbench() {
            return isHome() && workbenchTabs.count == 1 && (workbenchTabs.selected || hasWorkbenchHeader);
        }
        boolean hasAttendanceHeader;
        boolean hasAttendanceMarker;
        String blocker;
        boolean attendanceTabSelected;

        boolean confirmedAttendancePage() {
            return homeTabs < 3 && otherTabs.size() < 2 && (hasAttendanceTabs()
                    ? attendanceTabSelected : hasAttendanceHeader && hasAttendanceMarker);
        }

        boolean hasAttendanceTabs() {
            return homeTabs < 3 && otherTabs.size() < 2 && attendanceTabs.size() == 3;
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
                popup.collect(nodes,window,getResources().getDisplayMetrics().heightPixels,
                        windowId == dialogWindow || windowId == nativeDialog, isHome() || hasAttendanceTabs());
                if (popup.rules.mandatory) blocker = "钉钉要求升级，请手动处理。";
                if (popup.rules.sensitive && popup.rules.blocks()) blocker = "钉钉需要验证或授权，请手动处理。";
            } finally {
                for (int i = 1; i < nodes.size(); i++) nodes.get(i).recycle();
            }
        }

        private void read(AccessibilityNodeInfo node) {
            if (!node.isVisibleToUser() || !TextUtils.equals(PACKAGE, node.getPackageName()) || node.isEditable()) return;
            if (hasLabel(node, "登录验证") || hasLabel(node, "重新登录") || hasLabel(node, "手机号登录")
                    || hasLabel(node, "密码登录") || hasLabel(node, "扫码登录")) {
                blocker = "钉钉需要登录验证，请手动登录。";
            } else if (hasLabel(node, "授权登录") || hasLabel(node, "同意授权") || hasLabel(node, "确认授权")
                    || hasLabel(node, "安全验证") || hasLabel(node, "身份验证")) {
                blocker = "钉钉需要手动验证或授权，已停止导航。";
            } else if (hasLabel(node, "网络连接失败") || hasLabel(node, "网络异常") || hasLabel(node, "网络连接不可用")) {
                blocker = "钉钉提示网络异常，未确认考勤页。";
            }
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
            if (position <= .12 && bounds.exactCenterX() < window.left + .18 * window.width()
                    && bounds.width() <= window.width() * .22 && bounds.height() <= window.height() * .12
                    && window.contains(bounds) && hasLabel(node, "返回") && node.isEnabled() && node.isClickable()) {
                backControls++;
                if (backButton == null) backButton = AccessibilityNodeInfo.obtain(node);
            }
            boolean workbench = hasLabel(node, WORKBENCH);
            boolean entry = hasLabel(node, ENTRY);
            if (position <= .17) {
                hasWorkbenchHeader |= workbench;
                hasAttendanceHeader |= entry;
            } else if (position >= .84) {
                boolean nativeTab = (PACKAGE + ":id/home_app_item").equals(node.getViewIdResourceName());
                String text = normalized(node.getText());
                String description = normalized(node.getContentDescription());
                if (nativeTab) {
                    homeTabs++;
                    text = WorkbenchRoute.tab(text);
                    description = WorkbenchRoute.tab(description);
                }
                if (workbench || WORKBENCH.equals(text) || WORKBENCH.equals(description)) {
                    workbenchTabs.add(node, window, WORKBENCH, true);
                    workbenchTabs.selected |= nativeTab && normalized(node.getContentDescription()).endsWith("已选中");
                } else {
                    if (OTHER_TABS.contains(text)) otherTabs.add(text);
                    else if (OTHER_TABS.contains(description)) otherTabs.add(description);
                }
            } else if (entry) {
                attendanceEntries.add(node, window, ENTRY, false);
            }

            hasAttendanceMarker |= ATTENDANCE_MARKERS.contains(normalized(node.getText()))
                    || ATTENDANCE_MARKERS.contains(normalized(node.getContentDescription()));
        }

        boolean clickBack() {
            return backControls == 1 && backButton != null && backButton.refresh()
                    && backButton.isEnabled() && backButton.isVisibleToUser() && backButton.isClickable()
                    && backButton.getWindowId() == windowId && TextUtils.equals(PACKAGE, backButton.getPackageName())
                    && hasLabel(backButton, "返回") && backButton.performAction(AccessibilityNodeInfo.ACTION_CLICK);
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
            popup.close();
            if (closeButton != null) closeButton.recycle();
            if (backButton != null) backButton.recycle();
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
