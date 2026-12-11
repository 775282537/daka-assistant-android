package local.codex.attendanceschedule;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.media.projection.MediaProjectionManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

public final class ShareCaptureRecoveryActivity extends Activity {
    private static final int RECOVER_CAPTURE = 1;
    private static final long REQUEST_TIMEOUT_MS = 3000;
    private static long lastRequestAt = -REQUEST_TIMEOUT_MS;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable timeout = () -> {
        finishActivity(RECOVER_CAPTURE);
        finish();
    };

    static void request(Context context) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastRequestAt < REQUEST_TIMEOUT_MS || !canRecover(context)) return;
        lastRequestAt = now;
        try {
            context.startActivity(new Intent(context, ShareCaptureRecoveryActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (RuntimeException error) {
            Log.w(ScheduleController.TAG, "Unable to request automatic screen capture recovery", error);
        }
    }

    private static boolean canRecover(Context context) {
        return ScheduleController.isEnabled(context) && AttendanceEvidence.isAutoSendEnabled(context)
                && !ShareCaptureService.isReady() && ShareCaptureService.hasPersistentGrant(context);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!canRecover(this)) {
            finish();
            return;
        }
        main.postDelayed(timeout, REQUEST_TIMEOUT_MS);
        if (state != null) return;
        try {
            MediaProjectionManager manager = getSystemService(MediaProjectionManager.class);
            startActivityForResult(manager.createScreenCaptureIntent(), RECOVER_CAPTURE);
        } catch (RuntimeException error) {
            Log.w(ScheduleController.TAG, "Unable to start the screen capture permission activity", error);
            finish();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != RECOVER_CAPTURE) return;
        try {
            if (resultCode == RESULT_OK && data != null && canRecover(this)) {
                ShareCaptureService.authorize(this, data);
                Log.i(ScheduleController.TAG, "Automatic screen capture recovery accepted by Android");
            }
        } catch (IllegalStateException | SecurityException error) {
            Log.w(ScheduleController.TAG, "Unable to restart the screen capture service", error);
        } finally {
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        main.removeCallbacks(timeout);
        super.onDestroy();
    }
}
