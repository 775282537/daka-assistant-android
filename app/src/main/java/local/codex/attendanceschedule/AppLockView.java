package local.codex.attendanceschedule;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.InputFilter;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Predicate;

final class AppLockView extends ScrollView {
    private static final int ERROR_COLOR = 0xffad2532;
    private static final long FULL_PIN_DISPLAY_MS = 130;
    private static final Executor VERIFIER = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private final AppLock lock;
    private final Runnable verified;
    private final StringBuilder digits = new StringBuilder(AppLock.PIN_LENGTH);
    private final List<View> dots = new ArrayList<>(AppLock.PIN_LENGTH);
    private final List<Button> keys = new ArrayList<>(11);
    private final LinearLayout indicators;
    private final TextView status;
    private final Runnable tick = this::updateWait;
    private boolean verifying;

    AppLockView(Context context, AppLock lock, String title, boolean entry, Runnable verified, Runnable back) {
        super(context);
        this.lock = lock;
        this.verified = verified;
        setFillViewport(true);
        setBackground(frostedGlass(context));
        LinearLayout content = DetailUi.column(context);
        content.setGravity(Gravity.CENTER_VERTICAL);
        DetailUi.inset(content, 20, 20);
        addView(content, new ScrollView.LayoutParams(-1, -2));

        if (entry) {
            TextView brand = DetailUi.heading(context, "打卡小助手", 23);
            brand.setGravity(Gravity.CENTER);
            DetailUi.add(content, brand, 0);
        }
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(66), dp(66));
        iconSize.gravity = Gravity.CENTER_HORIZONTAL;
        iconSize.topMargin = dp(entry ? 34 : 0);
        content.addView(lockIcon(context), iconSize);
        TextView heading = DetailUi.heading(context, title, 28);
        heading.setGravity(Gravity.CENTER);
        DetailUi.add(content, heading, 16);
        TextView hint = DetailUi.text(context, entry ? "输入 4 位密码解锁" : "输入当前 4 位密码", 15,
                DetailUi.MUTED, false);
        hint.setGravity(Gravity.CENTER);
        DetailUi.add(content, hint, 8);

