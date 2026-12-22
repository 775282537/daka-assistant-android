package local.codex.attendanceschedule;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.function.Consumer;

final class ScheduleHome extends ScrollView {
    static final int BACKGROUND = 0xfff4f6fa;
    static final int INK = 0xff141d2e;
    static final int MUTED = 0xff5f6875;
    private static final int BLUE = 0xff2852df;
    private static final int LINE = 0xffe4e8ef;
    private static final int GREEN = 0xff137a38;
    private static final int HERO_GREEN = 0xff5fe579;
    private static final int HERO_DETAIL = 0xffedf2ff;
    private static final int GRAY_DOT = 0xffa3aab7;
    private static final int TRACK_ON = 0xff23c164;
    private static final int TRACK_OFF = 0xffaab4c5;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M月d日 E", Locale.SIMPLIFIED_CHINESE);

    private final TextView nextTime;
    private final TextView nextDetail;
    private final TextView scheduleState;
    private final View scheduleDot;
    private final Switch scheduleSwitch;
    private final TimeCell morning;
    private final TimeCell evening;
    private final TextView shareState;
    private final Switch shareSwitch;
    private final TextView shareResult;
    private final TextView health, healthHint, skipHint;
    private boolean renderingSwitches;

    ScheduleHome(MainActivity context, Runnable settings, Runnable toggle, Runnable editTimes,
                 Consumer<Boolean> toggleShare) {
        super(context);
        setBackgroundColor(BACKGROUND);
        setFillViewport(true);
        setClipToPadding(false);
        LinearLayout body = column();
        body.setPadding(dp(14), dp(12), dp(14), dp(24));
        addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout top = row();
        top.setPadding(dp(7), 0, 0, 0);
        body.addView(top);
        String appName = context.getApplicationInfo().loadLabel(context.getPackageManager()).toString();
        TextView title = label(appName, 27, INK, true);
        title.setAccessibilityHeading(true);
        top.addView(title, weight());
        ImageButton gear = new ImageButton(context);
        int gearIcon = getResources().getIdentifier("settings_icon", "drawable", context.getPackageName());
        gear.setImageResource(gearIcon != 0 ? gearIcon : android.R.drawable.ic_menu_preferences);
        gear.setScaleType(ImageButton.ScaleType.CENTER_INSIDE);
        gear.setPadding(dp(11), dp(11), dp(11), dp(11));
        gear.setBackground(surface(Color.TRANSPARENT, 22, 0, 0x1b2852df));
        gear.setContentDescription("设置");
        gear.setOnClickListener(view -> settings.run());
        top.addView(gear, new LinearLayout.LayoutParams(dp(48), dp(48)));

        LinearLayout hero = column();
        hero.setPadding(dp(18), dp(12), dp(13), dp(15));
        hero.setBackground(shape(BLUE, 17, 0));
        place(body, hero, 10);
        LinearLayout heroHeader = row();
        hero.addView(heroHeader);
        TextView nextHeading = label("下次打开钉钉", 17, Color.WHITE, true);
        nextHeading.setAccessibilityHeading(true);
        heroHeader.addView(nextHeading, weight());
        scheduleDot = dot(heroHeader, HERO_GREEN);
        scheduleState = label("", 13, Color.WHITE, true);
        addSpaced(heroHeader, scheduleState, 6);
        scheduleSwitch = createSwitch(context, "定时开关");
        scheduleSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!renderingSwitches) toggle.run();
        });
        addSpaced(heroHeader, scheduleSwitch, 7);

        nextTime = label("", 55, Color.WHITE, true);
        nextTime.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
        nextTime.setFontFeatureSettings("tnum");
        place(hero, nextTime, 7);
        nextDetail = label("", 15, HERO_DETAIL, false);
        place(hero, nextDetail, 7);

        LinearLayout status = row();
        status.setPadding(dp(14),dp(12),dp(12),dp(12));
        status.setBackground(DetailUi.ripple(context,Color.WHITE,15,LINE));
        status.setOnClickListener(v -> context.tools("health"));
        LinearLayout info = column();
        status.addView(info,weight());
        health = label("",16,GREEN,true);
        info.addView(health);
        healthHint = label("",12,MUTED,false);
        place(info,healthHint,5);
        addSpaced(status,label("检查详情  ›",14,BLUE,true),8);
        place(body,status,12);

        LinearLayout shortcuts = row();
        DetailUi.equal(shortcuts, shortcut("任务日历",() -> context.tools("calendar")),0);
        DetailUi.equal(shortcuts, shortcut("截图管理",() -> context.tools("archive")),7);
        DetailUi.equal(shortcuts, shortcut("临时跳过",() -> context.tools("skip")),7);
        place(body,shortcuts,10);
        skipHint = label("",13,DeviceStatus.AMBER,true);
        skipHint.setOnClickListener(v -> context.tools("skip"));
        place(body,skipHint,8);

        LinearLayout scheduleHeading = row();
        scheduleHeading.setPadding(dp(5), 0, 0, 0);
        place(body, scheduleHeading, 11);
        TextView scheduleTitle = label("打卡时间", 23, INK, true);
        scheduleTitle.setAccessibilityHeading(true);
        scheduleHeading.addView(scheduleTitle, weight());
        Button edit = action("编辑", BLUE, surface(Color.TRANSPARENT, 12, 0, 0x202852df), 16, editTimes);
        scheduleHeading.addView(edit, new LinearLayout.LayoutParams(dp(57), dp(45)));
        TextView dayRule = label("法定工作日 · 北京时间", 14, MUTED, false);
        dayRule.setPadding(dp(5), 0, 0, 0);
        place(body, dayRule, 1);

        LinearLayout slots = row();
        slots.setBackground(shape(Color.WHITE, 15, LINE));
        slots.setPadding(dp(4), dp(13), dp(4), dp(13));
        place(body, slots, 14);
        morning = new TimeCell("上班");
        slots.addView(morning.panel, weight());
        View divider = new View(context);
        divider.setBackgroundColor(LINE);
        slots.addView(divider, new LinearLayout.LayoutParams(dp(1), dp(76)));
        evening = new TimeCell("下班");
        slots.addView(evening.panel, weight());

        LinearLayout wechat = column();
        wechat.setPadding(dp(16), dp(16), dp(16), dp(15));
        wechat.setBackground(shape(Color.WHITE, 15, LINE));
        place(body, wechat, 14);
        LinearLayout shareHeader = row();
        wechat.addView(shareHeader);
        TextView shareTitle = label("微信截图", 21, INK, true);
        shareTitle.setAccessibilityHeading(true);
        shareHeader.addView(shareTitle, weight());
        shareState = label("", 14, GREEN, true);
        addSpaced(shareHeader, shareState, 7);
        shareSwitch = createSwitch(context, "微信截图自动发送");
        shareSwitch.setOnCheckedChangeListener((button, checked) -> {
            if (!renderingSwitches) toggleShare.accept(checked);
        });
        addSpaced(shareHeader, shareSwitch, 8);
        View rule = new View(context);
        rule.setBackgroundColor(LINE);
        LinearLayout.LayoutParams ruleSize = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(1));
        ruleSize.topMargin = dp(13);
        wechat.addView(rule, ruleSize);
        place(wechat, label("微信 2 · 我自己的微信", 16, INK, false), 13);
        shareResult = label("", 14, MUTED, false);
        place(wechat, shareResult, 7);
    }

    private TextView shortcut(String title,Runnable click) {
        TextView view = label(title,14,BLUE,true);
        view.setMinHeight(dp(46));
        view.setGravity(Gravity.CENTER);
        view.setBackground(DetailUi.ripple(getContext(),0xffe9efff,12,0));
        view.setOnClickListener(v -> click.run());
        return view;
    }

    static Switch createSwitch(Context context, String description) {
        Switch control = new Switch(context);
        control.setContentDescription(description);
        control.setShowText(false);
        control.setSplitTrack(false);
        control.setSwitchMinWidth(DetailUi.dp(context, 44));
        control.setMinHeight(DetailUi.dp(context, 44));
        control.setPadding(DetailUi.dp(context, 5), 0, 0, 0);
        control.setThumbTintList(null);
        control.setTrackTintList(null);
        GradientDrawable thumb = DetailUi.shape(context, Color.WHITE, 11, 0x1a141d2e);
        thumb.setSize(DetailUi.dp(context, 21), DetailUi.dp(context, 21));
        control.setThumbDrawable(thumb);
        StateListDrawable tracks = new StateListDrawable();
        tracks.addState(new int[]{android.R.attr.state_checked}, switchTrack(context, TRACK_ON));
        tracks.addState(new int[0], switchTrack(context, TRACK_OFF));
        control.setTrackDrawable(tracks);
        return control;
    }

    private static InsetDrawable switchTrack(Context context, int color) {
        GradientDrawable track = DetailUi.shape(context, color, 14, 0);
        track.setSize(DetailUi.dp(context, 44), DetailUi.dp(context, 18));
        int inset = DetailUi.dp(context, 2);
        return new InsetDrawable(track, 0, inset, 0, inset);
    }

    void render() {
        Context context = getContext();
        boolean enabled = ScheduleController.isEnabled(context);
        long next = ScheduleController.nextScheduled(context);
        boolean autoSend = AttendanceEvidence.isAutoSendEnabled(context);
        boolean authorized = ShareCaptureService.isReady();
        renderingSwitches = true;
        scheduleSwitch.setChecked(enabled);
        shareSwitch.setChecked(autoSend && authorized);
        renderingSwitches = false;
        set(scheduleState, enabled ? "定时已开启" : "定时已暂停");
        scheduleDot.setBackground(shape(enabled ? HERO_GREEN : GRAY_DOT, 10, 0));
        if (enabled && next > 0) {
            ZonedDateTime due = Instant.ofEpochMilli(next).atZone(ScheduleController.ZONE);
            LocalDate today = LocalDate.now(ScheduleController.ZONE);
            String prefix = due.toLocalDate().equals(today) ? "今天 · " : "";
            String period = ScheduleController.isEveningSlot(context, next) ? "下班" : "上班";
            set(nextTime, TIME.format(due));
            set(nextDetail, prefix + DATE.format(due) + " · " + period);
        } else {
            set(nextTime, "—");
            set(nextDetail, enabled ? "暂无已确认的工作日" : "开启后按打卡时间运行");
        }
        morning.render(ScheduleController.window(context, true));
        evening.render(ScheduleController.window(context, false));
        set(shareState, autoSend ? (authorized ? "已开启" : "待授权") : "已关闭");
        shareState.setTextColor(autoSend && authorized ? GREEN : MUTED);
        set(shareResult, AttendanceEvidence.recentSummary(context));
        DeviceStatus status = new DeviceStatus(context);
        set(health, "●  " + status.label());
        health.setTextColor(status.color());
        set(healthHint,!enabled ? "开启定时后将自动巡检" : !status.issues.isEmpty() ? status.issues.get(0)
                : status.checked <= 0 ? "后台服务、权限和定时计划正常"
                : "最近巡检  " + DateTimeFormatter.ofPattern("M月d日 HH:mm").withZone(ScheduleController.ZONE)
                    .format(Instant.ofEpochMilli(status.checked)));
        java.util.Map.Entry<String,Integer> skip = ScheduleController.skips(context)
                .ceilingEntry(LocalDate.now(ScheduleController.ZONE).toString());
        skipHint.setVisibility(skip == null ? GONE : VISIBLE);
        if (skip != null) set(skipHint,"  已跳过  " + skip.getKey() + "  " + PlannerUi.slot(skip.getValue()) + "  ›");
    }

    private final class TimeCell {
        final LinearLayout panel = column();
        final TextView value = label("", 32, INK, true);
        final TextView mode = label("", 14, MUTED, false);

        TimeCell(String period) {
            panel.setPadding(dp(14), dp(4), dp(8), dp(4));
            panel.addView(label(period, 16, MUTED, true));
            value.setFontFeatureSettings("tnum");
            place(panel, value, 5);
            place(panel, mode, 5);
        }

        void render(ScheduleWindow window) {
            boolean fixed = window.start == window.end;
            value.setTextSize(fixed ? 32 : 18);
            String start = ScheduleWindow.format(window.start);
            set(value, fixed ? start : start + "–" + ScheduleWindow.format(window.end));
            set(mode, fixed ? "固定时间" : "随机时间段");
        }
    }

    private LinearLayout column() {
        LinearLayout result = new LinearLayout(getContext());
        result.setOrientation(LinearLayout.VERTICAL);
        return result;
    }

    private LinearLayout row() {
        LinearLayout result = new LinearLayout(getContext());
        result.setGravity(Gravity.CENTER_VERTICAL);
        return result;
    }

    private LinearLayout.LayoutParams weight() {
        return new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1);
    }

    private void addSpaced(LinearLayout host, View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        params.setMarginStart(dp(margin));
        host.addView(view, params);
    }

    private void place(LinearLayout host, View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(margin);
        host.addView(view, params);
    }

    private View dot(LinearLayout host, int color) {
        View dot = new View(getContext());
        dot.setBackground(shape(color, 10, 0));
        host.addView(dot, new LinearLayout.LayoutParams(dp(9), dp(9)));
        return dot;
    }

    private TextView label(String text, int size, int color, boolean bold) {
        TextView result = new TextView(getContext());
        result.setText(text);
        result.setTextSize(size);
        result.setTextColor(color);
        result.setIncludeFontPadding(false);
        if (bold) result.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return result;
    }

    private Button action(String text, int color, RippleDrawable background, int size, Runnable clicked) {
        Button result = new Button(getContext());
        result.setText(text);
        result.setTextSize(size);
        result.setTextColor(color);
        result.setAllCaps(false);
        result.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        result.setLetterSpacing(0);
        result.setMinWidth(0);
        result.setMinimumWidth(0);
        result.setPadding(dp(9), dp(4), dp(9), dp(4));
        result.setBackground(background);
        result.setStateListAnimator(null);
        result.setOnClickListener(view -> clicked.run());
        return result;
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable result = new GradientDrawable();
        result.setColor(fill);
        result.setCornerRadius(dp(radius));
        if (stroke != 0) result.setStroke(dp(1), stroke);
        return result;
    }

    private RippleDrawable surface(int color, int radius, int stroke, int ripple) {
        return new RippleDrawable(ColorStateList.valueOf(ripple), shape(color, radius, stroke),
                shape(Color.WHITE, radius, 0));
    }

    private void set(TextView view, String value) {
        if (!value.contentEquals(view.getText())) view.setText(value);
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
