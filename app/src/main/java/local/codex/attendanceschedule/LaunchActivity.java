package local.codex.attendanceschedule;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

public final class LaunchActivity extends Activity {
    private static final String DINGTALK = "com.alibaba.android.rimet";
    // The page used by DingTalk's official employee attendance guide.
    private static final Uri ATTENDANCE = Uri.parse("dingtalk://dingtalkclient/page/link")
            .buildUpon()
            .appendQueryParameter("url", "https://attend.dingtalk.com/attend/index.html"
                    + "?showmenu=false&dd_share=false&dd_progress=false&corpId=")
            .build();
    private static final Uri WORKBENCH = Uri.parse(
            "https://applink.dingtalk.com/action/switchtab?index=2&name=work");

    private long due;
    private boolean test;
    private boolean screenWasOn;
    private boolean evaluated;
    private TextView message;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        due = getIntent().getLongExtra(ScheduleController.EXTRA_DUE, 0);
        test = getIntent().getBooleanExtra(ScheduleController.EXTRA_TEST, false);
        screenWasOn = getIntent().getBooleanExtra(ScheduleController.EXTRA_SCREEN_WAS_ON, true);
        if (!ScheduleController.mayPresent(this, test, due)) {
            finish();
            return;
        }

        setShowWhenLocked(true);
        setTurnScreenOn(true);
        message = new TextView(this);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        message.setPadding(padding, padding, padding, padding);
        message.setGravity(Gravity.CENTER);
        message.setTextSize(22);
        message.setText(test && !ScheduleController.isNavigationTest(this)
                ? "正在验证息屏唤醒" : "正在打开钉钉");
        setContentView(message);
        ScheduleController.cancelNotification(this, test);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus || evaluated || message == null) return;
        evaluated = true;

        KeyguardManager keyguard = getSystemService(KeyguardManager.class);
        if (!keyguard.isKeyguardLocked()) {
            finishLaunch();
        } else if (keyguard.isKeyguardSecure()) {
            showFailure("屏幕已亮，锁屏需要手动验证。");
        } else {
            keyguard.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() { finishLaunch(); }
                @Override public void onDismissCancelled() { showFailure("屏幕已亮，系统取消了滑动锁屏解除请求。"); }
                @Override public void onDismissError() { showFailure("屏幕已亮，系统未能解除滑动锁屏。"); }
            });
        }
    }

    private void finishLaunch() {
        // Let the system finish its keyguard transition before opening a normal Activity.
        message.postDelayed(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (!getSystemService(PowerManager.class).isInteractive()
                    || getSystemService(KeyguardManager.class).isKeyguardLocked()) {
                showFailure("未确认屏幕已亮并解除锁屏。");
                return;
            }
            boolean wakeOnly = test && !ScheduleController.isNavigationTest(this);
            if (!ScheduleController.claimLaunch(this, test, due, screenWasOn)) {
                finish();
                return;
            }
            if (wakeOnly) {
                message.setText(ScheduleController.testResult(screenWasOn));
                Log.i(ScheduleController.TAG, "test activity visible; originally interactive=" + screenWasOn
                        + "; display interactive and keyguard dismissed");
                return;
            }

            Intent open = getPackageManager().getLaunchIntentForPackage(DINGTALK);
            if (open == null) {
                ScheduleController.launchResult(this, test, "未找到钉钉的启动入口。");
                message.setText("未找到钉钉的启动入口。");
                return;
            }
            openDingTalk(open);
        }, 300);
    }

    private void openDingTalk(Intent launcher) {
        boolean navigating = AttendanceNavigationService.begin(this, test);
        if (test && !navigating) {
            String unavailable = "考勤导航服务未连接，请检查无障碍开关。";
            ScheduleController.launchResult(this, true, unavailable);
            message.setText(unavailable);
            return;
        }
        if (startTarget(dingTalkLink(ATTENDANCE))) {
            AttendanceEvidence.startObservation(this, due, test);
            AttendanceNavigationService.observeDirectEntry();
            ScheduleController.launchResult(this, test, "已请求打开钉钉考勤页，等待页面加载。");
            finish();
            return;
        }
        boolean requestedWorkbench = startTarget(dingTalkLink(WORKBENCH));
        if (!requestedWorkbench && !startTarget(launcher)) {
            AttendanceNavigationService.cancel();
            ScheduleController.launchResult(this, test, "系统未能打开钉钉。");
            message.setText("系统未能打开钉钉。");
            return;
        }
        if (navigating) AttendanceEvidence.startObservation(this, due, test);
        Log.i(ScheduleController.TAG, requestedWorkbench
                ? "requested DingTalk Workbench link" : "requested DingTalk launcher activity");
        ScheduleController.launchResult(this, test, navigating
                ? "已请求打开钉钉，正在寻找考勤入口。"
                : "已请求打开钉钉。请开启考勤导航，再自动进入考勤页面。");
        finish();
    }

    private Intent dingTalkLink(Uri uri) {
        return new Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(DINGTALK)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    private boolean startTarget(Intent target) {
        try {
            startActivity(target);
            return true;
        } catch (ActivityNotFoundException | SecurityException error) {
            Log.w(ScheduleController.TAG, "DingTalk intent unavailable", error);
            return false;
        }
    }

    private void showFailure(String reason) {
        if (isFinishing() || isDestroyed()) return;
        ScheduleController.presentationFailed(this, test, due, reason);
        message.setText(reason);
    }
}
