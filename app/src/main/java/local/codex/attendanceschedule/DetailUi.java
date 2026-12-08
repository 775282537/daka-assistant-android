package local.codex.attendanceschedule;

import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class DetailUi {
    static final int BLUE = 0xff2852df;
    static final int INK = ScheduleHome.INK;
    static final int MUTED = ScheduleHome.MUTED;
    static final int LINE = 0xffe4e8ef;
    static final int WASH = 0xffeef2ff;
    static final int GREEN = 0xff137a38;

    private DetailUi() {}

    static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    static LinearLayout column(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    static LinearLayout row(Context context) {
        LinearLayout layout = new LinearLayout(context);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    static void add(LinearLayout parent, View view, int top) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(parent.getContext(), top);
        parent.addView(view, params);
    }

    static void inset(View view, int horizontal, int vertical) {
        Context context = view.getContext();
        int x = dp(context, horizontal);
        int y = dp(context, vertical);
        view.setPadding(x, y, x, y);
    }

    static void equal(LinearLayout row, View view, int before) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1);
        params.setMarginStart(dp(row.getContext(), before));
        row.addView(view, params);
    }

    static TextView text(Context context, String value, int size, int color, boolean bold) {
        TextView text = new TextView(context);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        text.setIncludeFontPadding(false);
        text.setLineSpacing(dp(context, 3), 1f);
        if (bold) text.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return text;
    }

    static TextView heading(Context context, String value, int size) {
        TextView title = text(context, value, size, INK, true);
        title.setAccessibilityHeading(true);
        return title;
    }

    static void update(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    static GradientDrawable shape(Context context, int fill, int radius, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radius));
        if (stroke != 0) drawable.setStroke(dp(context, 1), stroke);
        return drawable;
    }

    static RippleDrawable ripple(Context context, int fill, int radius, int stroke) {
        return new RippleDrawable(ColorStateList.valueOf(0x202852df), shape(context, fill, radius, stroke),
                shape(context, Color.WHITE, radius, 0));
    }

    static Button action(Context context, String label, boolean primary, Runnable click) {
        Button button = new Button(context);
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setText(label);
        button.setTextSize(16);
        button.setTextColor(primary ? Color.WHITE : BLUE);
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setMinimumHeight(dp(context, 50));
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setStateListAnimator(null);
        button.setBackground(ripple(context, primary ? BLUE : Color.WHITE, 13, primary ? 0 : LINE));
        inset(button, 9, 8);
        button.setOnClickListener(view -> click.run());
        return button;
    }

    static void divider(LinearLayout group) {
        Context context = group.getContext();
        View line = new View(context);
        line.setBackgroundColor(LINE);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, dp(context, 1));
        size.setMarginStart(dp(context, 15));
        size.setMarginEnd(dp(context, 15));
        group.addView(line, size);
    }

    static LinearLayout card(Context context) {
        LinearLayout group = column(context);
        group.setBackground(shape(context, Color.WHITE, 16, LINE));
        return group;
    }

    static int icon(Context context, String name) {
        return context.getResources().getIdentifier(name, "drawable", context.getPackageName());
    }

    static final class Page extends LinearLayout {
        final LinearLayout content;

        Page(Context context, String title, Runnable back) {
            super(context);
            setOrientation(VERTICAL);
            setBackgroundColor(ScheduleHome.BACKGROUND);
            LinearLayout header = row(context);
            inset(header, 12, 8);
            addView(header, new LayoutParams(-1, -2));
            ImageButton backButton = new ImageButton(context);
            backButton.setImageResource(icon(context, "detail_back"));
            backButton.setBackground(ripple(context, Color.TRANSPARENT, 22, 0));
            backButton.setContentDescription("返回");
            backButton.setOnClickListener(view -> back.run());
            header.addView(backButton, new LayoutParams(dp(context, 46), dp(context, 46)));
            TextView heading = heading(context, title, 24);
            header.addView(heading, new LayoutParams(0, -2, 1));

            ScrollView scroll = new ScrollView(context);
            scroll.setFillViewport(false);
            scroll.setClipToPadding(false);
            addView(scroll, new LayoutParams(-1, 0, 1));
            content = column(context);
            content.setPadding(dp(context, 20), dp(context, 10), dp(context, 20), dp(context, 26));
            scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        }

        void footer(View action) {
            divider(this);
            LinearLayout bar = column(getContext());
            inset(bar, 20, 13);
            bar.setBackgroundColor(Color.WHITE);
            addView(bar, new LayoutParams(-1, -2));
            bar.addView(action, new LayoutParams(-1, -2));
        }
    }

    static void confirm(Context context, String title, String detail, String cancel, String proceed, Runnable action) {
        sheet(context, title, text(context, detail, 15, MUTED, false), cancel, proceed, action);
    }

    static void sheet(Context context, String title, View content, String cancel, String proceed, Runnable action) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setTitle(title);
        LinearLayout panel = column(context);
        inset(panel, 21, 20);
        panel.setBackground(shape(context, Color.WHITE, 21, 0));
        panel.addView(heading(context, title, 22), new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(context);
        scroll.addView(content, new ScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams body = new LinearLayout.LayoutParams(-1, -2, 1);
        body.topMargin = dp(context, 15);
        panel.addView(scroll, body);

        LinearLayout actions = row(context);
        add(panel, actions, 20);
        if (cancel != null) equal(actions, action(context, cancel, false, dialog::dismiss), 0);
        equal(actions, action(context, proceed, true, () -> {
            dialog.dismiss();
            action.run();
        }), cancel == null ? 0 : 10);
        dialog.setContentView(panel);
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(.34f);
        window.setGravity(Gravity.BOTTOM);
        if (context instanceof MainActivity) ((MainActivity) context).trackSheet(dialog);
        dialog.show();
        window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
    }
}
