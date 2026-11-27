package local.codex.attendanceschedule;

import android.content.Context;
import android.graphics.Color;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.NumberPicker;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.TextView;

import java.util.Locale;

final class ScheduleEditor {
    final DetailUi.Page page;
    private final Context context;
    private final Period morning;
    private final Period evening;
    private final TextView error;

    ScheduleEditor(Context context, Runnable back, int[] draft) {
        this.context = context;
        page = new DetailUi.Page(context, "打卡时间设置", back);
        page.content.addView(DetailUi.text(context, "法定工作日 · 北京时间", 14, DetailUi.MUTED, false));
        morning = new Period("上班", ScheduleController.window(context, true), draft, 0);
        evening = new Period("下班", ScheduleController.window(context, false), draft, 3);
        error = DetailUi.text(context, "", 14, 0xffad2532, true);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        DetailUi.add(page.content, error, 16);
        page.footer(DetailUi.action(context, "保存时间", true, () -> {
            if (save()) back.run();
        }));
    }

    int[] draft() {
        return new int[]{morning.start, morning.end, morning.isRandom() ? 1 : 0,
                evening.start, evening.end, evening.isRandom() ? 1 : 0};
    }

    private boolean save() {
        if (!morning.isValid() || !evening.isValid()) {
            return invalid("随机时间段的结束时间须晚于开始时间。");
        }
        ScheduleWindow first = morning.value();
        ScheduleWindow second = evening.value();
        if (!first.precedes(second)) return invalid("上班时段须在下班时段之前，两个时段不能重叠。");
        return ScheduleController.saveTimes(context, first, second) || invalid("无法保存打卡时间，请重试。");
    }

    private boolean invalid(String message) {
        DetailUi.update(error, message);
        error.setVisibility(View.VISIBLE);
        return false;
    }

    private final class Period {
        final String title;
        final RadioGroup modes;
        final RadioButton fixed;
        final RadioButton random;
        final TimeField startField;
        final TimeField endField;
        int start;
        int end;

        Period(String title, ScheduleWindow initial, int[] draft, int offset) {
            this.title = title;
            start = initial.start;
            end = initial.start == initial.end ? Math.min(start + 20, 1439) : initial.end;
            boolean ranged = initial.start != initial.end;
            if (draft != null && draft.length == 6) {
                start = draft[offset];
                end = draft[offset + 1];
                ranged = draft[offset + 2] == 1;
            }
            LinearLayout card = DetailUi.card(context);
            DetailUi.inset(card, 15, 16);
            DetailUi.add(page.content, card, 16);
            card.addView(DetailUi.heading(context, title, 20));

            modes = new RadioGroup(context);
            modes.setOrientation(LinearLayout.HORIZONTAL);
            DetailUi.inset(modes, 3, 3);
            modes.setBackground(DetailUi.shape(context, ScheduleHome.BACKGROUND, 12, DetailUi.LINE));
            DetailUi.add(card, modes, 13);
            fixed = option("固定时间");
            random = option("随机时间段");

            LinearLayout times = DetailUi.row(context);
            DetailUi.add(card, times, 13);
            startField = new TimeField(() -> pick(true));
            endField = new TimeField(() -> pick(false));
            DetailUi.equal(times, startField.view, 0);
            DetailUi.equal(times, endField.view, 9);

            modes.check(ranged ? random.getId() : fixed.getId());
            modes.setOnCheckedChangeListener((group, selected) -> update());
            update();
        }

        private RadioButton option(String title) {
            RadioButton choice = new RadioButton(context);
            choice.setId(View.generateViewId());
            choice.setText(title);
            choice.setTextSize(14);
            choice.setButtonDrawable((android.graphics.drawable.Drawable) null);
            choice.setGravity(Gravity.CENTER);
            choice.setPadding(0, 0, 0, 0);
            choice.setMinimumHeight(DetailUi.dp(context, 44));
            modes.addView(choice, new RadioGroup.LayoutParams(0, -2, 1));
            return choice;
        }

        private boolean isRandom() {
            return modes.getCheckedRadioButtonId() == random.getId();
        }

        boolean isValid() {
            return !isRandom() || start < end;
        }

