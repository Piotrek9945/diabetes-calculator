package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;

import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/** The blood pressure readings of the lab form with their part of the day. */
public final class BloodPressureReadings {

    /** Parts of the day in the order they are listed. */
    private static final List<String> PARTS = List.of("rano", "dzień", "wieczór", "noc");

    /** {@code partOfDay} is null for readings saved without it. */
    public record Reading(String date, String partOfDay, int systolic, Integer diastolic) {
    }

    /** Mean of the {@code readings} taken in one part of the day. */
    public record PartMean(String partOfDay, int readings, int systolic, Integer diastolic) {
    }

    private BloodPressureReadings() {
    }

    /** rano 05:00-10:59, dzień 11:00-16:59, wieczór 17:00-21:59, noc 22:00-04:59. */
    public static String partOfDay(LocalTime time) {
        int hour = time.getHour();
        if (hour < 5 || hour >= 22) {
            return "noc";
        }
        return hour < 11 ? "rano" : hour < 17 ? "dzień" : "wieczór";
    }

    /**
     * One reading per systolic record, by date and then entry order. Its diastolic is the unused one of the same date entered closest
     * to it (the form saves the two one after the other).
     */
    public static List<Reading> of(List<HealthRecord> records) {
        List<HealthRecord> diastolic = new ArrayList<>(ofType(records, HealthRecordType.BP_DIA));
        List<Reading> result = new ArrayList<>();
        for (HealthRecord sys : ofType(records, HealthRecordType.BP_SYS)) {
            HealthRecord dia = diastolic.stream()
                                        .filter(d -> d.getDate()
                                                      .equals(sys.getDate()))
                                        .min(Comparator.comparingLong(d -> distance(sys, d)))
                                        .orElse(null);
            diastolic.remove(dia);
            result.add(new Reading(sys.getDate()
                                      .toString(), sys.getPartOfDay(),
                                   (int) Math.round(sys.getValue()),
                                   dia == null ? null : (int) Math.round(dia.getValue())));
        }
        return result;
    }

    /** Means per part of the day; readings without one are left out. */
    public static List<PartMean> byPartOfDay(List<Reading> readings) {
        List<PartMean> result = new ArrayList<>();
        for (String part : PARTS) {
            List<Reading> mine = readings.stream()
                                         .filter(r -> part.equals(r.partOfDay()))
                                         .toList();
            if (!mine.isEmpty()) {
                result.add(new PartMean(part, mine.size(), mean(mine.stream()
                                                                    .map(Reading::systolic)
                                                                    .toList()),
                                        mean(mine.stream()
                                                 .map(Reading::diastolic)
                                                 .filter(Objects::nonNull)
                                                 .toList())));
            }
        }
        return result;
    }

    /** Rounded mean, null without values. */
    public static Integer mean(List<Integer> values) {
        return values.isEmpty() ? null : (int) Math.round(values.stream()
                                                                .mapToInt(Integer::intValue)
                                                                .average()
                                                                .orElseThrow());
    }

    private static List<HealthRecord> ofType(List<HealthRecord> records, HealthRecordType type) {
        return records.stream()
                      .filter(r -> r.getType() == type && r.getValue() != null && r.getDate() != null)
                      .sorted(Comparator.comparing(HealthRecord::getDate)
                                        .thenComparing(HealthRecord::getCreatedAt,
                                                       Comparator.nullsFirst(Comparator.naturalOrder())))
                      .toList();
    }

    private static long distance(HealthRecord a, HealthRecord b) {
        Instant x = a.getCreatedAt();
        Instant y = b.getCreatedAt();
        return x == null || y == null ? Long.MAX_VALUE : Math.abs(x.toEpochMilli() - y.toEpochMilli());
    }
}
