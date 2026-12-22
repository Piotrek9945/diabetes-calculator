package pl.diabetes.calculator.injection;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;

public class TimeUtil {

    public final static ZoneId zoneId = ZoneId.systemDefault();

    public static LocalDateTime fromEpoch(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zoneId);
    }

    /** Epoch seconds of a local date-time, with the UTC offset valid at that date (not today's). */
    public static long toEpoch(LocalDateTime dateTime) {
        return dateTime.atZone(zoneId)
                       .toEpochSecond();
    }

    public static boolean isAfterDelay(LocalDateTime dateTime, int delayInHours) {
        return dateTime.plusHours(delayInHours)
                       .isBefore(LocalDateTime.now());
    }

    public static boolean isBeforeDelay(LocalDateTime dateTime, int delayInHours) {
        return !isAfterDelay(dateTime, delayInHours);
    }
}