        indicators = DetailUi.row(context);
        indicators.setGravity(Gravity.CENTER);
        DetailUi.add(content, indicators, 21);
        for (int index = 0; index < AppLock.PIN_LENGTH; index++) {
            View dot = new View(context);
            dot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(14), dp(14));
            size.setMargins(dp(7), 0, dp(7), 0);
            indicators.addView(dot, size);
            dots.add(dot);
        }
        updateDots();
        status = DetailUi.text(context, "", 14, ERROR_COLOR, false);
        status.setGravity(Gravity.CENTER);
        status.setMinHeight(dp(27));
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        DetailUi.add(content, status, 12);

        String[] keypad = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫"};
        for (int row = 0; row < 4; row++) {
            LinearLayout line = DetailUi.row(context);
            for (int column = 0; column < 3; column++) {
                String digit = keypad[row * 3 + column];
                View key = digit.isEmpty() ? new View(context) : keypadButton(context, digit);
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(53), 1);
                size.setMarginStart(dp(column == 0 ? 0 : 8));
                line.addView(key, size);
            }
            DetailUi.add(content, line, row == 0 ? 4 : 8);
        }
        if (!entry) {
            DetailUi.add(content, DetailUi.action(context, "返回设置", false, back), 16);
        }
        if (lock.remainingWaitMillis() > 0) updateWait();
    }

    private Button keypadButton(Context context, String digit) {
        boolean erase = "⌫".equals(digit);
        Button key = DetailUi.action(context, digit, false, () -> {
            if (verifying) return;
            if (erase) {
                if (digits.length() > 0) digits.setLength(digits.length() - 1);
            } else {
                digits.append(digit);
            }
            DetailUi.update(status, "");
            updateDots();
            if (digits.length() == AppLock.PIN_LENGTH) verify();
        });
        key.setBackground(DetailUi.ripple(context, 0xdbffffff, 14, 0));
        key.setTextColor(DetailUi.INK);
        key.setTextSize(erase ? 21 : 24);
        if (erase) key.setContentDescription("删除一位");
        keys.add(key);
        return key;
    }

    private void verify() {
        verifying = true;
        String pin = digits.toString();
        postOnAnimation(() -> {
            if (!isAttachedToWindow()) return;
            long showUntil = SystemClock.uptimeMillis() + FULL_PIN_DISPLAY_MS;
            VERIFIER.execute(() -> {
                AppLock.Verification result = lock.verify(pin);
                long delay = Math.max(0, showUntil - SystemClock.uptimeMillis());
                MAIN.postDelayed(() -> showVerification(result), delay);
            });
        });
    }

    private void showVerification(AppLock.Verification result) {
        if (!isAttachedToWindow()) return;
        if (result == AppLock.Verification.MATCH) {
            verified.run();
            return;
        }
        clearPin();
        verifying = false;
        updateDots();
        switch (result) {
            case WRONG_PIN: DetailUi.update(status, "密码错误，请重试。"); break;
            case WAIT: updateWait(); break;
            case UNAVAILABLE: DetailUi.update(status, "无法验证密码，请重试。"); break;
        }
    }

    private void clearPin() {
        for (int index = 0; index < digits.length(); index++) digits.setCharAt(index, '\0');
        digits.setLength(0);
    }

    private void updateDots() {
        indicators.setContentDescription("已输入 " + digits.length() + " 位，共 4 位");
        for (int index = 0; index < dots.size(); index++) {
            int fill = index < digits.length() ? DetailUi.BLUE : Color.TRANSPARENT;
            dots.get(index).setBackground(DetailUi.shape(getContext(), fill, 8, fill == Color.TRANSPARENT
                    ? DetailUi.MUTED : 0));
        }
    }

    private void updateWait() {
        long wait = lock.remainingWaitMillis();
        for (Button key : keys) key.setEnabled(wait == 0);
        DetailUi.update(status, wait > 0 ? "输入错误次数过多，" + ((wait + 999) / 1000) + " 秒后重试。" : "");
        if (wait > 0) postDelayed(tick, Math.min(wait, 1000));
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(tick);
        clearPin();
        super.onDetachedFromWindow();
    }

    static DetailUi.Page passwordPage(Context context, String title, Runnable back, Predicate<String> save) {
        DetailUi.Page page = new DetailUi.Page(context, title, back);
        page.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(DetailUi.dp(context, 66),
                DetailUi.dp(context, 66));
        size.gravity = Gravity.CENTER_HORIZONTAL;
        size.topMargin = DetailUi.dp(context, 18);
        page.content.addView(lockIcon(context), size);
        TextView prompt = DetailUi.text(context, "请设置 4 位数字密码", 16, DetailUi.MUTED, false);
        prompt.setGravity(Gravity.CENTER);
        DetailUi.add(page.content, prompt, 15);
        EditText first = pinField(page.content, "新密码");
        EditText confirmation = pinField(page.content, "确认密码");
        TextView error = DetailUi.text(context, "", 14, ERROR_COLOR, false);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        DetailUi.add(page.content, error, 13);
        page.footer(DetailUi.action(context, "保存密码", true, () -> {
            String pin = first.getText().toString();
            if (!AppLock.isPin(pin)) {
                DetailUi.update(error, "请输入 4 位数字密码。");
            } else if (!pin.contentEquals(confirmation.getText())) {
                DetailUi.update(error, "两次输入的密码不一致。");
            } else if (!save.test(pin)) {
                DetailUi.update(error, "无法保存密码，请重试。");
            } else {
                context.getSystemService(InputMethodManager.class)
                        .hideSoftInputFromWindow(confirmation.getWindowToken(), 0);
                first.getText().clear();
                confirmation.getText().clear();
                back.run();
            }
        }));
        page.setFocusableInTouchMode(true);
        page.requestFocus();
        return page;
    }

    private static EditText pinField(LinearLayout content, String label) {
        Context context = content.getContext();
        TextView caption = DetailUi.heading(context, label, 15);
        DetailUi.add(content, caption, 17);
        EditText input = new EditText(context);
        input.setId(View.generateViewId());
        caption.setLabelFor(input.getId());
        input.setTextSize(19);
        input.setTextColor(DetailUi.INK);
        input.setSingleLine(true);
        input.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(AppLock.PIN_LENGTH)});
        input.setSaveEnabled(false);
        input.setMinHeight(DetailUi.dp(context, 50));
        DetailUi.inset(input, 14, 9);
        input.setBackground(DetailUi.shape(context, Color.WHITE, 13, DetailUi.LINE));
        DetailUi.add(content, input, 7);
        return input;
    }

    private static GradientDrawable frostedGlass(Context context) {
        GradientDrawable frost = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0xffc1d2f7, 0xffe9eff9, 0xfff3f6fb});
        frost.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        frost.setGradientCenter(.49f, .29f);
        frost.setGradientRadius(DetailUi.dp(context, 280));
        return frost;
    }

    private static ImageView lockIcon(Context context) {
        ImageView icon = new ImageView(context);
        icon.setImageResource(DetailUi.icon(context, "app_lock"));
        icon.setBackground(DetailUi.shape(context, 0xffdee9fd, 33, 0));
        DetailUi.inset(icon, 13, 13);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private int dp(int size) {
        return DetailUi.dp(getContext(), size);
    }
}
