package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.metrics.BloodPressureReadings;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Home blood pressure of the period, per date (watch and lab form; the form wins on the same date and several form
 * readings of a date are averaged), classified by
 * the ESC 2024 home thresholds: below 120/70 normal, below 135/85 elevated, else hypertension. With diabetes the target
 * is a systolic of 120-129 when tolerated.
 * <p>
 * Status: no readings → attention with diagnosed hypertension ({@code report.patient.conditions}), else no data;
 * mean at least 135/85 → concern; at least 130/80 → attention (above the diabetes target); else good.
 * <p>
 * ESC 2024 home measurement protocol, as far as a day mean allows (the protocol does not require a morning and an
 * evening reading): the first day of a series of at least {@link #DROP_FIRST_FROM} days is left out (first readings run high), a mean of
 * fewer than {@link #MIN_DAYS} days is only indicative and never gives "concern", and a full series is
 * {@link #FULL_DAYS} days.
 */
public final class BloodPressureAnalyzer {

    /**
     * @param protocol     how the series compares with the ESC home protocol (Polish, for the mail and the agent)
     * @param measurements the period's lab form readings with their part of the day, oldest first
     * @param partsOfDay   their means per part of the day
     */
    public record BloodPressure(int days, Integer systolic, Integer diastolic, Integer previousSystolic,
                                Integer previousDiastolic, String category, boolean hypertensionDiagnosed,
                                AreaStatus status, String protocol,
                                List<BloodPressureReadings.Reading> measurements,
                                List<BloodPressureReadings.PartMean> partsOfDay) {
    }

    static final int MIN_DAYS = 3;
    static final int DROP_FIRST_FROM = 4;
    static final int FULL_DAYS = 7;

    private BloodPressureAnalyzer() {
    }

    public static BloodPressure analyze(HealthData data) {
        Map<LocalDate, int[]> all = readings(data);
        Map<LocalDate, int[]> cur = protocol(in(all, data.period()));
        Map<LocalDate, int[]> prev = protocol(in(all, data.period()
                                                          .previous()));
        Integer sys = mean(cur, 0);
        Integer dia = mean(cur, 1);
        boolean diagnosed = data.patient()
                                .hasCondition("nadciśn");
        AreaStatus status = status(sys, dia, diagnosed);
        if (status == AreaStatus.CONCERN && cur.size() < MIN_DAYS) {
            status = AreaStatus.ATTENTION;   // one or two readings do not make hypertension: confirm with a series
        }
        List<BloodPressureReadings.Reading> measurements = BloodPressureReadings.of(data.records())
                .stream()
                .filter(r -> data.period()
                                 .contains(LocalDate.parse(r.date())))
                .toList();
        return new BloodPressure(cur.size(), sys, dia, mean(prev, 0), mean(prev, 1), category(sys, dia), diagnosed,
                                 status, protocolNote(cur.size()), measurements,
                                 BloodPressureReadings.byPartOfDay(measurements));
    }

    /** The readings without the first day of a series long enough to spare it. */
    static Map<LocalDate, int[]> protocol(Map<LocalDate, int[]> readings) {
        if (readings.size() < DROP_FIRST_FROM) {
            return readings;
        }
        Map<LocalDate, int[]> result = new TreeMap<>(readings);
        result.remove(((TreeMap<LocalDate, int[]>) result).firstKey());
        return result;
    }

    static String protocolNote(int days) {
        if (days == 0) {
            return null;
        }
        if (days < MIN_DAYS) {
            return "za mało pomiarów (" + days + " dni, potrzeba co najmniej " + MIN_DAYS
                    + ") – wynik orientacyjny; zmierz serię według ESC: 7 dni, rano i wieczorem po 2 pomiary";
        }
        if (days < FULL_DAYS) {
            return "krótka seria (" + days + " dni) – ESC zaleca 7 dni, rano i wieczorem po 2 pomiary";
        }
        return "pełna seria (" + days + " dni, bez pierwszego dnia)";
    }

    static String category(Integer sys, Integer dia) {
        if (sys == null) {
            return null;
        }
        int d = dia == null ? 0 : dia;
        if (sys < 120 && d < 70) {
            return "prawidłowe";
        }
        if (sys < 135 && d < 85) {
            return "podwyższone";
        }
        return "nadciśnienie (≥ 135/85 w pomiarach domowych)";
    }

    static AreaStatus status(Integer sys, Integer dia, boolean diagnosed) {
        if (sys == null) {
            return diagnosed ? AreaStatus.ATTENTION : AreaStatus.NO_DATA;
        }
        int d = dia == null ? 0 : dia;
        if (sys >= 135 || d >= 85) {
            return AreaStatus.CONCERN;
        }
        if (sys >= 130 || d >= 80) {
            return AreaStatus.ATTENTION;
        }
        return AreaStatus.GOOD;
    }

    /** Date → [systolic, diastolic or -1]. */
    static Map<LocalDate, int[]> readings(HealthData data) {
        Map<LocalDate, int[]> byDate = new TreeMap<>();
        for (WearableDaily w : data.wearable()) {
            if (w.getBpSystolic() != null) {
                byDate.put(w.getDate(), new int[]{w.getBpSystolic(), w.getBpDiastolic() == null ? -1
                        : w.getBpDiastolic()});
            }
        }
        BloodPressureReadings.of(data.records())
                             .stream()
                             .collect(Collectors.groupingBy(r -> LocalDate.parse(r.date())))
                             .forEach((date, day) -> {
                                 Integer dia = BloodPressureReadings.mean(day.stream()
                                                                             .map(BloodPressureReadings.Reading::diastolic)
                                                                             .filter(Objects::nonNull)
                                                                             .toList());
                                 byDate.put(date, new int[]{BloodPressureReadings.mean(day.stream()
                                                                                          .map(BloodPressureReadings.Reading::systolic)
                                                                                          .toList()),
                                         dia == null ? -1 : dia});
                             });
        return byDate;
    }

    private static Map<LocalDate, int[]> in(Map<LocalDate, int[]> all, HealthPeriod p) {
        Map<LocalDate, int[]> result = new TreeMap<>();
        all.forEach((d, v) -> {
            if (p.contains(d)) {
                result.put(d, v);
            }
        });
        return result;
    }

    private static Integer mean(Map<LocalDate, int[]> readings, int index) {
        List<Double> values = readings.values()
                                      .stream()
                                      .filter(v -> v[index] >= 0)
                                      .map(v -> (double) v[index])
                                      .toList();
        return SleepAnalyzer.round(SleepAnalyzer.mean(values));
    }
}
