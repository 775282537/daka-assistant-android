package local.codex.attendanceschedule;

import android.app.DatePickerDialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.net.Uri;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static local.codex.attendanceschedule.DetailUi.*;

final class PlannerUi {
    private final MainActivity c;
    final Runnable back;
    private final LocalDate today = LocalDate.now(ScheduleController.ZONE);
    private LocalDate selected = today;
    private LocalDate from = today, to = today;
    private int mask = 3;
    private int filter;
    private int visible = 12;
    private Page page;
    private LinearLayout healthBody;
    private String lastHealth = "";
    private static final int ORANGE = DeviceStatus.AMBER;
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ScheduleController.ZONE);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("M月d日");
    private static final DateTimeFormatter MONTH = DateTimeFormatter.ofPattern("yyyy年M月");

    PlannerUi(MainActivity c,Runnable back) {
        this.c = c;
        this.back = back;
    }

    void open(String name) {
        switch (name) {
            case "calendar": calendar(); break;
            case "archive": archive(); break;
            case "skip": skip(); break;
            default: health();
        }
    }

    private void start(String title) {
        page = new Page(c,title,back);
        c.setContentView(page);
    }

    private void tip(String message) { Toast.makeText(c,message,Toast.LENGTH_SHORT).show(); }
    private void hint(String message) { add(page.content,text(c,message,13,MUTED,false),10); }
    private void title(String label) { add(page.content,heading(c,label,17),20); }
    private LinearLayout block(LinearLayout body) {
        LinearLayout panel = card(c);
        add(body,panel,10);
        return panel;
    }

    private TextView chip(String value,boolean selected,Runnable click) {
        TextView t = text(c,value,14,selected ? Color.WHITE : BLUE,true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c,45));
        inset(t,3,6);
        t.setBackground(ripple(c,selected ? BLUE : WASH,12,0));
        t.setOnClickListener(v -> click.run());
        return t;
    }

    private void line(LinearLayout panel, String label, String value, int color, Runnable click) {
        if (panel.getChildCount() > 0) divider(panel);
        LinearLayout item = row(c);
        inset(item,14,13);
        item.setMinimumHeight(dp(c,50));
        equal(item,text(c,label,15,INK,false),0);
        TextView detail = text(c,value + (click == null ? "" : "  ›"),14,color,true);
        detail.setMaxWidth(dp(c,156));
        detail.setGravity(Gravity.END);
        item.addView(detail);
        if (click != null) {
            item.setBackground(ripple(c,Color.TRANSPARENT,12,0));
            item.setOnClickListener(v -> click.run());
        }
        panel.addView(item);
    }

    private void health() {
        start("运行状态");
        healthBody = page.content;
        refresh();
        page.footer(action(c,"重新检查",true,() -> {
            if (ScheduleController.isEnabled(c)) HealthCheck.inspect(c,false);
            lastHealth = "";
            refresh();
            tip("已检查当前状态");
        }));
    }

    void refresh() {
        if (healthBody == null) return;
        DeviceStatus s = new DeviceStatus(c);
        String key = s.label() + s.issues + s.checked + s.layout.display + s.layout.build + s.auto + s.capture;
        if (key.equals(lastHealth)) return;
        lastHealth = key;
        healthBody.removeAllViews();
        TextView banner = heading(c,"●  " + s.label(),20);
        banner.setTextColor(s.color());
        add(healthBody,banner,0);
        hint(s.checked == 0 ? "尚无自动巡检记录" : "最近巡检  " +
                DateTimeFormatter.ofPattern("M月d日 HH:mm:ss").withZone(ScheduleController.ZONE)
                        .format(Instant.ofEpochMilli(s.checked)));
        LinearLayout list = block(healthBody);
        line(list,"后台服务",!s.enabled ? "已暂停" : s.service ? "运行中" : "待恢复",
                !s.enabled ? MUTED : s.service ? GREEN : ORANGE,null);
        line(list,"定时闹钟",!s.enabled ? "已暂停" : s.alarm ? "已登记" : "待恢复",
                !s.enabled ? MUTED : s.alarm ? GREEN : ORANGE,null);
        line(list,"考勤导航",s.navigation ? "已连接" : "去开启",s.navigation ? GREEN : ORANGE,
                s.navigation ? null : c::navigation);
        line(list,"微信截图",!s.auto ? "已关闭" : s.capture ? "已授权" : "去授权",
                !s.auto ? MUTED : s.capture ? GREEN : ORANGE,s.auto && !s.capture ? c::shareAccess : null);
        line(list,"截图读取",s.read ? "已允许" : "去授权",s.read ? GREEN : ORANGE,s.read ? null : c::allowScreenshots);
        line(list,"闹钟通知",s.notifications ? "已开启" : "去设置",s.notifications ? GREEN : ORANGE,c::notifications);
        line(list,"班休日历",s.calendar ? "本年已同步" : "去同步",s.calendar ? GREEN : ORANGE,c::syncCalendar);
        line(list,"网络连接",s.online ? "可用" : "未连接",s.online ? GREEN : ORANGE,
                s.online ? null : () -> c.startActivity(new Intent(Settings.ACTION_WIRELESS_SETTINGS)));
        title("微信兼容性");
        LinearLayout layout = block(healthBody);
        line(layout,"微信版本",s.layout.version.isEmpty() ? "未安装" : s.layout.version,
                s.layout.changed || s.layout.version.isEmpty() ? ORANGE : INK,null);
        line(layout,"显示设置",s.layout.supported ? "符合样本" : "待调整",s.layout.supported ? GREEN : ORANGE,
                () -> c.startActivity(new Intent(Settings.ACTION_DISPLAY_SETTINGS)));
        hint(s.layout.display);
        hint(s.layout.problem().isEmpty() ? "发送前仍会核对微信分身、联系人及本次原图。" :
                s.layout.problem() + (s.layout.supported && s.layout.changed
                ? "。各项画面匹配后才会尝试发送。" : "。请检查微信安装状态，使用竖屏 1080 × 2400、480 dpi、标准字体和浅色模式。"));
    }

    static String slot(int mask) { return mask == 1 ? "上班" : mask == 2 ? "下班" : "全天"; }

    private void skip() {
        start("临时跳过");
        hint("按北京时间跳过尚未启动的任务。到期后自动恢复，原定时设置不变。");
        LinearLayout fast = block(page.content);
        LocalDate tomorrow = today.plusDays(1);
        line(fast,"今天下班",DATE.format(today),BLUE,() -> save(today,today,2,true));
        line(fast,"明天上班",DATE.format(tomorrow),BLUE,() -> save(tomorrow,tomorrow,1,true));
        line(fast,"明天全天",DATE.format(tomorrow),BLUE,() -> save(tomorrow,tomorrow,3,true));
        title("自定义日期");
        LinearLayout dates = block(page.content);
        line(dates,"开始日期",from.toString(),BLUE,() -> pick(true));
        line(dates,"结束日期",to.toString(),BLUE,() -> pick(false));
        LinearLayout options = row(c);
        add(page.content,options,12);
        for (int bit = 1; bit <= 3; bit++) {
            final int value = bit;
            equal(options,chip(slot(bit),mask == bit,() -> { mask = value; skip(); }),bit == 1 ? 0 : 7);
        }
        add(page.content,action(c,"跳过所选时段",true,() -> save(from,to,mask,true)),12);
        title("已安排的跳过");
        Map<String,Integer> entries = ScheduleController.skips(c).tailMap(today.toString());
        if (entries.isEmpty()) { hint("没有待生效的跳过安排。"); return; }
        LinearLayout planned = block(page.content);
        List<String> keys = new ArrayList<>(entries.keySet());
        for (int i = 0; i < keys.size(); i++) {
            LocalDate a = LocalDate.parse(keys.get(i));
            int value = entries.get(keys.get(i));
            while (i+1 < keys.size() && entries.get(keys.get(i+1)) == value &&
                    LocalDate.parse(keys.get(i)).plusDays(1).toString().equals(keys.get(i+1))) i++;
            LocalDate b = LocalDate.parse(keys.get(i));
            line(planned,range(a,b) + "  " + slot(value),"取消",BLUE,() -> save(a,b,value,false));
        }
        add(page.content,chip("取消所选日期和班次的跳过",false,() -> save(from,to,mask,false)),12);
    }

    private void pick(boolean first) {
        LocalDate current = first ? from : to;
        DatePickerDialog dialog = new DatePickerDialog(c,(view,year,month,day) -> {
            LocalDate choice = LocalDate.of(year,month+1,day);
            if (first) {
                from = choice;
                if (to.isBefore(from)) to = from;
            } else to = choice;
            skip();
        },current.getYear(),current.getMonthValue()-1,current.getDayOfMonth());
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        dialog.getDatePicker().setMinDate((first ? today : from).atStartOfDay(zone).toInstant().toEpochMilli());
        dialog.getDatePicker().setMaxDate(today.plusDays(365).atStartOfDay(zone).toInstant().toEpochMilli());
        c.trackSheet(dialog);
        dialog.show();
    }

    private String range(LocalDate a,LocalDate b) {
        return a.equals(b) ? a.toString() : a + " 至 " + b;
    }

    private void save(LocalDate a,LocalDate b,int bits,boolean add) {
        String label = add ? "确认跳过" : "取消跳过";
        confirm(c,label + "？",range(a,b) + "  " + slot(bits) + "。仅影响未开始的正式定时任务。",
                "返回",label,() -> {
                    boolean ok = ScheduleController.skipDates(c,a,b,bits,add);
                    tip(ok ? "计划已更新" : "日期已失效，请重新选择");
                    skip();
                });
    }
    private String state(LocalDate date, boolean morning, List<TaskBook.Entry> tasks, Map<String,Integer> skips) {
        for (TaskBook.Entry item : tasks) {
            if (item.id.charAt(0) == (morning ? 'A' : 'P') && item.day().equals(date)) return item.state();
        }
        return Planner.skip(skips,date,morning) ? "SKIP" : "NONE";
    }

    private int tone(String value) {
        switch (value) {
            case "完成": case "已提交": case "已保存": return GREEN;
            case "失败": return DeviceStatus.RED;
            case "异常": case "待核对": return ORANGE;
            case "部分": case "执行中": case "跳过": return BLUE;
            default: return MUTED;
        }
    }

    private String summary(String state) {
        switch (state) {
            case "DONE": return "已提交";
            case "SAVED": return "已保存";
            case "RUN": return "执行中";
            case "VERIFY": return "待核对";
            case "SKIP": return "跳过";
            case "ERROR": return "失败";
            default: return "无记录";
        }
    }

    private void monthButton(LinearLayout nav, YearMonth month, int step) {
        android.widget.ImageButton button = new android.widget.ImageButton(c);
        button.setContentDescription(step < 0 ? "上个月" : "下个月");
        button.setImageResource(icon(c, "detail_chevron"));
        button.setColorFilter(BLUE);
        button.setRotation(step < 0 ? 180 : 0);
        button.setBackground(ripple(c, WASH, 14, 0));
        button.setOnClickListener(v -> {
            selected = month.plusMonths(step).atDay(1);
            calendar();
        });
        nav.addView(button, new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
    }

    private void dayLabel(LinearLayout cell, String value, int size, int color, boolean number) {
        TextView label = text(c, value, size, color, number);
        label.setGravity(Gravity.CENTER);
        label.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        label.setMaxLines(1);
        if (number) label.setFontFeatureSettings("tnum");
        // Center the actual measured glyph run, including single-digit dates and short status labels.
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.gravity = Gravity.CENTER_HORIZONTAL;
        if (!number) params.topMargin = dp(c, 2);
        cell.addView(label, params);
    }

    private void calendar() {
        start("任务日历");
        YearMonth month = YearMonth.from(selected);
        List<TaskBook.Entry> tasks = TaskBook.list(c);
        Map<String,Integer> skips = ScheduleController.skips(c);
        WorkdayCalendar dates = WorkdayCalendar.load(c);
        LinearLayout calendar = card(c);
        inset(calendar,6,9);
        page.content.addView(calendar);
        LinearLayout nav = row(c);
        calendar.addView(nav);
        monthButton(nav, month, -1);
        TextView heading = heading(c,MONTH.format(selected),18);
        heading.setGravity(Gravity.CENTER);
        heading.setOnClickListener(v -> {selected = today; calendar();});
        equal(nav,heading,0);
        monthButton(nav, month, 1);
        LinearLayout week = row(c);
        add(calendar,week,12);
        for (String name : new String[]{"一","二","三","四","五","六","日"}) {
            TextView t = text(c,name,12,MUTED,true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, 0, 0, dp(c, 8));
            equal(week,t,0);
        }
        divider(calendar);
        int offset = month.atDay(1).getDayOfWeek().getValue()-1;
        int count = (month.lengthOfMonth()+offset+6)/7*7;
        for (int i=0;i<count;i++) {
            if (i%7 == 0) { week = row(c); add(calendar,week,3); }
            int number = i-offset+1;
            if (number < 1 || number > month.lengthOfMonth()) {
                week.addView(new View(c), new LinearLayout.LayoutParams(0, 0, 1));
                continue;
            }
            LocalDate date = month.atDay(number);
            String am = state(date,true,tasks,skips), pm = state(date,false,tasks,skips);
            String label = Planner.day(am,pm);
            if (label.equals("无记录")) {
                if (!dates.hasYear(date.getYear())) label = "待同步";
                else if (!dates.isWorkday(date)) label = "休";
                else if (date.isAfter(today)) label = "班";
                else label = "—";
            }
            boolean active = selected.equals(date);
            LinearLayout cell = column(c);
            cell.setGravity(Gravity.CENTER);
            cell.setMinimumHeight(dp(c,49));
            cell.setBackground(ripple(c,active ? BLUE : date.equals(today) ? WASH : Color.TRANSPARENT,11,0));
            dayLabel(cell, Integer.toString(number), 16, active ? Color.WHITE : INK, true);
            dayLabel(cell, label, 11, active ? Color.WHITE : tone(label), false);
            cell.setContentDescription(date + " " + label);
            cell.setOnClickListener(v -> { selected = date; calendar(); });
            equal(week,cell,0);
        }
        hint("仅显示小助手的任务结果。实际考勤以钉钉为准。");
        title(DATE.format(selected) + (selected.equals(today) ? "  ·  今天" : ""));
        LinearLayout list = block(page.content);
        for (String prefix : new String[]{"A","P","T"}) {
            boolean found = false;
            for (TaskBook.Entry item : tasks) {
                if (!item.id.startsWith(prefix) || !item.day().equals(selected)) continue;
                record(list,item,false);
                found = true;
            }
            if (!found && !prefix.equals("T")) {
                boolean morning = prefix.equals("A");
                String label = Planner.skip(skips,selected,morning) ? "已跳过"
                        : !dates.hasYear(selected.getYear()) ? "待同步"
                        : !dates.isWorkday(selected) ? "休息日" : selected.isAfter(today) ? "工作日" : "无记录";
                long next = ScheduleController.nextScheduled(c);
                if (next > 0 && selected.equals(ScheduleTimes.day(next,ScheduleController.ZONE))
                        && morning != ScheduleController.isEveningSlot(c,next))
                    label = "计划 " + time(next).substring(0,5);
                line(list,morning ? "上班" : "下班",label,MUTED,null);
            }
        }
        java.io.File log = RunLog.days(c).get(selected);
        if (log != null) add(page.content,chip("查看当天运行日志",false,() ->
                sheet(c,DATE.format(selected) + " · 运行日志",text(c,RunLog.read(log),14,INK,false),null,"完成",() -> {})),12);
        if (!selected.equals(today)) add(page.content,chip("回到今天",false,() -> {selected = today; calendar();}),10);
    }

    private String time(long value) { return CLOCK.format(Instant.ofEpochMilli(value)); }

    private void record(LinearLayout group,TaskBook.Entry entry,boolean withDate) {
        String state = summary(entry.state());
        String name = (withDate ? entry.day().toString() + "  " : "") + entry.period() + "  " + time(entry.due).substring(0,5);
        line(group,name,state,tone(state),() -> detail(entry));
    }

    void showTask(String id) {
        TaskBook.Entry entry = TaskBook.find(c,id);
        if (entry != null) selected = entry.day();
        calendar();
        if (entry != null) detail(entry);
    }

    private void detail(TaskBook.Entry entry) {
        LinearLayout content = column(c);
        String state = summary(entry.state());
        content.addView(text(c,state + "   ·   " + time(entry.started) + " 至 " + time(entry.updated),15,tone(state),true));
        add(content,text(c,entry.detail,15,INK,false),12);
        add(content,text(c,"任务编号  " + entry.id,12,MUTED,false),8);
        if (!entry.image.isEmpty() && TaskBook.file(c,entry.id).isFile()) {
            ImageView image = new ImageView(c);
            image.setAdjustViewBounds(true);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setMaxHeight(dp(c,390));
            image.setContentDescription("本次截图，点按放大");
            image.setOnClickListener(v -> {
                image.setMaxHeight(image.getMaxHeight() == dp(c,390) ? Integer.MAX_VALUE : dp(c,390));
                image.requestLayout();
            });
            add(content,image,14);
            TextView note = text(c,"正在核验图片…",13,MUTED,false);
            add(content,note,9);
            View manual = action(c,"手动分享到微信",false,() -> manual(entry));
            manual.setVisibility(View.GONE);
            add(content,manual,12);
            TaskBook.IO.execute(() -> {
                Bitmap bitmap = TaskBook.verified(c,entry)
                        ? BitmapFactory.decodeFile(TaskBook.file(c,entry.id).getAbsolutePath()) : null;
                c.runOnUiThread(() -> {
                    if (!c.active(this) || !image.isAttachedToWindow()) return;
                    if (bitmap == null) { note.setText("无法核验这张图片，已停止分享。"); return; }
                    image.setImageBitmap(bitmap);
                    note.setText("点按图片放大。手动分享前请核对日期和联系人。");
                    manual.setVisibility(View.VISIBLE);
                });
            });
        } else add(content,text(c,entry.image.isEmpty() ? "本次没有已归档的截图。" : "归档副本不可用，请检查系统相册。",14,MUTED,false),12);
        sheet(c,entry.day() + "  " + entry.period(),content,null,"完成",() -> {});
    }

    private void manual(TaskBook.Entry entry) {
        confirm(c,"分享历史截图？",entry.day() + " " + entry.period() + " " + time(entry.due)
                + "。请手动选择微信 2 和收件人，核对后发送。不会修改定时记录。","取消","打开微信",() -> {
            if (WeChatImageSender.isBusy() || AttendanceEvidence.isBusy() || ShareCheckpoint.load(c) != null) {
                tip("自动任务尚未结束，请稍后再试"); return;
            }
            Uri uri = ArchiveProvider.uri(entry.id);
            Intent send = new Intent(Intent.ACTION_SEND).setPackage("com.tencent.mm")
                    .setType("image/jpeg").putExtra(Intent.EXTRA_STREAM,uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri("历史截图",uri));
            try { c.startActivity(send); }
            catch (RuntimeException error) { tip("系统无法打开微信分享"); }
        });
    }

    private void archive() {
        start("截图管理");
        int days = TaskBook.retention(c);
        LinearLayout policy = card(c);
        page.content.addView(policy);
        line(policy,"归档保留时间",days == 0 ? "永久保留" : days + " 天",BLUE,this::retention);
        hint("仅清理小助手的归档副本，系统相册原图不受影响。归档从本版开始。");
        LinearLayout filterRow = row(c);
        add(page.content,filterRow,16);
        String[] tags = {"全部","正式","测试"};
        for (int i=0;i<tags.length;i++) {
            int next = i;
            equal(filterRow,chip(tags[i],filter == i,() -> {filter=next;visible=12;archive();}),i==0 ? 0 : 6);
        }
        LinearLayout list = block(page.content);
        int count = 0;
        for (TaskBook.Entry entry : TaskBook.list(c)) {
            if (entry.image.isEmpty() || !TaskBook.file(c,entry.id).isFile()) continue;
            if (filter == 1 && entry.id.startsWith("T") || filter == 2 && !entry.id.startsWith("T")) continue;
            if (++count <= visible) record(list,entry,true);
        }
        if (count == 0) {
            TextView empty = text(c,"暂无归档截图\n任务取得有效截图后会显示在这里。",14,MUTED,false);
            inset(empty,15,26);
            empty.setGravity(Gravity.CENTER);
            add(list,empty,0);
        }
        if (count > visible) add(page.content,chip("显示更多",false,() -> {visible += 12; archive();}),12);
    }

    private void retention() {
        LinearLayout options = column(c);
        for (int days : new int[]{0,7,30,90}) {
            String option = days == 0 ? "永久保留" : "保留 " + days + " 天";
            add(options,chip(option,days == TaskBook.retention(c),() -> {
                confirm(c,option + "？",days == 0 ? "停止自动清理归档副本。" :
                        "确认后立即清理超过保留期限的归档副本，之后自动清理。系统相册原图仍会保留。",
                        "取消","确定",() -> {
                            TaskBook.retention(c,days);
                            TaskBook.IO.execute(() -> c.runOnUiThread(() -> { if (c.active(this)) archive(); }));
                        });
            }),8);
        }
        sheet(c,"归档保留时间",options,null,"返回",() -> {});
    }
}
