package local.codex.attendanceschedule;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

public final class LaunchActivity extends Activity {
    private static final String DINGTALK = "com.alibaba.android.rimet";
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
            waitForNetwork(0);
        }, 300);
    }

    private void waitForNetwork(int seconds) {
        if (isFinishing() || isDestroyed()) return;
        boolean wakeOnly = test && !ScheduleController.isNavigationTest(this);
        if (!wakeOnly && !HealthCheck.online(this)) {
            if (seconds == 0) RunLog.step(this, test, "网络未就绪，最多等待 15 秒。");
            if (seconds >= 15 || !ScheduleController.mayPresent(this, test, due)) {
                showFailure("未检测到可用网络，已停止本次任务。");
                finish();
                return;
            }
            message.setText("等待网络恢复");
            message.postDelayed(() -> waitForNetwork(seconds + 1), 1000);
            return;
        }
        if (getSystemService(KeyguardManager.class).isKeyguardLocked() || !hasWindowFocus()) {
            showFailure("启动前界面已锁定或离开前台。");
            finish();
            return;
        }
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

        String failure = openDingTalk(this, due, test);
        if (failure == null) finish();
        else message.setText(failure);
    }

    static String openDingTalk(Activity activity, long due, boolean test) {
        if (test) TaskBook.begin(activity,due,true);
        Intent launcher = activity.getPackageManager().getLaunchIntentForPackage(DINGTALK);
        if (launcher == null) {
            return recordLaunchFailure(activity, test, "未找到钉钉的启动入口。");
        }
        boolean navigating = AttendanceNavigationService.begin(activity, test);
        if (test && !navigating) {
            return recordLaunchFailure(activity, true, "考勤导航服务未连接，请检查无障碍开关。");
        }
        if (!navigating) {
            TaskBook.failure(activity,due,"导航未连接，无法自动截图。");
            RunLog.alert(activity, "导航未连接，无法自动截图。");
        }
        if (!openWorkbench(activity)) {
            AttendanceNavigationService.cancel();
            return recordLaunchFailure(activity, test, "系统未能打开钉钉。");
        }
        if (navigating) AttendanceEvidence.startObservation(activity, due, test);
        ScheduleController.launchResult(activity, test, navigating
                ? "已请求打开钉钉工作台，等待确认考勤入口。"
                : "已请求打开钉钉。请开启考勤导航，再自动进入考勤页面。");
        return null;
    }

    private static String recordLaunchFailure(Activity activity, boolean test, String failure) {
        TaskBook.result(activity,TaskBook.current(activity,test),"ERROR",failure);
        ScheduleController.launchResult(activity, test, failure);
        if (!test) RunLog.alert(activity, failure);
        return failure;
    }

    private static Intent dingTalkLink(Uri uri) {
        return new Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .setPackage(DINGTALK)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }

    static boolean openWorkbench(Context context) {
        return startTarget(context, dingTalkLink(WORKBENCH)) || bringHomeForward(context);
    }

    // Bring the existing home activity forward without clearing other DingTalk activities.
    static boolean bringHomeForward(Context context) {
        Intent launcher = context.getPackageManager().getLaunchIntentForPackage(DINGTALK);
        return launcher != null && startTarget(context, launcher.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
    }

    private static boolean startTarget(Context context, Intent target) {
        try {
            context.startActivity(target);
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
