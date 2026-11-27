package local.codex.attendanceschedule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

final class ScheduleTimes {
    private static final int LOOK_AHEAD_DAYS = 370;

    private ScheduleTimes() {
    }

    static long next(long nowMillis, ToIntFunction<LocalDate> minutes, Predicate<LocalDate> isWorkday,
                     ZoneId zone, long lastLaunch) {
        LocalDate today = day(nowMillis, zone);
        LocalDate lastDate = lastLaunch > 0 ? day(lastLaunch, zone) : null;
        for (int offset = 0; offset < LOOK_AHEAD_DAYS; offset++) {
            LocalDate date = today.plusDays(offset);
            if ((lastDate != null && !date.isAfter(lastDate)) || !isWorkday.test(date)) {
                continue;
            }

            long scheduledMillis = at(date, minutes.applyAsInt(date), zone);
            if (scheduledMillis > nowMillis) {
                return scheduledMillis;
            }
        }
        return 0;
    }

    static long at(LocalDate date, int minuteOfDay, ZoneId zone) {
        LocalTime time = LocalTime.ofSecondOfDay(minuteOfDay * 60L);
        // A gap shifts the time forward. An overlap uses its first occurrence.
        ZonedDateTime scheduled = date.atTime(time).atZone(zone);
        return scheduled.toLocalDate().equals(date) ? scheduled.toInstant().toEpochMilli() : 0;
    }

    static LocalDate day(long millis, ZoneId zone) {
        return Instant.ofEpochMilli(millis).atZone(zone).toLocalDate();
    }
}
