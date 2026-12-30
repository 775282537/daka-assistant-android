package local.codex.attendanceschedule;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.time.format.DateTimeFormatter;

final class AttendanceEvidence {
    static final long OBSERVATION_TIMEOUT_MS = 95_000;
    static final int PAGE_SETTLE_SECONDS = 15;
    private static final Uri IMAGES = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY);
    private static final String SCREENSHOTS = "Pictures/Screenshots/";
    private static final String PREFS = "attendance-image-share";
    private static final String STATUS = "status";
    private static final String IMAGE = "image";
    private static final String PROOF_IMAGE = "proof_image";
    private static final String OBSERVATION = "observation";
    private static final String TEST_UPDATED = "test_updated_at";
    private static final String SCHEDULE_UPDATED = "schedule_updated_at";
    private static final String STARTED = "capture_started";
    private static final String READY = "capture_ready";
    private static final String WINDOW = "capture_window";
    private static final String BOOT = "capture_boot";
    private static final String AUTO_SEND = "auto_send";
    private static final long WAIT_MS = 6500;
    private static final long RETRY_DELAY_MS = 5000;
    private static final int MAX_ATTEMPTS = 3;
    private static final String BLANK_PAGE = "截图内容空白或页面仍在加载。";
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final String DINGTALK = "com.alibaba.android.rimet";
    private static final DateTimeFormatter TIME_LABEL =
            DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(ScheduleController.ZONE);
    private static boolean capturing;
    private static Run run;

    private interface CaptureResult {
        void completed(Uri image, String error, boolean retryable);
    }

    private static final class Run {
        final boolean test;
        final String taskId;
        final PowerManager.WakeLock screen;
        boolean pageReady;
        boolean requested;
        int monitorVersion;
        int windowId;
        int attempts;
        int windowWaits;

        @SuppressWarnings("deprecation")
        Run(Context context, boolean test) {
            this.test = test;
            taskId = TaskBook.current(context,test);
            screen = context.getSystemService(PowerManager.class).newWakeLock(
                    PowerManager.SCREEN_DIM_WAKE_LOCK, "DingTalkSchedule:attendance");
            screen.acquire(OBSERVATION_TIMEOUT_MS);
        }
    }

    private AttendanceEvidence() {}

    static boolean isBusy() {
        return run != null || capturing;
    }

    static boolean monitoring() {
        return run != null && run.pageReady && !run.requested;
    }

    private static void watchPopups(Context app, Run current) {
        int version = ++current.monitorVersion;
        MAIN.postDelayed(() -> {
            if (run != current || !monitoring() || current.monitorVersion != version) return;
            if (!current.test && !ScheduleController.isEnabled(app)) return;
            AttendanceNavigationService service = AttendanceNavigationService.current();
            if (service != null) {
                String error = service.monitorPopup(current.windowId,current.test);
                if (error != null) {
                    finish(app,current,error,null);
                    return;
                }
            }
            watchPopups(app,current);
        },750);
    }

    static boolean canRead(Context context) {
        return context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }

    static void startObservation(Context context, long due, boolean test) {
        Context app = context.getApplicationContext();
        if (run != null) finish(app, run, "已有新的考勤核验任务。", null);
        WeChatImageSender.supersede(app, test);
        if (!test) state(app).edit().putLong(STARTED, System.currentTimeMillis()).remove(WINDOW).commit();
        Run current = new Run(app, test);
        run = current;
        String time = TIME_LABEL.format(Instant.ofEpochMilli(due));
        update(app, !test, time + " 正在打开钉钉打卡页。", null);
        MAIN.postDelayed(() -> {
            if (run == current) finish(app, current, time + " 考勤核验超时。", null);
        }, OBSERVATION_TIMEOUT_MS);
    }

    static void onAttendancePage(AttendanceNavigationService service, int windowId) {
        Run current = run;
        if (current == null || current.pageReady) return;
        current.pageReady = true;
        current.windowId = windowId;
        watchPopups(service.getApplicationContext(),current);
        if (!current.test) state(service).edit().putInt(WINDOW, windowId).putInt(BOOT, boot(service))
                .putLong(READY, System.currentTimeMillis()).commit();
        update(service, !current.test, "已重新进入钉钉「打卡」页，" + PAGE_SETTLE_SECONDS + " 秒后截图。", null);
        MAIN.postDelayed(() -> captureAttendancePage(service.getApplicationContext(), current),
                PAGE_SETTLE_SECONDS * 1000L);
    }

    private static int boot(Context context) {
        return android.provider.Settings.Global.getInt(context.getContentResolver(),
                android.provider.Settings.Global.BOOT_COUNT, -1);
    }

    static void clearCapture(Context context) {
        state(context).edit().remove(STARTED).remove(WINDOW).remove(BOOT).remove(READY).commit();
    }

    static void resumeCapture(AttendanceNavigationService service) {
        if (isBusy() || WeChatImageSender.isBusy()) return;
        SharedPreferences prefs = state(service);
        long start = prefs.getLong(STARTED, 0);
        if (start == 0) return;
        if (!ScheduleController.isEnabled(service) || ShareCheckpoint.load(service) != null) {
            clearCapture(service);
            return;
        }
        long now = System.currentTimeMillis();
        int windowId = prefs.getInt(WINDOW, -1);
        long ready = prefs.getLong(READY, 0);
        if (!Reliability.resumeCapture(start, now, ready, windowId, service.foregroundWindow(),
                prefs.getInt(BOOT, -1), boot(service)) || AttendanceNavigationService.activeAttendancePage(windowId) == null) {
            clearCapture(service);
            String reason = "任务中断，无法安全确认原考勤页，已停止截图。";
            TaskBook.result(service, TaskBook.current(service,false),"ERROR",reason);
            update(service, true, reason, null);
            RunLog.alert(service, reason);
            return;
        }
        Run current = new Run(service, false);
        run = current;
        current.pageReady = true;
        current.windowId = windowId;
        Context app = service.getApplicationContext();
        service.resetPopups();
        watchPopups(app,current);
        RunLog.step(app, false, "已核对同一次开机和原考勤窗口，继续等待截图。");
        MAIN.postDelayed(() -> {
            if (run == current) finish(app, current, "恢复截图超时。", null);
        }, OBSERVATION_TIMEOUT_MS - (now - start));
        MAIN.postDelayed(() -> captureAttendancePage(app, current),
                Math.max(0, ready + PAGE_SETTLE_SECONDS * 1000L - now));
    }

    static void navigationFailed(Context context, String status) {
        Run current = run;
        if (current != null && !current.pageReady) finish(context, current, status, null);
    }

    private static void captureAttendancePage(Context context, Run current) {
        if (run != current) return;
        AttendanceNavigationService service = serviceForCapture(context, current);
        if (service == null) return;
        current.attempts++;
        if (!isAutoSendEnabled(service) || !ShareCaptureService.isReady()) {
            saveAttendanceScreenshot(context, current);
            return;
        }

        // Check the page in memory first so a loading screen normally stays out of the album.
        ShareCaptureService.capture(frame -> {
            boolean blank = false;
            if (frame != null) {
                try {
                    blank = run == current && !hasPageContent(frame);
                } finally {
                    frame.recycle();
                }
            }
            if (run != current) return;
            if (blank) retryCapture(context, current, BLANK_PAGE);
            else saveAttendanceScreenshot(context, current);
        });
    }

    private static AttendanceNavigationService serviceForCapture(Context context, Run current) {
        if (!current.test && !ScheduleController.isEnabled(context)) {
            finish(context, current, "定时已暂停，本次考勤核验已停止。", null);
            return null;
        }
        AttendanceNavigationService service = AttendanceNavigationService.activeAttendancePage(current.windowId);
        if (service == null) {
            // A transient overlay must never be captured. Only the original window may resume.
            if (current.windowWaits < 6) {
                if (current.windowWaits++ == 0) RunLog.step(context, current.test, "截图前暂时看不到原打卡页，等待原窗口恢复。");
                MAIN.postDelayed(() -> captureAttendancePage(context, current), 1000);
            } else {
                finish(context, current, "截屏时未确认钉钉「打卡」页在前台。", null);
            }
        }
        return service;
    }

    private static void saveAttendanceScreenshot(Context context, Run current) {
        AttendanceNavigationService service = serviceForCapture(context, current);
        if (service == null) return;
        // A crash after requesting a system screenshot must never reissue that request.
        if (!current.test && !state(context).edit().remove(WINDOW).commit()) {
            finish(context, current, "无法记录截图进度，任务已停止。", null);
            return;
        }
        current.requested = true;
        capture(service, DINGTALK, (image, error, retryable) -> {
            if (run != current) return;
            if (image == null) {
                if (retryable) retryCapture(context, current, error);
                else finish(service, current, error, null);
                return;
            }
            String imageError = checkScreenshot(service, image);
            if (service.popupOnOriginalWindow(current.windowId)) {
                retryCapture(context,current,"截图时检测到弹窗遮挡，已拒绝分享该图。");
                return;
            }
            if (imageError != null) {
                retryCapture(context, current, imageError);
                return;
            }
            if (!isAutoSendEnabled(service)) {
                finish(service, current, "已保存钉钉原始截图。微信自动发送已关闭。", image);
            } else {
                finish(service, current, "已取得钉钉原始截图，正在准备微信分享。", image);
                WeChatImageSender.start(service, image, !current.test, current.windowId);
            }
        });
    }

    private static String checkScreenshot(Context context, Uri image) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = 2;
        try (InputStream input = context.getContentResolver().openInputStream(image)) {
            Bitmap screenshot = BitmapFactory.decodeStream(input, null, options);
            if (screenshot == null) return "无法读取本次截图。";
            try {
                return hasPageContent(screenshot) ? null : BLANK_PAGE;
            } finally {
                screenshot.recycle();
            }
        } catch (IOException | RuntimeException failure) {
            return "无法读取本次截图。";
        }
    }

    private static boolean hasPageContent(Bitmap screen) {
        int width = AttendanceImageQuality.THUMB_WIDTH;
        int height = AttendanceImageQuality.THUMB_HEIGHT;
        Bitmap thumbnail = Bitmap.createScaledBitmap(screen, width, height, true);
        try {
            int[] pixels = new int[width * height];
            thumbnail.getPixels(pixels, 0, width, 0, 0, width, height);
            return AttendanceImageQuality.hasContent(pixels);
        } finally {
            if (thumbnail != screen) thumbnail.recycle();
        }
    }

    private static void retryCapture(Context context, Run current, String reason) {
        if (current.attempts >= MAX_ATTEMPTS) {
            finish(context, current, "已重试两次。" + reason + "本次截图发送已停止。", null);
            return;
        }
        if (current.requested) {
            current.requested = false;
            watchPopups(context,current);
        }
        update(context, !current.test, reason + "5 秒后重试（第 " + current.attempts + " 次）。", null);
        MAIN.postDelayed(() -> captureAttendancePage(context, current), RETRY_DELAY_MS);
    }

    private static void finish(Context context, Run current, String status, Uri image) {
        if (run != current) return;
        run = null;
        if (!current.test) clearCapture(context);
        if (current.screen.isHeld()) current.screen.release();
        if (image == null) TaskBook.result(context,current.taskId,"ERROR",status);
        else TaskBook.captured(context,current.taskId,image,isAutoSendEnabled(context),status);
        update(context, !current.test, status, image);
        if (image == null && !current.test && ScheduleController.isEnabled(context)) RunLog.alert(context, status);
    }

    static void testCapture(AccessibilityService service) {
        capture(service, null, (image, error, retryable) -> update(service, false, image != null
                ? "已取得本次测试截图，可以打开微信分享预览。" : error, image));
    }

    private static void capture(AccessibilityService service, String source, CaptureResult result) {
        if (capturing) {
            result.completed(null, "已有截图任务正在进行。", false);
            return;
        }
        if (!canRead(service)) {
            result.completed(null, "请先允许读取系统截屏。", false);
            return;
        }
        long before;
        try {
            before = latestId(service);
        } catch (SecurityException | IllegalArgumentException error) {
            result.completed(null, "无法读取系统截屏目录。", false);
            return;
        }
        long capturedAfter = System.currentTimeMillis() / 1000;
        if (!service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT)) {
            result.completed(null, "系统拒绝截屏请求。", true);
            return;
        }
        capturing = true;
        waitForImage(service.getApplicationContext(), source, before, capturedAfter,
                SystemClock.elapsedRealtime() + WAIT_MS, result);
    }

    private static long latestId(Context context) {
        try (Cursor rows = context.getContentResolver().query(IMAGES,
                new String[]{"_id"}, "relative_path = ?", new String[]{SCREENSHOTS}, "_id DESC")) {
            return rows != null && rows.moveToFirst() ? rows.getLong(0) : -1;
        }
    }

    private static void waitForImage(Context context, String source, long before,
                                     long capturedAfter, long deadline, CaptureResult result) {
        MAIN.postDelayed(() -> {
            Uri image = null;
            String error = null;
            try (Cursor rows = context.getContentResolver().query(IMAGES, new String[]{"_id", "_display_name"},
                    "relative_path = ? AND _id > ? AND date_added >= ? AND is_pending = 0",
                    new String[]{SCREENSHOTS, Long.toString(before), Long.toString(capturedAfter)}, "_id DESC")) {
                if (rows != null && rows.moveToFirst()) {
                    long id = rows.getLong(0);
                    String file = rows.getString(1);
                    if (rows.moveToNext()) {
                        error = "发现多张新截屏，无法确认本次图片。";
                    } else if (source != null && (file == null || !file.contains(source))) {
                        error = "新截屏与钉钉页面不符。";
                    } else {
                        image = ContentUris.withAppendedId(IMAGES, id);
                    }
                } else if (SystemClock.elapsedRealtime() < deadline) {
                    waitForImage(context, source, before, capturedAfter, deadline, result);
                    return;
                } else {
                    error = "未读到本次系统截屏，请检查截屏权限。";
                }
            } catch (SecurityException | IllegalArgumentException failure) {
                capturing = false;
                result.completed(null, "读取本次系统截屏失败。", false);
                return;
            }
            capturing = false;
            result.completed(image, error, image == null);
        }, 400);
    }

    static boolean isCurrent(Context context, Uri uri, boolean proof) {
        return uri.toString().equals(state(context).getString(imageKey(proof), ""));
    }

    static boolean openPreview(Context context, boolean proof) {
        String image = state(context).getString(imageKey(proof), "");
        if (image.isEmpty() || !canRead(context)) return false;
        Uri uri = Uri.parse(image);
        try (Cursor rows = context.getContentResolver().query(uri,
                new String[]{"_display_name"}, null, null, null)) {
            if (rows == null || !rows.moveToFirst()) {
                update(context, proof, "截图已移除。", null);
                return false;
            }
        } catch (SecurityException | IllegalArgumentException error) {
            update(context, proof, "无法读取截图。", null);
            return false;
        }
        Intent share = new Intent(Intent.ACTION_SEND)
                .setType("image/jpeg")
                .setPackage("com.tencent.mm")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!(context instanceof Activity)) share.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        share.setClipData(android.content.ClipData.newRawUri(proof ? "考勤截图" : "测试截图", uri));
        try {
            context.startActivity(share);
            return true;
        } catch (android.content.ActivityNotFoundException | SecurityException error) {
            update(context, proof, "系统未提供微信图片分享入口。", uri);
            return false;
        }
    }

    static void shareStatus(Context context, boolean proof, Uri original, String status) {
        shareStatus(context,proof,original,status,"ERROR");
    }

    static void shareStatus(Context context, boolean proof, Uri original, String status, String outcome) {
        TaskBook.shareResult(context,proof,original,outcome,status);
        update(context, proof, status, original);
    }

    static boolean isAutoSendEnabled(Context context) {
        return state(context).getBoolean(AUTO_SEND, true);
    }

    static void setAutoSendEnabled(Context context, boolean enabled) {
        state(context).edit().putBoolean(AUTO_SEND, enabled).commit();
        if (!enabled) WeChatImageSender.cancel(context);
    }

    static boolean hasImage(Context context, boolean proof) {
        return !state(context).getString(imageKey(proof), "").isEmpty() && canRead(context);
    }

    static String status(Context context) {
        SharedPreferences prefs = state(context);
        return prefs.getString(STATUS, "微信 2 截图分享测试")
                + "\n" + prefs.getString(OBSERVATION, "等待下次定时截图。");
    }

    static String recentSummary(Context context) {
        SharedPreferences prefs = state(context);
        boolean scheduled = prefs.contains(OBSERVATION)
                && prefs.getLong(SCHEDULE_UPDATED, 0) >= prefs.getLong(TEST_UPDATED, 0);
        String latest = prefs.getString(scheduled ? OBSERVATION : STATUS, "");
        if (latest.isEmpty()) return "暂无发送记录";
        if (latest.contains("提交本次原始截图")) {
            return scheduled ? "最近截图已提交发送" : "最近测试已提交发送";
        }
        return latest;
    }

    private static void update(Context context, boolean proof, String status, Uri image) {
        state(context).edit().putString(proof ? OBSERVATION : STATUS, status)
                .putLong(proof ? SCHEDULE_UPDATED : TEST_UPDATED, System.currentTimeMillis())
                .putString(imageKey(proof), image == null ? "" : image.toString()).commit();
        RunLog.step(context, !proof, status);
        Log.i(ScheduleController.TAG, (proof ? "考勤截图 " : "截图测试 ") + status);
    }

    private static String imageKey(boolean proof) {
        return proof ? PROOF_IMAGE : IMAGE;
    }

    private static SharedPreferences state(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
