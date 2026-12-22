package local.codex.attendanceschedule;

import android.app.Activity;
import android.app.AppOpsManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.Image;
import android.media.ImageReader;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Build;
import android.os.Process;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.WindowManager;

import java.nio.Buffer;
import java.nio.ByteBuffer;

public final class ShareCaptureService extends Service {
    private static final String CHANNEL = "wechat-screen-access";
    private static final String GRANT = "screen_capture_grant";
    private static final int NOTIFICATION_ID = 34;
    private static final long FRAME_TIMEOUT_MS = 3500;
    private static ShareCaptureService current;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable frameTimeout = () -> completeFrame(null);
    private final MediaProjection.Callback projectionEnded = new MediaProjection.Callback() {
        @Override public void onStop() {
            closeProjection(false);
            stopSelf();
        }
    };

    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private FrameCallback pending;
    private int displayWidth;
    private int displayHeight;
    private int displayDensity;

    interface FrameCallback {
        void captured(Bitmap image);
    }

    static boolean isReady() {
        return current != null;
    }

    static boolean hasPersistentGrant(Context context) {
        if (Build.VERSION.SDK_INT != Build.VERSION_CODES.Q) return false;
        try {
            return context.getSystemService(AppOpsManager.class).unsafeCheckOpNoThrow(
                    "android:project_media", Process.myUid(), context.getPackageName())
                    == AppOpsManager.MODE_ALLOWED;
        } catch (IllegalArgumentException | SecurityException error) {
            return false;
        }
    }

    static void authorize(Context context, Intent consent) {
        context.startForegroundService(new Intent(context, ShareCaptureService.class).putExtra(GRANT, consent));
    }

    static void capture(FrameCallback callback) {
        if (current == null || current.pending != null) {
            callback.captured(null);
        } else {
            current.requestFrame(callback);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationChannel channel = new NotificationChannel(CHANNEL, "微信自动发送授权", NotificationManager.IMPORTANCE_LOW);
        channel.setShowBadge(false);
        getSystemService(NotificationManager.class).createNotificationChannel(channel);
        startForeground(NOTIFICATION_ID, new Notification.Builder(this, CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle("微信自动发送已授权")
                .setContentText("在内存中核对钉钉截图和微信分享界面")
                .setContentIntent(ScheduleController.statusIntent(this))
                .setOngoing(true)
                .build());

        if (projection != null) return START_NOT_STICKY;
        Intent consent = intent == null ? null : intent.getParcelableExtra(GRANT);
        if (consent == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        try {
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK, consent);
            if (projection == null) {
                stopSelf(startId);
            } else {
                projection.registerCallback(projectionEnded, main);
                current = this;
                WeChatImageSender.recover(this);
                Log.i(ScheduleController.TAG, "WeChat in-memory screen capture authorized");
            }
        } catch (IllegalStateException | SecurityException error) {
            Log.w(ScheduleController.TAG, "Unable to start authorized screen capture", error);
            stopSelf(startId);
        }
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private void requestFrame(FrameCallback callback) {
        DisplayMetrics screen = new DisplayMetrics();
        getSystemService(WindowManager.class).getDefaultDisplay().getRealMetrics(screen);
        pending = callback;
        try {
            reader = ImageReader.newInstance(screen.widthPixels, screen.heightPixels, PixelFormat.RGBA_8888, 2);
            reader.setOnImageAvailableListener(this::readFrame, main);
            if (display == null) {
                display = projection.createVirtualDisplay("WechatShareFrame", screen.widthPixels, screen.heightPixels,
                        screen.densityDpi, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, reader.getSurface(), null, main);
                if (display == null) {
                    completeFrame(null);
                    return;
                }
            } else {
                if (displayWidth != screen.widthPixels || displayHeight != screen.heightPixels
                        || displayDensity != screen.densityDpi) {
                    display.resize(screen.widthPixels, screen.heightPixels, screen.densityDpi);
                }
                display.setSurface(reader.getSurface());
            }
            displayWidth = screen.widthPixels;
            displayHeight = screen.heightPixels;
            displayDensity = screen.densityDpi;
            main.postDelayed(frameTimeout, FRAME_TIMEOUT_MS);
        } catch (RuntimeException error) {
            Log.w(ScheduleController.TAG, "Unable to read an in-memory share frame", error);
            completeFrame(null);
        }
    }

    private void readFrame(ImageReader source) {
        if (reader != source || pending == null) return;
        Bitmap frame;
        try (Image image = source.acquireLatestImage()) {
            if (image == null) return;
            frame = copyPixels(image);
        } catch (RuntimeException error) {
            Log.w(ScheduleController.TAG, "Unable to copy an in-memory share frame", error);
            frame = null;
        }
        completeFrame(frame);
    }

    private static Bitmap copyPixels(Image image) {
        Image.Plane plane = image.getPlanes()[0];
        if (plane.getPixelStride() != 4) return null;
        int width = image.getWidth();
        int height = image.getHeight();
        int bytesPerRow = width * 4;
        int stride = plane.getRowStride();
        ByteBuffer pixels = plane.getBuffer();
        if (stride < bytesPerRow || (height - 1) * stride + bytesPerRow > pixels.remaining()) return null;
        if (stride != bytesPerRow) {
            ByteBuffer packed = ByteBuffer.allocateDirect(bytesPerRow * height);
            int offset = pixels.position();
            int end = pixels.limit();
            Buffer rows = pixels;
            for (int row = 0; row < height; row++) {
                int start = offset + row * stride;
                rows.limit(end);
                rows.position(start);
                rows.limit(start + bytesPerRow);
                packed.put(pixels);
            }
            ((Buffer) packed).flip();
            pixels = packed;
        }
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        try {
            bitmap.copyPixelsFromBuffer(pixels);
            return bitmap;
        } catch (RuntimeException error) {
            bitmap.recycle();
            throw error;
        }
    }

    private void completeFrame(Bitmap bitmap) {
        main.removeCallbacks(frameTimeout);
        FrameCallback callback = pending;
        pending = null;
        if (reader != null) {
            if (display != null) display.setSurface(null);
            reader.close();
            reader = null;
        }
        if (callback != null) callback.captured(bitmap);
        else if (bitmap != null) bitmap.recycle();
    }

    private void closeProjection(boolean stop) {
        if (current == this) current = null;
        if (display != null) {
            display.release();
            display = null;
        }
        completeFrame(null);
        if (projection != null) {
            projection.unregisterCallback(projectionEnded);
            if (stop) projection.stop();
            projection = null;
        }
    }

    @Override public void onDestroy() {
        closeProjection(true);
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) {
        return null;
    }
}
