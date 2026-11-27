package local.codex.attendanceschedule;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

public final class WorkdayCalendarTest {
    @Test
    public void parsesHolidayNoticesAndRejectsInvalidData() throws Exception {
        main(new String[]{fixture("2026"), fixture("2027")});
    }

    private String fixture(String year) throws Exception {
        return Paths.get(getClass().getResource("/holiday/" + year + ".json").toURI()).toString();
    }

    public static void main(String[] args) throws Exception {
        String data2026 = new String(Files.readAllBytes(Paths.get(args[0])), StandardCharsets.UTF_8);
        String data2027 = new String(Files.readAllBytes(Paths.get(args[1])), StandardCharsets.UTF_8);
        Map<String, String> cache = new HashMap<>();
        cache.put("year.2026", data2026);
        cache.put("year.2027", data2027);
        WorkdayCalendar calendar = WorkdayCalendar.fromCache(cache, 2026);
        check(calendar.hasYear(2026), "2026 notice accepted");
        check(calendar.hasYear(2027), "2027 notice accepted");
        check(!calendar.hasYear(2028), "unknown year");
        check(!calendar.isWorkday(LocalDate.of(2028, 1, 4)), "unknown Tuesday is not scheduled");
        check(!calendar.isWorkday(LocalDate.of(2026, 10, 5)), "2026 Monday holiday");
        check(calendar.isWorkday(LocalDate.of(2026, 10, 10)), "2026 Saturday makeup");
        check(!calendar.isWorkday(LocalDate.of(2027, 10, 4)), "2027 Monday holiday");
        check(calendar.isWorkday(LocalDate.of(2027, 9, 26)), "2027 Sunday makeup");
        check(calendar.isWorkday(LocalDate.of(2027, 10, 9)), "2027 Saturday makeup");
        check(calendar.isWorkday(LocalDate.of(2027, 10, 11)), "ordinary Monday");
        check(!calendar.isWorkday(LocalDate.of(2027, 10, 10)), "ordinary Sunday");

        String crossYear = data2027.replaceFirst("\\[\\s*\\{\\s*\"name\"",
                "[{\"name\":\"元旦\",\"date\":\"2026-12-31\",\"isOffDay\":true},{\"name\"");
        cache.put("year.2027", crossYear);
        check(!crossYear.equals(data2027), "cross-year case inserted");
        check(!WorkdayCalendar.fromCache(cache, 2026).isWorkday(LocalDate.of(2026, 12, 31)),
                "next-year notice covers previous December");

        rejects(cache, data2027.replace("gov.cn", "gov.cn.example.com"), "spoofed government host");
        rejects(cache, data2027.replaceAll("\"isOffDay\"\\s*:\\s*false",
                "\"isOffDay\":\"false\""), "non-Boolean flag");
        rejects(cache, data2027.replace("清明", "未知"), "partial annual schedule");
        rejects(cache, crossYear.replace("2026-12-31", "2026-10-02"), "invalid cross-year date");
        rejects(cache, data2027 + "trailing payload", "trailing JSON payload");
        System.out.println("WorkdayCalendar assertions passed");
    }

    private static void rejects(Map<String, String> cache, String source, String reason) {
        cache.put("year.2027", source);
        WorkdayCalendar calendar = WorkdayCalendar.fromCache(cache, 2026);
        check(!calendar.hasYear(2027), reason + " rejected");
        check(calendar.hasYear(2026), "invalid neighbor does not invalidate other year");
    }

    private static void check(boolean expected, String desc) {
        if (!expected) throw new AssertionError(desc);
    }
}
