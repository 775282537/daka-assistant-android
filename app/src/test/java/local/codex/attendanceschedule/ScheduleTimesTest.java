package local.codex.attendanceschedule;

import org.junit.Test;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.function.Predicate;

public final class ScheduleTimesTest {
    @Test
    public void fixedAndRandomSchedulesRespectWorkdaysAndPreviousRuns() {
        main(new String[0]);
    }

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final int MORNING = 8 * 60 + 20;
    private static final int EVENING = 17 * 60 + 40;
    private static final Predicate<LocalDate> WEEKDAYS = date -> date.getDayOfWeek().getValue() <= 5;
    private static final Predicate<LocalDate> SUNDAYS = date -> date.getDayOfWeek() == DayOfWeek.SUNDAY;

    public static void main(String[] args) {
        LocalDate holiday = LocalDate.of(2026, 11, 19);
        expectTime("A weekday marked as a holiday is skipped",
                "2026-11-20T00:20:00Z", "2026-11-19T00:00:00Z",
                MORNING, date -> WEEKDAYS.test(date) && !date.equals(holiday), SHANGHAI);
        LocalDate makeupSunday = LocalDate.of(2026, 11, 22);
        expectTime("A Sunday marked as a makeup workday is eligible",
                "2026-11-22T00:20:00Z", "2026-11-20T09:40:00Z",
                MORNING, date -> WEEKDAYS.test(date) || date.equals(makeupSunday), SHANGHAI);
        expectTime("One millisecond before the alarm is still eligible",
                "2026-11-19T00:20:00Z", "2026-11-19T00:19:59.999Z",
                MORNING, WEEKDAYS, SHANGHAI);
        expectTime("The exact alarm time advances to the next selected day",
                "2026-11-20T00:20:00Z", "2026-11-19T00:20:00Z",
                MORNING, WEEKDAYS, SHANGHAI);
        expectTime("Friday evening advances past the weekend",
                "2026-11-23T09:40:00Z", "2026-11-20T09:40:00.001Z",
                EVENING, WEEKDAYS, SHANGHAI);
        expectTime("A selected Saturday is eligible",
                "2026-11-21T00:20:00Z", "2026-11-20T09:40:00Z",
                MORNING, date -> date.getDayOfWeek() == DayOfWeek.SATURDAY, SHANGHAI);
        expectTime("The spring daylight saving gap shifts the scheduled time forward",
                "2026-03-08T07:30:00Z", "2026-03-08T06:00:00Z",
                2 * 60 + 30, SUNDAYS, NEW_YORK);
        expectTime("The fall daylight saving overlap uses the first occurrence",
                "2026-11-01T05:30:00Z", "2026-11-01T05:00:00Z",
                90, SUNDAYS, NEW_YORK);
        expectTime("The second occurrence does not repeat the alarm",
                "2026-11-08T06:30:00Z", "2026-11-01T05:45:00Z",
                90, SUNDAYS, NEW_YORK);
        expectTime("The final date within the search window is eligible",
                "2027-11-23T00:20:00Z", "2026-11-19T00:00:00Z",
                MORNING, LocalDate.of(2027, 11, 23)::equals, SHANGHAI);
        expectNoTime("No workdays must produce no alarm", date -> false);
        expectNoTime("Dates at offset 370 are outside the search window",
                LocalDate.of(2027, 11, 24)::equals);

        verifyWindows();
        System.out.println("Fixed and random scheduler checks passed.");
    }

    private static void verifyWindows() {
        ScheduleWindow window = new ScheduleWindow(8 * 60 + 30, 8 * 60 + 50);
        ScheduleWindow fixed = new ScheduleWindow(17 * 60 + 40, 17 * 60 + 40);
        LocalDate friday = LocalDate.of(2026, 11, 20);
        long seed = 1234567L;
        int first = window.minute(friday, seed);
        boolean varied = false;
        for (int offset = 0; offset < 90; offset++) {
            LocalDate date = friday.plusDays(offset);
            int selected = window.minute(date, seed);
            check(selected >= 510 && selected <= 530, "Random minute stays within the configured window");
            check(new ScheduleWindow(510, 530).minute(date, seed) == selected,
                    "Restarting with the same saved settings keeps the chosen minute");
            check(fixed.minute(date, seed) == 1060, "Fixed mode ignores the seed");
            varied |= selected != first;
        }
        check(varied, "Selections vary between days");
        long planned = ScheduleTimes.at(friday, first, SHANGHAI);
        check(ScheduleTimes.next(planned - 1, date -> window.minute(date, seed),
                WEEKDAYS, SHANGHAI, 0) == planned, "The chosen minute can be armed");
        long monday = ScheduleTimes.at(friday.plusDays(3),
                window.minute(friday.plusDays(3), seed), SHANGHAI);
        check(ScheduleTimes.next(planned, date -> window.minute(date, seed),
                WEEKDAYS, SHANGHAI, 0) == monday, "A passed random time advances to the next workday");
        check(ScheduleTimes.next(planned - 1, date -> window.minute(date, seed),
                WEEKDAYS, SHANGHAI, planned - 1000) == monday,
                "Editing already launched slot must skip that date");
        check(window.precedes(fixed) && !window.precedes(new ScheduleWindow(530, 550)),
                "The two periods must be in order and cannot overlap");
        try {
            new ScheduleWindow(1430, 10);
            throw new AssertionError("Reversed window accepted");
        } catch (IllegalArgumentException expected) {
            // The schedule allows only a single calendar day per window.
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }

    private static void expectTime(String description, String expected, String now,
                                   int minuteOfDay, Predicate<LocalDate> isWorkday, ZoneId zone) {
        long actual = ScheduleTimes.next(Instant.parse(now).toEpochMilli(),
                date -> minuteOfDay, isWorkday, zone, 0);
        if (!Instant.parse(expected).equals(Instant.ofEpochMilli(actual))) {
            throw new AssertionError(description + ". Expected " + expected
                    + ", got " + Instant.ofEpochMilli(actual));
        }
    }

    private static void expectNoTime(String description, Predicate<LocalDate> isWorkday) {
        long now = Instant.parse("2026-11-19T00:00:00Z").toEpochMilli();
        long actual = ScheduleTimes.next(now, date -> MORNING, isWorkday, SHANGHAI, 0);
        if (actual != 0) {
            throw new AssertionError(description + ". Got " + Instant.ofEpochMilli(actual));
        }
    }
}
