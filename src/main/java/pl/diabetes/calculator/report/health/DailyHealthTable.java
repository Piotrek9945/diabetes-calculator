package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.data.FoodPortion;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator;
import pl.diabetes.calculator.report.metrics.Stats;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One row per day joining every source (watch, CGM, insulin, meals, loop) for the monthly agent's cross-area look, and
 * {@link #compare} for "days with X vs without X" effects computed in Java (rule AD-9: the agent picks what to test,
 * the numbers come from here). Glucose exists for {@code report.history-days} (90), autosens for
 * the period + 3 days (at least {@code report.loop-days}, 28); older rows have those fields empty.
 */
public final class DailyHealthTable {

    /** Numeric daily metrics the agent can compare (name → description), also the row fields. */
    public static final Map<String, String> METRICS = new LinkedHashMap<>();
    static final int MIN_DAYS = 5;

    static {
        METRICS.put("senH", "sen w nocy kończącej się tego dnia, godziny");
        METRICS.put("zasniecieGodz", "pora zaśnięcia jako godzina od południa poprzedniego dnia (23.5 = 23:30, 25 = 01:00)");
        METRICS.put("glebokiMin", "sen głęboki, min");
        METRICS.put("remMin", "sen REM, min");
        METRICS.put("czuwanieMin", "czuwanie w nocy, min");
        METRICS.put("spo2", "średnia SpO2 w nocy, %");
        METRICS.put("wynikSnu", "wynik snu Samsung Health (0-100) nocy kończącej się tego dnia");
        METRICS.put("wynikEnergii", "wynik energii Samsung Health (0-100) tego dnia");
        METRICS.put("kroki", "kroki");
        METRICS.put("cwiczeniaMin", "minuty ćwiczeń");
        METRICS.put("czasAktywnosciMin", "czas aktywności Samsung Health, min");
        METRICS.put("kalorieAktywne", "kalorie spalone w aktywności (Samsung Health), kcal");
        METRICS.put("kalorieSpalone", "wszystkie kalorie spalone w dniu (Samsung Health, z przemianą spoczynkową), kcal");
        METRICS.put("pietra", "piętra pokonane");
        METRICS.put("tetnoSpoczynkowe", "tętno spoczynkowe");
        METRICS.put("cisnienieSkurczowe", "ciśnienie skurczowe");
        METRICS.put("masaKg", "masa ciała");
        METRICS.put("tirPct", "TIR 70-180 dnia, %");
        METRICS.put("sredniaGlikemia", "średnia glikemia dnia");
        METRICS.put("cvPct", "zmienność glikemii dnia (CV), %");
        METRICS.put("hipo", "epizody < 70 dnia");
        METRICS.put("nocPonizej70Pct", "noc po tym dniu (0-6): % czasu < 70");
        METRICS.put("nocSrednia", "noc po tym dniu (0-6): średnia glikemia");
        METRICS.put("insulinaU", "insulina dnia, j.");
        METRICS.put("weglowodanyG", "węglowodany dnia (zalogowane), g");
        METRICS.put("kcal", "energia z posiłków z pełnym składem, kcal");
        METRICS.put("bialkoG", "białko z posiłków z pełnym składem, g");
        METRICS.put("ostatniPosilekGodz", "godzina ostatniego posiłku dnia (21.5 = 21:30)");
        METRICS.put("autosens", "mediana autosens (pętla) dnia");
        METRICS.put("gorszyDzien", "gorszy dzień wg tygodniowej ankiety samopoczucia (1 tak, 0 nie; brak = tydzień "
                + "niewypełniony)");
    }

    private DailyHealthTable() {
    }

    /** Rows from {@code from} to {@code to} inclusive, oldest first. */
    public static List<Map<String, Object>> rows(HealthData data, LocalDate from, LocalDate to) {
        ReportData report = data.report();
        Map<LocalDate, WearableDaily> watch = new HashMap<>();
        data.wearable()
            .forEach(w -> watch.put(w.getDate(), w));
        Map<String, GlucoseMetricsCalculator.DayStats> glucose = new HashMap<>();
        long start = Math.max(report.startOfDay(from), report.historyStart()
                                                             .toEpochMilli());
        long end = report.startOfDay(to.plusDays(1));
        if (start < end) {
            GlucoseMetricsCalculator.days(report, start, end)
                                    .forEach(d -> glucose.put(d.date(), d));
        }
        Map<LocalDate, Double> autosens = RecoveryAnalyzer.autosensByDay(data);
        Map<LocalDate, double[]> food = food(report);
        List<Map<String, Object>> rows = new ArrayList<>();
        for (LocalDate day = from; !day.isAfter(to); day = day.plusDays(1)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("data", day.toString());
            row.put("dzien", GlucoseMetricsCalculator.weekday(day));
            WearableDaily w = watch.get(day);
            if (w != null) {
                put(row, "senH", w.getSleepMinutes() == null ? null : Stats.r1(w.getSleepMinutes() / 60.0));
                put(row, "zasniecieGodz", fromNoon(w.getSleepStart()));
                put(row, "glebokiMin", w.getDeepSleepMinutes());
                put(row, "remMin", w.getRemSleepMinutes());
                put(row, "czuwanieMin", w.getAwakeMinutes());
                put(row, "spo2", w.getSpo2Avg());
                put(row, "wynikSnu", w.getSleepScore());
                put(row, "wynikEnergii", w.getEnergyScore());
                put(row, "kroki", w.getSteps() == null || w.getSteps() == 0 ? null : w.getSteps());
                put(row, "cwiczeniaMin", w.getExerciseMinutes());
                put(row, "czasAktywnosciMin", w.getActiveMinutes());
                put(row, "kalorieAktywne", w.getActiveCalories());
                put(row, "kalorieSpalone", w.getCaloriesTotal());
                put(row, "pietra", w.getFloors());
                put(row, "tetnoSpoczynkowe", w.getRestingHeartRate());
                put(row, "cisnienieSkurczowe", w.getBpSystolic());
                put(row, "masaKg", w.getWeightKg());
            }
            GlucoseMetricsCalculator.DayStats g = glucose.get(day.toString());
            if (g != null && g.mean() != null && g.coveragePct() != null && g.coveragePct() >= 50) {
                put(row, "tirPct", g.inRangePct());
                put(row, "sredniaGlikemia", g.mean());
                put(row, "cvPct", g.cv());
                put(row, "hipo", g.hypoEvents());
                put(row, "insulinaU", g.insulin());
                put(row, "weglowodanyG", g.carbs());
                long nightStart = report.startOfDay(day.plusDays(1));
                int[] night = report.glucose()
                                    .values(nightStart, report.atHour(day.plusDays(1), 6));
                if (night.length >= 36) {
                    put(row, "nocPonizej70Pct", Stats.r1(java.util.Arrays.stream(night)
                                                                         .filter(x -> x < 70)
                                                                         .count() * 100.0 / night.length));
                    put(row, "nocSrednia", Stats.r1(Stats.mean(Stats.toArray(night))));
                }
            }
            double[] f = food.get(day);
            if (f != null) {
                if (f[3] > 0) {
                    put(row, "kcal", Math.round(f[0]));
                    put(row, "bialkoG", Math.round(f[1]));
                }
                put(row, "ostatniPosilekGodz", Stats.r1(f[2]));
            }
            put(row, "autosens", autosens.get(day) == null ? null : Stats.r2(autosens.get(day)));
            Boolean worse = WellbeingDays.worseDay(report.wellbeing(), day);
            put(row, "gorszyDzien", worse == null ? null : worse ? 1 : 0);
            rows.add(row);
        }
        return rows;
    }

