package local.codex.attendanceschedule;

import java.time.LocalDate;
import java.util.Map;

final class Planner {
    private Planner() {}

    static boolean skip(Map<String,?> entries, LocalDate day, boolean morning) {
        Object bits = entries.get(day.toString());
        return bits instanceof Integer && (((Integer) bits) & (morning ? 1 : 2)) != 0;
    }

    static void mark(Map<String,Integer> entries, LocalDate from, LocalDate to, int mask, boolean add) {
        if (from.isAfter(to) || to.toEpochDay() - from.toEpochDay() > 365 || mask < 1 || mask > 3)
            throw new IllegalArgumentException("Invalid skip range");
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            String key = day.toString();
            int old = entries.getOrDefault(key, 0);
            int next = add ? old | mask : old & ~mask;
            if (next == 0) entries.remove(key);
            else entries.put(key, next);
        }
    }

    static boolean expired(int days, long today, long created) {
        return (days == 7 || days == 30 || days == 90) && today - created >= days;
    }

    static boolean validId(String id) { return id != null && id.matches("[APT][0-9]{13}"); }

    static boolean bound(String id, String current, boolean formal, String hash, String saved) {
        return validId(id) && id.equals(current) && formal != id.startsWith("T")
                && hash != null && !hash.isEmpty() && hash.equals(saved);
    }

    static String day(String am, String pm) {
        if ("VERIFY".equals(am) || "VERIFY".equals(pm)) return "待核对";
        if ("ERROR".equals(am) && "ERROR".equals(pm)) return "失败";
        if ("ERROR".equals(am) || "ERROR".equals(pm)) return "异常";
        if ("RUN".equals(am) || "RUN".equals(pm)) return "执行中";
        if ("SKIP".equals(am) && "SKIP".equals(pm)) return "跳过";
        if ("NONE".equals(am) && "NONE".equals(pm)) return "无记录";
        if ("NONE".equals(am) || "NONE".equals(pm)) return "部分";
        if ("SKIP".equals(am) || "SKIP".equals(pm)) return "部分";
        return "完成";
    }

    static boolean layout(int width, int height, int density, float font, boolean dark) {
        return width == 1080 && height == 2400 && density == 480 && Math.abs(font - 1f) < 0.01f && !dark;
    }
}
