package local.codex.attendanceschedule;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Path;
import android.graphics.Point;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;

final class WeChatImageSender {
    static final long LIMIT_MS = 65_000;
    private static final long SETTLE_MS = 1800;
    private static final int CHECKS_PER_SCREEN = 3;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static WeChatImageSender active;

    private final AccessibilityService service;
    private final Uri image;
    private final boolean proof;
    private final WeChatShareScreen screens;
    private final PowerManager.WakeLock screen;
    private WeChatShareScreen.Stage stage = WeChatShareScreen.Stage.CLONE;
    private int attempts;

    static boolean isBusy() {
        return active != null;
    }

    @SuppressWarnings("deprecation")
    private WeChatImageSender(AccessibilityService service, Uri image, boolean proof) throws IOException {
        this.service = service;
        this.image = image;
        this.proof = proof;
        screens = new WeChatShareScreen(service.getAssets());
        screen = service.getSystemService(PowerManager.class).newWakeLock(
                PowerManager.SCREEN_DIM_WAKE_LOCK, "DingTalkSchedule:wechat-share");
    }

    static void start(AccessibilityService service, Uri image, boolean proof) {
        if (!AttendanceEvidence.isAutoSendEnabled(service)) return;
        if (!ShareCaptureService.isReady()) {
            AttendanceEvidence.shareStatus(service, proof, image, "已截屏。请在工具首页授权微信自动发送。");
            return;
        }
        AccessibilityServiceInfo info = service.getServiceInfo();
        if (info == null || (info.getCapabilities() & AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES) == 0) {
            AttendanceEvidence.shareStatus(service, proof, image, "请重新开启「打开钉钉考勤页」无障碍服务，以启用自动点击。");
            return;
        }
        if (active != null) active.finish("已停止上一次微信分享。");
        try {
            WeChatImageSender session = new WeChatImageSender(service, image, proof);
            active = session;
            session.screen.acquire(LIMIT_MS);
            MAIN.postDelayed(session::inspect, SETTLE_MS);
            MAIN.postDelayed(() -> session.finish("微信自动发送超时，请检查手机当前页面。"), LIMIT_MS);
        } catch (IOException | RuntimeException failure) {
            Log.w(ScheduleController.TAG, "WeChat share screen initialization failed", failure);
            if (active != null) active.finish("无法准备微信分享识别。");
            else AttendanceEvidence.shareStatus(service, proof, image, "无法准备微信分享识别。");
        }
    }

    private void inspect() {
        if (!shouldContinue()) return;
        attempts++;
        ShareCaptureService.capture(frame -> {
            if (frame == null) {
                if (ShareCaptureService.isReady()) retry("未读到微信分享界面。");
                else finish("屏幕捕获授权已结束，请在工具首页重新授权。");
                return;
            }
            Point button = null;
            try {
                if (active == this) button = locate(frame);
            } catch (IOException | RuntimeException failure) {
                // No gesture is performed after an unreadable frame.
            } finally {
                frame.recycle();
            }
            if (!shouldContinue()) return;
            if (button == null) {
                retry(stage == WeChatShareScreen.Stage.CLONE ? "无法确认微信 2。"
                        : "无法确认「我自己的微信」及本次图片。");
                return;
            }
            tap(button);
        });
    }

    private boolean shouldContinue() {
        if (active != this) return false;
        if (!AttendanceEvidence.isAutoSendEnabled(service)) {
            finish("微信自动发送已关闭，本次原图已保存。");
            return false;
        }
        if (proof && !ScheduleController.isEnabled(service)) {
            finish("定时已暂停，已停止自动分享。");
            return false;
        }
        return true;
    }

    private Point locate(Bitmap frame) throws IOException {
        if (stage != WeChatShareScreen.Stage.CONFIRM) return screens.find(stage, frame, null);
        try (InputStream source = service.getContentResolver().openInputStream(image)) {
            Bitmap original = BitmapFactory.decodeStream(source);
            try {
                return screens.find(stage, frame, original);
            } finally {
                if (original != null) original.recycle();
            }
        }
    }

    private void retry(String error) {
        if (active != this) return;
        if (attempts >= CHECKS_PER_SCREEN) {
            finish(error + " 请在微信分享界面核对。");
        } else {
            MAIN.postDelayed(this::inspect, SETTLE_MS);
        }
    }

    private void tap(Point button) {
        Path path = new Path();
        path.moveTo(button.x, button.y);
        GestureDescription gesture = new GestureDescription.Builder()
                .addStroke(new GestureDescription.StrokeDescription(path, 0, 65)).build();
        boolean requested = service.dispatchGesture(gesture, new AccessibilityService.GestureResultCallback() {
            @Override public void onCompleted(GestureDescription gesture) {
                if (active != WeChatImageSender.this) return;
                if (stage == WeChatShareScreen.Stage.CONFIRM) {
                    finish("已在微信 2 向「我自己的微信」提交本次原始截图。");
                    return;
                }
                stage = stage == WeChatShareScreen.Stage.CLONE ? WeChatShareScreen.Stage.CONTACT
                        : WeChatShareScreen.Stage.CONFIRM;
                attempts = 0;
                MAIN.postDelayed(WeChatImageSender.this::inspect, SETTLE_MS);
            }

            @Override public void onCancelled(GestureDescription gesture) {
                finish("微信发送操作已中断。");
            }
        }, MAIN);
        if (!requested) finish("系统未允许操作微信分享界面。");
    }

    private void finish(String status) {
        if (active != this) return;
        active = null;
        if (screen.isHeld()) screen.release();
        AttendanceEvidence.shareStatus(service, proof, image, status);
    }
}
