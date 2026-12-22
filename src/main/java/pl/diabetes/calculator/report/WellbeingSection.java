package pl.diabetes.calculator.report;

import pl.diabetes.calculator.model.entity.WellbeingCheckin;
import pl.diabetes.calculator.report.health.WellbeingCodes;
import pl.diabetes.calculator.report.metrics.GlucoseMetricsCalculator;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The weekly report's {@code <samopoczucie>}: the check-in of the report's week, or – when the owner fills it in
 * after the Sunday report – the newest one that ended at most {@link #FALLBACK_DAYS} days before, plus up to
 * {@link #PREVIOUS} earlier weeks for comparison.
 */
public final class WellbeingSection {

    static final int FALLBACK_DAYS = 14;
    static final int PREVIOUS = 3;
    static final String NOT_CURRENT = "poprzedni tydzień – bieżący jeszcze niewypełniony";

    private WellbeingSection() {
    }

    public static Optional<WellbeingCheckin> chosen(List<WellbeingCheckin> all, LocalDate reportDate) {
        LocalDate monday = reportDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate oldestEnd = reportDate.minusDays(FALLBACK_DAYS);
        return all.stream()
                  .filter(c -> c.getWeekStart()
                                .equals(monday) || c.getWeekStart()
                                                    .isBefore(monday) && !c.weekEnd()
                                                                           .isBefore(oldestEnd))
                  .max(Comparator.comparing(WellbeingCheckin::getWeekStart));
    }

    public static Map<String, Object> weekly(List<WellbeingCheckin> all, LocalDate reportDate) {
        Optional<WellbeingCheckin> found = chosen(all, reportDate);
        if (found.isEmpty()) {
            return Map.of("status", "nie wypełniono");
        }
        WellbeingCheckin c = found.get();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tydzien", week(c));
        if (!c.getWeekStart()
              .equals(reportDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)))) {
            m.put("uwaga", NOT_CURRENT);
        }
        m.put("who5", c.who5Score());
        m.put("who5Pytania", c.getWho5());
        m.put("stres", c.getStress());
        m.put("energia", c.getEnergy());
        m.put("jakoscSnu", c.getSleepQuality());
        m.put("obciazenieCukrzyca", c.getDiabetesBurden());
        m.put("zrodlaStresuCukrzycowego", WellbeingCodes.labels(c.getDistressSources(), WellbeingCodes.DISTRESS));
        m.put("wydarzenia", WellbeingCodes.labels(c.getTags(), WellbeingCodes.TAGS));
        m.put("gorszeDni", c.getWorseDays() == null ? List.of() : c.getWorseDays()
                                                                   .stream()
                                                                   .map(d -> d + " " + GlucoseMetricsCalculator.weekday(d))
                                                                   .toList());
        if (c.getNote() != null) {
            m.put("notatka", c.getNote());
        }
        m.put("poprzednie", all.stream()
                               .filter(p -> p.getWeekStart()
                                             .isBefore(c.getWeekStart()))
                               .sorted(Comparator.comparing(WellbeingCheckin::getWeekStart)
                                                 .reversed())
                               .limit(PREVIOUS)
                               .map(WellbeingSection::brief)
                               .toList());
        return m;
    }

    private static Map<String, Object> brief(WellbeingCheckin c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("tydzien", week(c));
        m.put("who5", c.who5Score());
        m.put("stres", c.getStress());
        m.put("energia", c.getEnergy());
        m.put("jakoscSnu", c.getSleepQuality());
        m.put("obciazenieCukrzyca", c.getDiabetesBurden());
        return m;
    }

    static String week(WellbeingCheckin c) {
        return c.getWeekStart() + " – " + c.weekEnd();
    }
}
