package local.codex.attendanceschedule;

import java.time.LocalDate;
import java.util.Locale;
import java.util.Random;

final class ScheduleWindow {
    final int start;
    final int end;

    ScheduleWindow(int start, int end) {
        if (start < 0 || end < start || end >= 24 * 60) {
            throw new IllegalArgumentException("Invalid time window");
        }
        this.start = start;
        this.end = end;
    }

    int minute(LocalDate date, long seed) {
        if (start == end) return start;
        // A persisted seed gives the same per-day choice after a restart or reschedule.
        long dailySeed = seed ^ (date.toEpochDay() * 0x9E3779B97F4A7C15L);
        return start + new Random(dailySeed).nextInt(end - start + 1);
    }

    boolean precedes(ScheduleWindow other) {
        return end < other.start;
    }

    boolean sameAs(ScheduleWindow other) {
        return start == other.start && end == other.end;
    }

    String description() {
        return start == end ? format(start) + "（固定）" : format(start) + "–" + format(end) + "（随机）";
    }

    static String format(int minute) {
        return String.format(Locale.ROOT, "%02d:%02d", minute / 60, minute % 60);
    }
}
