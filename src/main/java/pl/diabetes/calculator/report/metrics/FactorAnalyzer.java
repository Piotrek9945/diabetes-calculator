package pl.diabetes.calculator.report.metrics;

import pl.diabetes.calculator.report.health.WellbeingDays;
import pl.diabetes.calculator.injection.InjectionEvents.InjectionEvent;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.report.data.FoodPortion;
import pl.diabetes.calculator.report.data.MealEpisode;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Which day features go together with better or worse glucose. For every day (local) it collects features (site age,
 * site area, problems, sensor day, reservoir age, weekend, carbs, WBT, alcohol, illness/stress notes, exercise, late
 * dinner, profile percentage; from the watch: steps, exercise minutes, sleep of the night before, resting heart rate,
 * bedtime regularity, deep and REM sleep, night SpO2)
 * and outcomes (day TIR, mean, CV; the following night 0-6 TBR and mean; fasting glucose
 * 6-7 next morning). Each feature value is compared with all other days: difference of means with a 95% bootstrap
 * interval. "Istotne" = both groups have at least {@link #MIN_DAYS} days and the interval excludes 0. These are
 * associations, not causes.
 */
public final class FactorAnalyzer {

    static final int MIN_DAYS = 5;
    /** Factor from the weekly wellbeing check-in; only days of weeks with a check-in have it. */
    public static final String WORSE_DAY = "gorszy dzień (samopoczucie)";
    private static final long HOUR = 3_600_000L;
    private static final Pattern ALCOHOL = Pattern.compile(
            "piwo|wino|w[oó]dk|alkohol|drink|whisk|prosecco|cydr|nalewk|likier|rum|gin\\b|szampan|koktajl");
    private static final Pattern SICK = Pattern.compile(
            "chor|przezi[eę]bi|gor[aą]czk|infekc|grypa|katar|antybiotyk|covid|wirus");
    private static final Pattern STRESS = Pattern.compile("stres|nerw|egzamin|zm[eę]czen|niewyspan|bezsenn");

    public record DayFeatures(String date, Map<String, String> features, Map<String, Double> outcomes) {
    }

    public record FactorEffect(String factor, String value, String outcome, int days, int otherDays,
                               Double meanWith, Double meanOther, Double difference, Double ciLow, Double ciHigh,
                               boolean significant) {
    }

    public record FactorAnalysis(int days, List<FactorEffect> significant, List<FactorEffect> all,
                                 List<String> unavailable) {
    }

    static final Map<String, String> OUTCOMES = new LinkedHashMap<>();

    static {
        OUTCOMES.put("tir", "TIR dnia %");
        OUTCOMES.put("mean", "średnia dnia");
        OUTCOMES.put("cv", "CV dnia %");
        OUTCOMES.put("nightTbr", "noc 0-6: % <70");
        OUTCOMES.put("nightMean", "noc 0-6: średnia");
        OUTCOMES.put("fasting", "na czczo 6-7 rano");
    }

    private FactorAnalyzer() {
    }

    public static FactorAnalysis analyze(ReportData data, long from, long to) {
        List<DayFeatures> days = days(data, from, to);
        List<FactorEffect> all = new ArrayList<>();
        Map<String, List<String>> values = new LinkedHashMap<>();
        for (DayFeatures d : days) {
            d.features()
             .forEach((k, v) -> {
                 List<String> list = values.computeIfAbsent(k, x -> new ArrayList<>());
                 if (!list.contains(v)) {
                     list.add(v);
                 }
             });
        }
        values.forEach((factor, factorValues) -> {
            if (factorValues.size() < 2) {
                return;
            }
            for (String value : factorValues) {
                for (Map.Entry<String, String> outcome : OUTCOMES.entrySet()) {
                    FactorEffect effect = effect(days, factor, value, outcome.getKey(), outcome.getValue());
                    if (effect != null) {
                        all.add(effect);
                    }
                }
            }
        });
        List<FactorEffect> significant = all.stream()
                                            .filter(FactorEffect::significant)
                                            .sorted((a, b) -> Double.compare(Math.abs(b.difference()),
                                                                             Math.abs(a.difference())))
                                            .toList();
        List<String> unavailable = new ArrayList<>();
        if (data.localizatorError() != null) {
            unavailable.add("miejsce i problemy wkłuć (lokalizator: " + data.localizatorError() + ")");
        }
        if (data.wearable()
                .isEmpty()) {
            unavailable.add("kroki, sen, SpO2 i tętno z zegarka (brak synchronizacji Health Connect z aplikacji na telefonie)");
        }
        return new FactorAnalysis(days.size(), significant, all, unavailable);
    }

    private static FactorEffect effect(List<DayFeatures> days, String factor, String value, String outcomeKey,
                                       String outcomeLabel) {
        List<Double> with = new ArrayList<>();
        List<Double> other = new ArrayList<>();
        for (DayFeatures d : days) {
            Double outcome = d.outcomes()
                              .get(outcomeKey);
            String v = d.features()
                        .get(factor);
            if (outcome == null || v == null) {
                continue;
            }
            (value.equals(v) ? with : other).add(outcome);
        }
        if (with.size() < 2 || other.size() < 2) {
            return null;
        }
        double[] a = Stats.toArray(with);
        double[] b = Stats.toArray(other);
        double[] diff = Stats.bootstrapMeanDifference(a, b, 1000);
        boolean significant = a.length >= MIN_DAYS && b.length >= MIN_DAYS && (diff[1] > 0 || diff[2] < 0);
        return new FactorEffect(factor, value, outcomeLabel, a.length, b.length, Stats.r1(Stats.mean(a)),
                                Stats.r1(Stats.mean(b)), Stats.r1(diff[0]), Stats.r1(diff[1]), Stats.r1(diff[2]),
                                significant);
    }

    public static List<DayFeatures> days(ReportData data, long from, long to) {
        List<DayFeatures> result = new ArrayList<>();
        long first = Math.max(from, data.dataStartMillis());
        double carbs75 = percentileOfDailyCarbs(data, first, to, 75);
        WatchThresholds watch = WatchThresholds.of(data.wearable());
        Map<LocalDate, WearableDaily> wearable = new java.util.HashMap<>();
        data.wearable()
            .forEach(w -> wearable.put(w.getDate(), w));
        for (LocalDate day = data.localDate(first); data.startOfDay(day.plusDays(1)) <= to; day = day.plusDays(1)) {
            long start = data.startOfDay(day);
            if (start < first - 2 * HOUR) {
                continue; // partial first day
            }
            long end = data.startOfDay(day.plusDays(1));
            Map<String, Double> outcomes = outcomes(data, start, end);
            if (outcomes.isEmpty()) {
                continue;
            }
            Map<String, String> features = features(data, day, start, end, carbs75);
            watchFeatures(features, wearable.get(day), watch);
            Boolean worse = WellbeingDays.worseDay(data.wellbeing(), day);
            if (worse != null) {
                features.put(WORSE_DAY, worse ? "tak" : "nie");
            }
            result.add(new DayFeatures(day.toString(), features, outcomes));
        }
        return result;
    }

    private static Map<String, Double> outcomes(ReportData data, long start, long end) {
        Map<String, Double> o = new LinkedHashMap<>();
        int[] v = data.glucose()
                      .values(start, end);
        if (v.length < 144) { // less than half a day of readings
            return o;
        }
        double[] d = Stats.toArray(v);
        double mean = Stats.mean(d);
        o.put("tir", Stats.r1(java.util.Arrays.stream(v)
                                               .filter(x -> x >= 70 && x <= 180)
                                               .count() * 100.0 / v.length));
        o.put("mean", Stats.r1(mean));
        Double sd = Stats.sd(d);
        if (sd != null) {
            o.put("cv", Stats.r1(sd / mean * 100));
        }
        long six = data.atHour(data.localDate(end), 6);
        int[] night = data.glucose()
                          .values(end, six);
        if (night.length >= 36) {
            o.put("nightTbr", Stats.r1(java.util.Arrays.stream(night)
                                                       .filter(x -> x < 70)
                                                       .count() * 100.0 / night.length));
            o.put("nightMean", Stats.r1(Stats.mean(Stats.toArray(night))));
        }
        int[] fasting = data.glucose()
                            .values(six, data.atHour(data.localDate(end), 7));
        if (fasting.length >= 6) {
            o.put("fasting", Stats.r1(Stats.median(Stats.toArray(fasting))));
        }
        return o;
    }

    private static Map<String, String> features(ReportData data, LocalDate day, long start, long end,
                                                double carbs75) {
        Map<String, String> f = new LinkedHashMap<>();
        long noon = data.atHour(day, 12);
        f.put("dzień tygodnia", day.getDayOfWeek() == DayOfWeek.SATURDAY || day.getDayOfWeek() == DayOfWeek.SUNDAY
                ? "weekend" : "dzień roboczy");

        Long siteChange = lastEvent(data, "Site Change", noon);
        if (siteChange != null) {
            long age = (noon - siteChange) / ReportData.DAY + 1;
            f.put("dzień wkłucia", age >= 3 ? "3+" : String.valueOf(age));
        }
        Long reservoir = lastEvent(data, "Insulin Change", noon);
        if (reservoir != null) {
            f.put("insulina w zbiorniku", (noon - reservoir) / ReportData.DAY + 1 >= 3 ? "3+ dni" : "1-2 dni");
        }
        Long sensor = lastSensorChange(data, noon);
        if (sensor != null) {
            f.put("dzień sensora", (noon - sensor) / ReportData.DAY == 0 ? "1. dzień" : "kolejny dzień");
        }
        InjectionEvent site = lastInjection(data, noon, data.zone());
        if (site != null) {
            f.put("miejsce wkłucia", site.area());
            f.put("problem z wkłuciem", site.hasProblem() ? site.problem() : "brak");
        }

        List<MealEpisode> meals = data.meals()
                                      .stream()
                                      .filter(m -> m.start() >= start && m.start() < end)
                                      .toList();
        double carbs = meals.stream()
                            .mapToDouble(MealEpisode::totalCarbs)
                            .sum();
        if (!Double.isNaN(carbs75)) {
            f.put("dużo węglowodanów", carbs >= carbs75 ? "tak (górne 25%)" : "nie");
        }
        double wbt = meals.stream()
                          .mapToDouble(MealEpisode::wbt)
                          .sum();
        f.put("WBT w ciągu dnia", wbt > 4 ? "ponad 4 WBT" : wbt >= 0.5 ? "do 4 WBT" : "brak");
        f.put("późna kolacja (po 21)", meals.stream()
                                            .anyMatch(m -> m.start() >= data.atHour(day, 21)) ? "tak" : "nie");

        String text = dayText(data, meals, start, end);
        f.put("alkohol", ALCOHOL.matcher(text)
                                .find() ? "tak" : "nie");
        f.put("choroba (notatki)", SICK.matcher(text)
                                       .find() ? "tak" : "nie");
        f.put("stres/zmęczenie (notatki)", STRESS.matcher(text)
                                                 .find() ? "tak" : "nie");
        f.put("aktywność (cel tymczasowy/ćwiczenia)", activity(data, start, end) ? "tak" : "nie");
        var active = data.profiles()
                         .activeSwitch(noon);
        f.put("procent profilu", active == null ? "100%" : active.percentage() + "%");
        return f;
    }

    /** Watch cut-offs need this many days with the value. */
    static final int MIN_WATCH_DAYS = 8;
    /** Bedtime further than this from the personal median counts as irregular. */
    static final int IRREGULAR_BEDTIME_MIN = 60;

    /**
     * Personal cut-offs from the whole watch history: steps quartiles, median resting heart rate, median bedtime
     * (minutes from noon), lower quartiles of deep sleep, REM sleep, night SpO2, sleep score and energy score.
     */
    record WatchThresholds(Double steps25, Double steps75, Double restingHr, Double bedtime, Double deep25,
                           Double rem25, Double spo2Low25, Double sleepScore25, Double energyScore25) {
        static WatchThresholds of(List<WearableDaily> rows) {
            double[] steps = Stats.toArray(WearableAnalyzer.values(rows, WearableDaily::getSteps));
            double[] hr = Stats.toArray(WearableAnalyzer.values(rows, WearableDaily::getRestingHeartRate));
            double[] bed = Stats.toArray(WearableAnalyzer.values(rows, WearableAnalyzer::bedtimeMinutes));
            double[] deep = Stats.toArray(WearableAnalyzer.values(rows, WearableDaily::getDeepSleepMinutes));
            double[] rem = Stats.toArray(WearableAnalyzer.values(rows, WearableDaily::getRemSleepMinutes));
            double[] spo2 = rows.stream()
                                .map(WearableDaily::getSpo2Avg)
                                .filter(java.util.Objects::nonNull)
                                .mapToDouble(Double::doubleValue)
                                .toArray();
            double[] sleepScore = Stats.toArray(WearableAnalyzer.values(rows, WearableDaily::getSleepScore));
            double[] energy = Stats.toArray(WearableAnalyzer.values(rows, WearableDaily::getEnergyScore));
            return new WatchThresholds(quantile(steps, 25), quantile(steps, 75), quantile(hr, 50), quantile(bed, 50),
                                       quantile(deep, 25), quantile(rem, 25), quantile(spo2, 25),
                                       quantile(sleepScore, 25), quantile(energy, 25));
        }

        private static Double quantile(double[] values, double p) {
            return values.length < MIN_WATCH_DAYS ? null : Stats.percentile(values, p);
        }
    }

    static void watchFeatures(Map<String, String> f, WearableDaily w, WatchThresholds t) {
        if (w == null) {
            return;
        }
        if (w.getSteps() != null && t.steps25() != null) {
            f.put("kroki (zegarek)", w.getSteps() >= t.steps75() ? "dużo (górne 25%)"
                    : w.getSteps() <= t.steps25() ? "mało (dolne 25%)" : "średnio");
        }
        if (w.getExerciseMinutes() != null) {
            f.put("ćwiczenia (zegarek)", w.getExerciseMinutes() >= 30 ? "30+ min" : w.getExerciseMinutes() > 0
                    ? "do 30 min" : "brak");
        }
        if (w.getSleepMinutes() != null && w.getSleepMinutes() > 0) {
            f.put("sen poprzedniej nocy", w.getSleepMinutes() < 360 ? "< 6 h" : w.getSleepMinutes() <= 480
                    ? "6-8 h" : "> 8 h");
        }
        if (w.getRestingHeartRate() != null && t.restingHr() != null) {
            f.put("tętno spoczynkowe", w.getRestingHeartRate() >= t.restingHr() + 5 ? "podwyższone (≥ mediana + 5)"
                    : "typowe");
        }
        Integer bedtime = WearableAnalyzer.bedtimeMinutes(w);
        if (bedtime != null && t.bedtime() != null) {
            f.put("pora zaśnięcia", Math.abs(bedtime - t.bedtime()) > IRREGULAR_BEDTIME_MIN
                    ? "nieregularna (> 1 h od mediany)" : "typowa");
        }
        if (w.getDeepSleepMinutes() != null && t.deep25() != null) {
            f.put("sen głęboki", w.getDeepSleepMinutes() <= t.deep25() ? "krótki (dolne 25%)" : "typowy");
        }
        if (w.getRemSleepMinutes() != null && t.rem25() != null) {
            f.put("sen REM", w.getRemSleepMinutes() <= t.rem25() ? "krótki (dolne 25%)" : "typowy");
        }
        if (w.getSleepScore() != null && t.sleepScore25() != null) {
            f.put("wynik snu (Samsung)", w.getSleepScore() <= t.sleepScore25() ? "niski (dolne 25%)" : "typowy");
        }
        if (w.getEnergyScore() != null && t.energyScore25() != null) {
            f.put("wynik energii (Samsung)", w.getEnergyScore() <= t.energyScore25() ? "niski (dolne 25%)" : "typowy");
        }
        if (w.getSpo2Avg() != null && t.spo2Low25() != null) {
            f.put("SpO2 w nocy", w.getSpo2Avg() <= t.spo2Low25() ? "niska (dolne 25%)" : "typowa");
        }
    }

    private static String dayText(ReportData data, List<MealEpisode> meals, long start, long end) {
        StringBuilder sb = new StringBuilder();
        meals.forEach(m -> {
            m.foods()
             .stream()
             .map(FoodPortion::name)
             .forEach(n -> sb.append(n)
                             .append(' '));
            sb.append(m.notes())
              .append(' ');
        });
        data.notes()
            .stream()
            .filter(n -> n.time()
                          .toEpochMilli() >= start - 12 * HOUR && n.time()
                                                                   .toEpochMilli() < end)
            .forEach(n -> sb.append(n.text())
                            .append(' '));
        return sb.toString()
                 .toLowerCase();
    }

    private static boolean activity(ReportData data, long start, long end) {
        return data.treatments()
                   .stream()
                   .anyMatch(t -> t.valid() && t.getDate() != null && t.getDate() >= start && t.getDate() < end
                           && (t.is("Exercise") || (t.is("Temporary Target") && t.getReason() != null
                           && t.getReason()
                               .toLowerCase()
                               .contains("activ"))));
    }

    private static Long lastEvent(ReportData data, String eventType, long before) {
        return lastMatching(data, t -> t.is(eventType), before);
    }

    private static Long lastSensorChange(ReportData data, long before) {
        return lastMatching(data, t -> t.is("Sensor Change") || t.is("Sensor Start"), before);
    }

    private static Long lastMatching(ReportData data, Function<Treatment, Boolean> match, long before) {
        Long last = null;
        for (Treatment t : data.treatments()) {
            if (t.valid() && t.getDate() != null && t.getDate() <= before && match.apply(t)) {
                last = last == null ? t.getDate() : Math.max(last, t.getDate());
            }
        }
        return last;
    }

    private static InjectionEvent lastInjection(ReportData data, long before, ZoneId zone) {
        InjectionEvent last = null;
        for (InjectionEvent e : data.injections()) {
            if (e.infusionSet() && e.date() != null && e.date()
                                                       .atZone(zone)
                                                       .toInstant()
                                                       .toEpochMilli() <= before) {
                last = e;
            }
        }
        return last;
    }

    private static double percentileOfDailyCarbs(ReportData data, long from, long to, double p) {
        List<Double> perDay = new ArrayList<>();
        for (LocalDate day = data.localDate(from); data.startOfDay(day.plusDays(1)) <= to; day = day.plusDays(1)) {
            long s = data.startOfDay(day);
            long e = data.startOfDay(day.plusDays(1));
            perDay.add(data.meals()
                           .stream()
                           .filter(m -> m.start() >= s && m.start() < e)
                           .mapToDouble(MealEpisode::totalCarbs)
                           .sum());
        }
        Double value = Stats.percentile(Stats.toArray(perDay), p);
        return value == null ? Double.NaN : value;
    }
}