        ScheduleWindow value() {
            return new ScheduleWindow(start, isRandom() ? end : start);
        }

        private void showSelected(RadioButton choice) {
            boolean selected = choice.isChecked();
            choice.setTextColor(selected ? Color.WHITE : DetailUi.MUTED);
            choice.setBackground(DetailUi.ripple(context, selected ? DetailUi.BLUE : Color.TRANSPARENT, 10, 0));
        }

        private void update() {
            showSelected(fixed);
            showSelected(random);
            boolean range = isRandom();
            startField.render(range ? "开始时间" : "打开时间", start);
            endField.render("结束时间", end);
            endField.view.setVisibility(range ? View.VISIBLE : View.GONE);
            if (error != null) error.setVisibility(View.GONE);
        }

        private void pick(boolean first) {
            int minute = first ? start : end;
            LinearLayout selectors = DetailUi.row(context);
            selectors.setBackground(DetailUi.shape(context, ScheduleHome.BACKGROUND, 15, DetailUi.LINE));
            DetailUi.inset(selectors, 15, 8);
            NumberPicker hours = picker(23, minute / 60);
            NumberPicker minutes = picker(59, minute % 60);
            DetailUi.equal(selectors, pickerColumn("小时", hours), 0);
            TextView colon = DetailUi.text(context, "：", 22, DetailUi.BLUE, true);
            selectors.addView(colon, new LinearLayout.LayoutParams(-2, -2));
            DetailUi.equal(selectors, pickerColumn("分钟", minutes), 0);
            String heading = title + (isRandom() ? (first ? "开始时间" : "结束时间") : "打开时间");
            DetailUi.sheet(context, heading, selectors, "取消", "确定", () -> {
                hours.clearFocus();
                minutes.clearFocus();
                int selected = hours.getValue() * 60 + minutes.getValue();
                if (first) start = selected;
                else end = selected;
                update();
            });
        }

        private NumberPicker picker(int maximum, int selected) {
            NumberPicker picker = new NumberPicker(context);
            picker.setMinValue(0);
            picker.setMaxValue(maximum);
            picker.setFormatter(value -> String.format(Locale.ROOT, "%02d", value));
            picker.setValue(selected);
            picker.setWrapSelectorWheel(true);
            picker.setTextColor(DetailUi.INK);
            picker.setTextSize(26 * context.getResources().getDisplayMetrics().scaledDensity);
            picker.setSelectionDividerHeight(DetailUi.dp(context, 1));
            return picker;
        }

        private LinearLayout pickerColumn(String label, NumberPicker picker) {
            LinearLayout column = DetailUi.column(context);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            column.addView(picker, new LinearLayout.LayoutParams(-1, DetailUi.dp(context, 132)));
            TextView title = DetailUi.text(context, label, 14, DetailUi.MUTED, false);
            title.setGravity(Gravity.CENTER);
            DetailUi.add(column, title, 3);
            return column;
        }
    }

    private final class TimeField {
        final LinearLayout view;
        final TextView label;
        final TextView value;

        TimeField(Runnable tap) {
            view = DetailUi.row(context);
            DetailUi.inset(view, 12, 11);
            view.setBackground(DetailUi.ripple(context, DetailUi.WASH, 12, 0));
            view.setOnClickListener(v -> tap.run());
            view.setFocusable(true);
            LinearLayout text = DetailUi.column(context);
            DetailUi.equal(view, text, 0);
            label = DetailUi.text(context, "", 13, DetailUi.MUTED, false);
            text.addView(label);
            value = DetailUi.text(context, "", 26, DetailUi.INK, true);
            value.setFontFeatureSettings("tnum");
            DetailUi.add(text, value, 6);
            ImageView chevron = new ImageView(context);
            chevron.setImageResource(DetailUi.icon(context, "detail_chevron"));
            view.addView(chevron, new LinearLayout.LayoutParams(DetailUi.dp(context, 15), DetailUi.dp(context, 15)));
        }

        void render(String title, int minute) {
            DetailUi.update(label, title);
            DetailUi.update(value, ScheduleWindow.format(minute));
        }
    }
}
