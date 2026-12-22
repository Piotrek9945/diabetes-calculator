package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.model.WearableHour;
import pl.diabetes.calculator.model.entity.WearableDaily;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * Steps and heart rate by clock hour and by weekday, from the hourly watch data ({@link WearableDaily#getHours()}).
 * Within a day that has hourly data, an hour without a step entry counts as 0 steps; heart rate is averaged only over
 * hours that have it.
 * <p>
 * Health Connect spreads a coarse step record evenly over the hours it spans, so a day whose hourly steps are all the
 * same ({@link #flatSteps}) carries no information about when the steps happened. Such days are left out of every
 * hourly step figure (their daily total still counts); heart rate is real and stays.
 */
public final class ActivityByHour {

    static final String[] WEEKDAYS = {"poniedziałek", "wtorek", "środa", "czwartek", "piątek", "sobota", "niedziela"};
    private static final int[][] PARTS = {{0, 6}, {6, 12}, {12, 18}, {18, 24}};
    private static final String[] PART_NAMES = {"noc 0-6", "rano 6-12", "popołudnie 12-18", "wieczór 18-24"};

    private ActivityByHour() {
    }

    /** A day with at least this many hourly step values, all equal, is a daily total spread evenly. */
    static final int FLAT_MIN_HOURS = 12;

    /** True when the day's hourly steps are one value repeated: not a real distribution over the day. */
    public static boolean flatSteps(WearableDaily w) {
        List<Integer> steps = WearableHour.parse(w == null ? null : w.getHours())
                                          .stream()
                                          .map(WearableHour::steps)
                                          .filter(Objects::nonNull)
                                          .toList();
        return steps.size() >= FLAT_MIN_HOURS && steps.stream()
                                                      .distinct()
                                                      .count() == 1;
    }

    /** Hours of one day indexed 0-23 (null where no data). */
    public static WearableHour[] day(WearableDaily w) {
        WearableHour[] result = new WearableHour[24];
        if (w != null) {
            for (WearableHour h : WearableHour.parse(w.getHours())) {
                if (h.hour() >= 0 && h.hour() < 24) {
                    result[h.hour()] = h;
                }
            }
        }
        return result;
    }

    /** Hour-of-day profile, weekday means and per-weekday time-of-day split of the days in [from, to]. */
    public static Object profile(List<WearableDaily> wearable, LocalDate from, LocalDate to) {
        List<WearableDaily> days = wearable.stream()
                                           .filter(w -> !w.getDate()
                                                          .isBefore(from) && !w.getDate()
                                                                               .isAfter(to))
                                           .filter(w -> !WearableHour.parse(w.getHours())
                                                                     .isEmpty())
                                           .toList();
        if (days.isEmpty()) {
            return "Brak danych godzinowych z zegarka w tym okresie (telefon wysyła je od wersji aplikacji z "
                    + "grudnia 2026; starsze dni mają tylko sumy dzienne – patrz dane dzienne).";
        }
        List<WearableDaily> stepDays = days.stream()
                                           .filter(w -> !flatSteps(w))
                                           .toList();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("okres", from + " – " + to);
        result.put("dniZDanymiGodzinowymi", days.size());
        result.put("dniZRozklademKrokowWGodzinach", stepDays.size());
        result.put("uwaga", "tętno: średnia z godzin, w których zegarek mierzył (dane rzeczywiste). aktywne minuty: "
                + "czas aktywności z Samsung Health w danej godzinie, średnio na dzień, który je ma (0-60). "
                + "Gdy kroków godzinowych brak, porę ruchu oceniaj z tętna i aktywnych minut. kroki godzinowe: średnia na dzień z "
                + "dni, w których zegarek podał prawdziwy rozkład (godzina bez wpisu = 0 kroków). Dni, w których "
                + "wszystkie godziny mają tyle samo kroków, to suma dzienna rozłożona równo przez Health Connect: "
                + "pominięte w krokach godzinowych (" + (days.size() - stepDays.size()) + " z " + days.size()
                + "), ale wliczone w krokiDziennie. Gdy dniZRozklademKrokowWGodzinach = 0, nie wnioskuj o porze "
                + "ruchu z kroków, tylko z tętna");
        result.put("godziny", hours(stepDays, days));
        result.put("najwyzszeTetnoGodziny", topHeartRateHours(days));
        result.put("dniGodzinowo", dayByHour(days));
        List<Map<String, Object>> weekdays = new ArrayList<>();
        for (DayOfWeek dow : DayOfWeek.values()) {
            List<WearableDaily> group = days.stream()
                                            .filter(w -> w.getDate()
                                                          .getDayOfWeek() == dow)
                                            .toList();
            if (group.isEmpty()) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("dzien", WEEKDAYS[dow.ordinal()]);
            row.put("dni", group.size());
            row.put("krokiDziennie", round(group.stream()
                                                .mapToDouble(ActivityByHour::totalSteps)
                                                .average()
                                                .orElse(0)));
            row.put("tetnoSrednie", meanHr(group, 0, 24));
            List<WearableDaily> stepGroup = group.stream()
                                                 .filter(w -> !flatSteps(w))
                                                 .toList();
            Map<String, Object> parts = new LinkedHashMap<>();
            for (int p = 0; p < PARTS.length; p++) {
                Map<String, Object> part = new LinkedHashMap<>();
                part.put("kroki", meanSteps(stepGroup, PARTS[p][0], PARTS[p][1]));
                part.put("tetno", meanHr(group, PARTS[p][0], PARTS[p][1]));
                part.put("aktywneMinuty", meanActive(group, PARTS[p][0], PARTS[p][1]));
                parts.put(PART_NAMES[p], part);
            }
            row.put("poryDnia", parts);
            row.put("najaktywniejszeGodziny", topHours(stepGroup));
            weekdays.add(row);
        }
        result.put("dniTygodnia", weekdays);
        return result;
    }

    private static List<Map<String, Object>> hours(List<WearableDaily> stepDays, List<WearableDaily> days) {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("godz", h);
            row.put("krokiSrednio", meanSteps(stepDays, h, h + 1));
            row.put("tetnoSrednie", meanHr(days, h, h + 1));
            row.put("tetnoMaxSrednio", mean(days, h, h + 1, WearableHour::hrMax));
            row.put("aktywneMinutySrednio", meanActive(days, h, h + 1));
            rows.add(row);
        }
        return rows;
    }

    /** One line per day, 24 comma-separated values (index = clock hour 0-23, "—" = no data). */
    private static Map<String, Object> dayByHour(List<WearableDaily> days) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("opis", "każda wartość to godziny 0,1,...,23 po kolei; — = brak danych");
        for (WearableDaily w : days.stream()
                                   .sorted(Comparator.comparing(WearableDaily::getDate))
                                   .toList()) {
            WearableHour[] hours = day(w);
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("tetno", series(hours, WearableHour::hrAvg));
            if (hasActive(w)) {
                row.put("aktywneMinuty", series(hours, WearableHour::activeMinutes));
            }
            if (flatSteps(w)) {
                row.put("kroki", "brak rozkładu godzinowego (suma dzienna " + w.getSteps() + " rozłożona równo)");
            } else {
                row.put("kroki", series(hours, WearableHour::steps));
            }
            result.put(w.getDate() + " " + WEEKDAYS[w.getDate()
                                                     .getDayOfWeek()
                                                     .ordinal()], row);
        }
        return result;
    }

    private static String series(WearableHour[] hours, Function<WearableHour, Integer> value) {
        StringBuilder sb = new StringBuilder();
        for (int h = 0; h < 24; h++) {
            Integer v = hours[h] == null ? null : value.apply(hours[h]);
            sb.append(h == 0 ? "" : ",")
              .append(v == null ? "—" : v.toString());
        }
        return sb.toString();
    }

    /** The 3 hours with the highest mean heart rate, e.g. "17:00 (tętno 96)". */
    private static List<String> topHeartRateHours(List<WearableDaily> days) {
        List<int[]> hours = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            Integer hr = meanHr(days, h, h + 1);
            if (hr != null) {
                hours.add(new int[]{h, hr});
            }
        }
        return hours.stream()
                    .sorted(Comparator.comparingInt((int[] a) -> a[1])
                                      .reversed())
                    .limit(3)
                    .map(a -> "%02d:00 (tętno %d)".formatted(a[0], a[1]))
                    .toList();
    }

    private static double totalSteps(WearableDaily w) {
        if (w.getSteps() != null) {
            return w.getSteps();
        }
        return WearableHour.parse(w.getHours())
                           .stream()
                           .map(WearableHour::steps)
                           .filter(Objects::nonNull)
                           .mapToInt(Integer::intValue)
                           .sum();
    }

    /** Mean steps per day in hours [from, to), missing hours = 0; null without days. */
    private static Integer meanSteps(List<WearableDaily> days, int from, int to) {
        if (days.isEmpty()) {
            return null;
        }
        double sum = 0;
        for (WearableDaily w : days) {
            WearableHour[] hours = day(w);
            for (int h = from; h < to; h++) {
                if (hours[h] != null && hours[h].steps() != null) {
                    sum += hours[h].steps();
                }
            }
        }
        return round(sum / days.size());
    }

    private static boolean hasActive(WearableDaily w) {
        return WearableHour.parse(w.getHours())
                           .stream()
                           .anyMatch(h -> h.activeMinutes() != null);
    }

    /**
     * Mean active minutes per day in hours [from, to) over the days that have active time at all (a missing hour on
     * such a day = 0); null when no day has it.
     */
    private static Integer meanActive(List<WearableDaily> days, int from, int to) {
        List<WearableDaily> withActive = days.stream()
                                             .filter(ActivityByHour::hasActive)
                                             .toList();
        if (withActive.isEmpty()) {
            return null;
        }
        double sum = 0;
        for (WearableDaily w : withActive) {
            WearableHour[] hours = day(w);
            for (int h = from; h < to; h++) {
                if (hours[h] != null && hours[h].activeMinutes() != null) {
                    sum += hours[h].activeMinutes();
                }
            }
        }
        return round(sum / withActive.size());
    }

    private static Integer meanHr(List<WearableDaily> days, int from, int to) {
        return mean(days, from, to, WearableHour::hrAvg);
    }

    private static Integer mean(List<WearableDaily> days, int from, int to, Function<WearableHour, Integer> value) {
        double sum = 0;
        int n = 0;
        for (WearableDaily w : days) {
            WearableHour[] hours = day(w);
            for (int h = from; h < to; h++) {
                Integer v = hours[h] == null ? null : value.apply(hours[h]);
                if (v != null) {
                    sum += v;
                    n++;
                }
            }
        }
        return n == 0 ? null : round(sum / n);
    }

    /** The 3 hours with the most mean steps, e.g. "17:00 (1850)". */
    private static List<String> topHours(List<WearableDaily> days) {
        List<int[]> hours = new ArrayList<>();
        for (int h = 0; h < 24; h++) {
            Integer steps = meanSteps(days, h, h + 1);
            if (steps != null && steps > 0) {
                hours.add(new int[]{h, steps});
            }
        }
        return hours.stream()
                    .sorted(Comparator.comparingInt((int[] a) -> a[1])
                                      .reversed())
                    .limit(3)
                    .map(a -> "%02d:00 (%d)".formatted(a[0], a[1]))
                    .toList();
    }

    private static Integer round(double v) {
        return (int) Math.round(v);
    }
}
