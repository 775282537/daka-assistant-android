package local.codex.attendanceschedule;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.app.KeyguardManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Path;
import android.graphics.Point;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.IOException;
import java.io.InputStream;

final class WeChatImageSender {
    static final long LIMIT_MS = Reliability.EXPIRE_MS;
    private static final String UNCERTAIN = "发送操作可能已提交，未确认结果。请核对微信，已停止自动重发。";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeChatImageSender active;
    private final AttendanceNavigationService service;
    private final ShareCheckpoint task;
    private final boolean proof;
    private final WeChatShareScreen screens;
    private final PowerManager.WakeLock screen;
    private final Reliability.Receipt receipt = new Reliability.Receipt();
    private WeChatShareScreen.Stage stage;
    private long stageStart;
    private int generation;
    private String failure;
    private boolean receiptSeen;
    private boolean tapComplete;
    private boolean waiting;
    private final Runnable timeout = () -> finish("微信分享超时，原图已保存。", true);

    static boolean isBusy() { return active != null; }

    @SuppressWarnings("deprecation")
    private WeChatImageSender(AttendanceNavigationService service, ShareCheckpoint task, boolean proof) throws IOException {
        this.service = service;
        this.task = task;
        this.proof = proof;
        screens = new WeChatShareScreen(service.getAssets());
        screen = service.getSystemService(PowerManager.class).newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK, "DingTalkSchedule:wechat-share");
    }

    static void start(AttendanceNavigationService service, Uri image, boolean proof, int windowId) {
        ShareCheckpoint task = ShareCheckpoint.create(service, image, proof);
        if (task == null || (proof && !task.save(service))) {
            String error = "无法保存本次图片校验信息，已停止自动发送。";
            AttendanceEvidence.shareStatus(service, proof, image, error);
            if (proof) RunLog.alert(service, error);
            return;
        }
        begin(service, task, proof, windowId);
    }

    static void recover(Context context) {
        if (active != null || AttendanceEvidence.isBusy()) return;
        ShareCheckpoint task = ShareCheckpoint.load(context);
        if (task == null) return;
        boolean current = task.record.equals(TaskBook.current(context,false)) &&
                AttendanceEvidence.isCurrent(context, task.uri, true);
        boolean enabled = ScheduleController.isEnabled(context) && AttendanceEvidence.isAutoSendEnabled(context);
        if (!Reliability.canResume(enabled, current, task.submitted, task.round, task.age())) {
            ShareCheckpoint.clear(context);
            String message = task.submitted ? UNCERTAIN : "中断的分享已失效或已达到重试上限，未重新发送。";
            if (current) AttendanceEvidence.shareStatus(context, true, task.uri, message, task.submitted ? "VERIFY" : "ERROR");
            else RunLog.step(context, false, message);
            if (enabled) RunLog.alert(context, message);
            return;
        }
        AttendanceNavigationService service = AttendanceNavigationService.current();
        if (service == null) return;
        RunLog.step(context, false, "检测到中断，继续校验原图。");
        begin(service, task, true, -1);
    }

    static void cancel(Context context) {
        if (active != null) active.finish("自动发送已停止，原图已保存。", false);
        ShareCheckpoint.clear(context);
    }

    static void supersede(Context context, boolean test) {
        if (active != null) active.finish("新任务开始，停止上次分享。", true);
        if (!test) ShareCheckpoint.clear(context);
    }

    static void disconnected(AttendanceNavigationService service) {
        if (active == null || active.service != service) return;
        if (active.task.submitted || !active.proof) active.finish("导航服务已断开。", true);
        else {
            active.note("导航服务已断开，等待恢复后核对原图。");
            active.release();
        }
    }

    private static void begin(AttendanceNavigationService service, ShareCheckpoint task, boolean proof, int windowId) {
        try {
            WeChatImageSender session = new WeChatImageSender(service, task, proof);
            active = session;
            long remain = Math.max(1, LIMIT_MS - task.age());
            session.screen.acquire(remain);
            MAIN.postDelayed(session.timeout, remain);
            if (windowId >= 0) {
                // Only a newly captured image may exit its original attendance page.
                AttendancePageReload.Exit exit = new AttendancePageReload.Exit(windowId, SystemClock.elapsedRealtime());
                session.later(() -> session.prepareShare(exit), 800);
            } else {
                session.later(session::open, Math.max(0, task.nextTry - System.currentTimeMillis()));
            }
        } catch (IOException | RuntimeException error) {
            if (active != null) active.release();
            if (proof) ShareCheckpoint.clear(service);
            String reason = "无法准备微信分享识别，原图已保存。";
            AttendanceEvidence.shareStatus(service, proof, task.uri, reason);
            if (proof) RunLog.alert(service, reason);
        }
    }

    private void prepareShare(AttendancePageReload.Exit exit) {
        AttendancePageReload.Exit.Action action = AttendancePageReload.Exit.Action.STOP;
        if (unlocked() && AttendanceNavigationService.current() == service) {
            try {
                action = service.cleanupBeforeShare(exit, !proof);
            } catch (RuntimeException ignored) {
                // A lost accessibility window must never lose the already verified screenshot.
            }
        }
        if (action == AttendancePageReload.Exit.Action.HOME || action == AttendancePageReload.Exit.Action.STOP) {
            note(action == AttendancePageReload.Exit.Action.HOME
                    ? "确认已返回钉钉首页，继续分享本次原图。"
                    : "未确认打卡页退出，停止返回操作，继续分享本次原图。");
            open();
            return;
        }
        // No exit callback is queued once sharing starts, even after a retry or process restart.
        later(() -> prepareShare(exit), 500);
    }

    private void later(Runnable action, long delay) {
        int ticket = generation;
        MAIN.postDelayed(() -> {
            if (active == this && ticket == generation && allowed()) action.run();
        }, delay);
    }

    private boolean allowed() {
        if (active != this) return false;
        if (!AttendanceEvidence.isAutoSendEnabled(service) || (proof && !ScheduleController.isEnabled(service))) {
            finish("已暂停自动发送。", false);
            return false;
        }
        if (task.age() < 0 || task.age() >= LIMIT_MS || !AttendanceEvidence.isCurrent(service, task.uri, proof)) {
            finish("图片已过期或已更换，未继续发送。", true);
            return false;
        }
        return true;
    }

    private boolean save() {
        if (!proof || task.save(service)) return true;
        finish("无法保存分享进度，已停止自动发送。", true);
        return false;
    }

    private boolean unlocked() {
        return service.getSystemService(PowerManager.class).isInteractive()
                && !service.getSystemService(KeyguardManager.class).isKeyguardLocked();
    }

    private void open() {
        DeviceStatus.Layout layout = new DeviceStatus.Layout(service);
        if (!layout.supported || layout.version.isEmpty()) {
            finish("微信或显示设置与识别样本不符，已保留原图。请在运行状态中核对。",true);
            return;
        }
        if (!unlocked() || !ShareCaptureService.isReady() || !HealthCheck.online(service)) {
            if (!waiting) {
                waiting = true;
                note(!unlocked() ? "等待屏幕解锁。" : !ShareCaptureService.isReady()
                        ? "等待恢复微信截图授权。" : "网络暂不可用，等待联网。");
                if (!ShareCaptureService.isReady()) AttendanceNavigationService.restoreShareCapture();
            }
            later(this::open, 2000);
            return;
        }
        waiting = false;
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info == null || (info.getCapabilities() & AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) == 0) {
            finish("请检查考勤导航无障碍服务。", true);
            return;
        }
        if (!Reliability.canResume(true, task.matches(service, proof), task.submitted, task.round, task.age())) {
            finish("无法确认本次原图或已达到重试上限。", true);
            return;
        }
        task.round++;
        task.nextTry = 0;
        if (!save()) return;
        note("第 " + task.round + " 次打开微信分享，已核对本次截图。");
        if (!AttendanceEvidence.openPreview(service, proof)) {
            retry("无法打开微信分享。");
            return;
        }
        enter(WeChatShareScreen.Stage.CLONE);
    }

    private void enter(WeChatShareScreen.Stage next) {
        stage = next;
        stageStart = SystemClock.elapsedRealtime();
        failure = stage == WeChatShareScreen.Stage.CLONE ? "未识别微信 2。"
                : stage == WeChatShareScreen.Stage.CONTACT ? "未能唯一识别指定联系人。" : "未确认收件人、空配文及本次原图。";
        later(this::inspect, Reliability.POLL_MS);
    }

    private boolean expired() {
        if (Reliability.waitForPage(SystemClock.elapsedRealtime() - stageStart)) return false;
        retry(failure);
        return true;
    }

    private void inspect() {
        if (expired()) return;
        int ticket = generation;
        ShareCaptureService.capture(frame -> {
            Point button = null;
            try {
                if (ticket != generation || !allowed()) return;
                if (frame == null) failure = "未能读取微信分享画面。";
                else button = locate(frame);
            } catch (IOException | RuntimeException e) {
                failure = "读取本次图片或微信页面失败。";
            } finally {
                if (frame != null) frame.recycle();
            }
            if (active != this || ticket != generation || expired()) return;
            if (button == null || !unlocked() || !HealthCheck.online(service)) {
                later(this::inspect, Reliability.POLL_MS);
                return;
            }
            tap(button);
        });
    }

    private Point locate(Bitmap frame) throws IOException {
        if (stage != WeChatShareScreen.Stage.CONFIRM) return screens.find(stage, frame, null);
        try (InputStream source = service.getContentResolver().openInputStream(task.uri)) {
            Bitmap original = BitmapFactory.decodeStream(source);
            try {
                return screens.find(stage, frame, original);
            } finally {
                if (original != null) original.recycle();
            }
        }
    }

    private void retry(String reason) {
        if (active != this) return;
        if (!Reliability.canRetry(task.round, task.submitted, task.age())) {
            finish(reason + " 已停止自动分享。", true);
            return;
        }
        generation++;
        task.nextTry = System.currentTimeMillis() + Reliability.RETRY_MS;
        if (!save()) return;
        note(reason + "15 秒后仅重试分享原图。");
        later(this::open, Reliability.RETRY_MS);
    }

    private void tap(Point button) {
        if (!allowed()) return;
        if (!new DeviceStatus.Layout(service).supported) {
            finish("显示设置已变化，已停止自动操作。", true);
            return;
        }
        if (stage == WeChatShareScreen.Stage.CONFIRM) {
            if (!task.matches(service, proof)) {
                finish("原图校验失败，已取消发送。", true);
                return;
            }
            // Durable fence before dispatch, even if the process dies before the callback.
            task.submitted = true;
            if (!save()) return;
            service.observeShareResult(true);
            note("收件人和图片已确认，准备提交。");
            later(() -> finish(UNCERTAIN, true), 12000);
        }
        Path path = new Path();
        path.moveTo(button.x, button.y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 65)).build();
        try {
            boolean requested = service.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
                @Override public void onCompleted(GestureDescription gesture) {
                    if (active != WeChatImageSender.this) return;
                    if (task.submitted) {
                        tapComplete = true;
                        note("已点击发送，等待微信返回。");
                        verify();
                    } else if (stage == WeChatShareScreen.Stage.CLONE) {
                        note("已选择微信 2，等待联系人列表。");
                        enter(WeChatShareScreen.Stage.CONTACT);
                    } else {
                        note("已选择指定联系人，等待核对图片。");
                        enter(WeChatShareScreen.Stage.CONFIRM);
                    }
                }
                @Override public void onCancelled(GestureDescription gesture) {
                    retry("分享操作已中断。");
                }
            }, MAIN);
            if (!requested) retry("系统拒绝执行分享操作。");
        } catch (RuntimeException failure) { retry("微信操作异常。"); }
    }

    static void windowChanged(String className) {
        if (active == null || !active.task.submitted) return;
        if (active.receipt.observe(className)) {
            active.receiptSeen = true;
            active.verify();
        }
    }

    private void verify() {
        if (tapComplete && receiptSeen) {
            DeviceStatus.Layout layout = new DeviceStatus.Layout(service);
            if (layout.supported && !layout.version.isEmpty())
                service.getSharedPreferences("health",0).edit().putString("verified_build",layout.build).apply();
            finish("已在微信 2 提交本次原始截图，已观察到转发页返回会话。", false);
        }
    }

    private void note(String text) { RunLog.step(service, !proof, text); }

    private void release() {
        active = null;
        MAIN.removeCallbacks(timeout);
        if (task.submitted) service.observeShareResult(false);
        if (screen.isHeld()) screen.release();
    }

    private void finish(String status, boolean alert) {
        if (active != this) return;
        if (task.submitted && !(tapComplete && receiptSeen)) {
            status = UNCERTAIN;
            alert = true;
        }
        release();
        if (proof) ShareCheckpoint.clear(service);
        if (AttendanceEvidence.isCurrent(service, task.uri, proof))
            AttendanceEvidence.shareStatus(service, proof, task.uri, status,
                    task.submitted ? (tapComplete && receiptSeen ? "DONE" : "VERIFY") : "ERROR");
        else note(status);
        if (alert && proof) RunLog.alert(service, status);
    }
}