    /**
     * Days where {@code metric op threshold} holds vs the other days with that metric, compared on {@code outcome}
     * of the same day ({@code lagDays} 0) or the next day (1). Needs {@link #MIN_DAYS} days in both groups.
     */
    public static Map<String, Object> compare(List<Map<String, Object>> rows, String metric, String op,
                                              double threshold, String outcome, int lagDays) {
        if (!METRICS.containsKey(metric) || !METRICS.containsKey(outcome)) {
            throw new IllegalArgumentException("nieznana miara; dostępne: " + METRICS.keySet());
        }
        if (!List.of(">=", "<=", ">", "<").contains(op)) {
            throw new IllegalArgumentException("operator: >=, <=, > lub <");
        }
        int lag = Math.max(0, Math.min(1, lagDays));
        List<Double> with = new ArrayList<>();
        List<Double> other = new ArrayList<>();
        for (int i = 0; i + lag < rows.size(); i++) {
            Double x = number(rows.get(i)
                                  .get(metric));
            Double y = number(rows.get(i + lag)
                                  .get(outcome));
            if (x == null || y == null) {
                continue;
            }
            boolean match = switch (op) {
                case ">=" -> x >= threshold;
                case "<=" -> x <= threshold;
                case ">" -> x > threshold;
                default -> x < threshold;
            };
            (match ? with : other).add(y);
        }
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("warunek", metric + " " + op + " " + threshold);
        r.put("wynik", outcome + (lag == 1 ? " następnego dnia" : " tego samego dnia"));
        r.put("dniZWarunkiem", with.size());
        r.put("dniPozostale", other.size());
        if (with.size() < MIN_DAYS || other.size() < MIN_DAYS) {
            r.put("wniosek", "za mało dni (potrzeba co najmniej " + MIN_DAYS + " w każdej grupie)");
            return r;
        }
        double[] a = Stats.toArray(with);
        double[] b = Stats.toArray(other);
        double[] diff = Stats.bootstrapMeanDifference(a, b, 1000);
        r.put("sredniaZWarunkiem", Stats.r1(Stats.mean(a)));
        r.put("sredniaPozostale", Stats.r1(Stats.mean(b)));
        r.put("roznica", Stats.r1(diff[0]));
        r.put("przedzial95", List.of(Stats.r1(diff[1]), Stats.r1(diff[2])));
        r.put("istotne", diff[1] > 0 || diff[2] < 0);
        return r;
    }

    /** Date → {kcal, protein g, hour of the last meal, 1 if any meal had full composition}; kcal/protein only from those. */
    private static Map<LocalDate, double[]> food(ReportData report) {
        Map<LocalDate, double[]> byDay = new HashMap<>();
        for (MealEpisode m : report.meals()) {
            LocalDate day = report.localDate(m.start());
            double[] sum = byDay.computeIfAbsent(day, d -> new double[4]);
            if (m.hasComposition()) {
                sum[3] = 1;
                for (FoodPortion f : m.foods()) {
                    sum[0] += f.energy() == null ? 0 : f.energy();
                    sum[1] += f.protein() == null ? 0 : f.protein();
                }
            }
            double hour = report.hourOfDay(m.start());
            sum[2] = Math.max(sum[2], hour);
        }
        return byDay;
    }

    private static Double fromNoon(LocalTime t) {
        if (t == null) {
            return null;
        }
        double h = t.getHour() + t.getMinute() / 60.0;
        return Stats.r1(h < 12 ? h + 24 : h);
    }

    private static Double number(Object v) {
        return v instanceof Number n ? n.doubleValue() : null;
    }

    private static void put(Map<String, Object> row, String key, Object value) {
        if (value != null) {
            row.put(key, value);
        }
    }
}
