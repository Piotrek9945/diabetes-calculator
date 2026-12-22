package pl.diabetes.calculator.report.data;

import pl.diabetes.calculator.model.entity.MealBolus;

import pl.diabetes.calculator.injection.InjectionEvents.InjectionEvent;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.entity.WellbeingCheckin;
import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

/**
 * Everything the report reads, loaded once: {@code historyStart} .. {@code end} (90 days by default). The report week
 * is {@code weekStart} .. {@code end}.
 *
 * @param localizatorError null when the localizator answered
 * @param notes            user notes (ProfileNote and Nightscout {@code Note}), oldest first
 * @param loopStates       AAPS loop runs (autosens, used ISF, IOB, COB, deviation) and status-only documents of the
 *                         last {@code report.loop-days}, oldest first
 * @param loopError        null when Nightscout devicestatus could be read
 * @param wearable         watch data per day (Health Connect), oldest first
 * @param offeredChecks    catalog codes the lab form offers now (picked by the latest weekly report)
 * @param wellbeing        weekly wellbeing check-ins of the last {@link #WELLBEING_WEEKS} weeks up to {@code end}, newest first
 * @param mealBoluses      the calculator's meal doses ({@code meal_bolus}) from {@code historyStart}, oldest first
 */
public record ReportData(ZoneId zone, Instant historyStart, Instant weekStart, Instant end, GlucoseSeries glucose,
                         List<Treatment> treatments, InsulinDelivery insulin, ProfileTimeline profiles,
                         List<MealEpisode> meals, List<InjectionEvent> injections, String localizatorError,
                         List<UserNote> notes, List<HealthRecord> healthRecords, List<LoopState> loopStates,
                         String loopError, List<WearableDaily> wearable, List<String> offeredChecks,
                         List<WellbeingCheckin> wellbeing, List<MealBolus> mealBoluses) {

    /** Without calculator meal doses. */
    public ReportData(ZoneId zone, Instant historyStart, Instant weekStart, Instant end, GlucoseSeries glucose,
                      List<Treatment> treatments, InsulinDelivery insulin, ProfileTimeline profiles,
                      List<MealEpisode> meals, List<InjectionEvent> injections, String localizatorError,
                      List<UserNote> notes, List<HealthRecord> healthRecords, List<LoopState> loopStates,
                      String loopError, List<WearableDaily> wearable, List<String> offeredChecks,
                      List<WellbeingCheckin> wellbeing) {
        this(zone, historyStart, weekStart, end, glucose, treatments, insulin, profiles, meals, injections,
             localizatorError, notes, healthRecords, loopStates, loopError, wearable, offeredChecks, wellbeing,
             List.of());
    }

    public record UserNote(Instant time, String source, String text) {
    }

    public static final long DAY = 86_400_000L;
    public static final long WEEK = 7 * DAY;
    /** Weeks of wellbeing check-ins loaded (the monthly {@code get_wellbeing} reads up to this many). */
    public static final int WELLBEING_WEEKS = 26;

    public LocalDate localDate(long time) {
        return Instant.ofEpochMilli(time)
                      .atZone(zone)
                      .toLocalDate();
    }

    public long startOfDay(LocalDate date) {
        return date.atStartOfDay(zone)
                   .toInstant()
                   .toEpochMilli();
    }

    /** The same local time a week before {@code end}: 167 or 169 hours across a clock change, so weeks join up. */
    public static Instant weekBefore(Instant end, ZoneId zone) {
        return end.atZone(zone)
                  .minusWeeks(1)
                  .toInstant();
    }

    /**
     * The local {@code hour}:00 of the day. Use it, not {@code startOfDay + hour * HOUR}: the days the clocks change have
     * 23 or 25 hours. A missing hour (02:00 in March) reads as 03:00, a repeated one (02:00 in October) as its first pass.
     */
    public long atHour(LocalDate date, int hour) {
        return atHour(date, hour, zone);
    }

    static long atHour(LocalDate date, int hour, ZoneId zone) {
        return date.atTime(hour, 0)
                   .atZone(zone)
                   .toInstant()
                   .toEpochMilli();
    }

    /** Local time of day in hours (e.g. 21.5 for 21:30). */
    public double hourOfDay(long time) {
        var local = Instant.ofEpochMilli(time)
                           .atZone(zone);
        return local.getHour() + local.getMinute() / 60.0;
    }

    public long weekStartMillis() {
        return weekStart.toEpochMilli();
    }

    public long endMillis() {
        return end.toEpochMilli();
    }

    public long historyStartMillis() {
        return historyStart.toEpochMilli();
    }

    /** Loop runs further than this from a moment are not "at" that moment. */
    public static final long LOOP_TOLERANCE = 10 * 60_000L;

    /**
     * The loop run nearest to {@code time} (at most {@link #LOOP_TOLERANCE} away), preferring the last run not after
     * it; null when the loop did not run then or the time is outside {@code report.loop-days}.
     */
    public LoopState loopAt(long time) {
        int i = firstLoopIndex(time + 1) - 1;
        LoopState before = null;
        for (int k = i; k >= 0 && time - loopStates.get(k)
                                                   .time() <= LOOP_TOLERANCE; k--) {
            if (loopStates.get(k)
                          .isLoopRun()) {
                before = loopStates.get(k);
                break;
            }
        }
        if (before != null) {
            return before;
        }
        for (int k = i + 1; k < loopStates.size() && loopStates.get(k)
                                                               .time() - time <= LOOP_TOLERANCE; k++) {
            if (loopStates.get(k)
                          .isLoopRun()) {
                return loopStates.get(k);
            }
        }
        return null;
    }

    /** Loop states (runs and status-only documents) with {@code from <= time < to}. */
    public List<LoopState> loopBetween(long from, long to) {
        return loopStates.subList(firstLoopIndex(from), firstLoopIndex(to));
    }

    /** Index of the first loop state with time &ge; {@code time}. */
    private int firstLoopIndex(long time) {
        int lo = 0;
        int hi = loopStates.size();
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (loopStates.get(mid)
                          .time() < time) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /** First CGM reading; history before it is empty, not "bad". */
    public long dataStartMillis() {
        return glucose.size() == 0 ? endMillis() : Math.max(historyStartMillis(), glucose.time(0));
    }
}
