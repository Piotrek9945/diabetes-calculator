package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.Supplement;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Did a supplement work? For each nutrient the user takes (or took), all periods together: how long, which doses,
 * and the checking lab before the start and at least {@link #MIN_WEEKS} weeks after it. The verdict is computed here,
 * the agent only interprets it (e.g. lower the dose, stop).
 */
public final class SupplementEffectAnalyzer {

    /** A lab result counts as "after" this many weeks from the start (vitamin D, ferritin need ~2-3 months). */
    static final int MIN_WEEKS = 8;
    /** Change of at least this many percent counts as better or worse. */
    static final double CHANGE_PCT = 10;

    public static final String BETTER = "poprawa";
    public static final String SAME = "bez zmian";
    public static final String WORSE = "pogorszenie";
    public static final String NO_CHECK = "brak badania kontrolnego";
    public static final String TOO_EARLY = "za wcześnie";
    public static final String NO_BASELINE = "brak badania przed";
    public static final String NO_LAB = "brak badania dla tego składnika";

    private SupplementEffectAnalyzer() {
    }

    /**
     * @param monthsTaken total months of all periods
     * @param doses       "2000 IU, 2026-01-05 – 2026-04-30" per period, oldest first
     * @param lab         the checking lab type, null when the nutrient has none
     * @param labsAfter   results at least {@link #MIN_WEEKS} weeks after the first start, oldest first
     * @param changePct   last "after" vs before, in percent; null without both
     */
    public record Effect(String nutrient, List<String> names, String since, String until, boolean active,
                         long monthsTaken, List<String> doses, String lab, LabPoint labBefore,
                         List<LabPoint> labsAfter, Integer changePct, String verdict) {
    }

    public record LabPoint(String date, Double value, String unit) {
    }

    public static List<Effect> analyze(List<Supplement> supplements, List<HealthRecord> records, LocalDate today) {
        Map<String, List<Supplement>> byNutrient = new LinkedHashMap<>();
        supplements.stream()
                   .filter(s -> s.getSince() != null && s.getName() != null)
                   .filter(s -> !Supplement.MEDICATION.equals(s.getKind()))
                   .sorted(Comparator.comparing(Supplement::getSince))
                   .forEach(s -> byNutrient.computeIfAbsent(nutrientKey(s), k -> new ArrayList<>())
                                           .add(s));
        List<Effect> result = new ArrayList<>();
        byNutrient.forEach((nutrient, periods) -> result.add(effect(nutrient, periods, records, today)));
        return result;
    }

    static String nutrientKey(Supplement s) {
        return SupplementSafety.forName(s.getName())
                               .map(SupplementSafety.Nutrient::code)
                               .orElse(s.getName()
                                        .trim());
    }

    private static Effect effect(String nutrient, List<Supplement> periods, List<HealthRecord> records,
                                 LocalDate today) {
        LocalDate since = periods.get(0)
                                 .getSince();
        boolean active = periods.stream()
                                .anyMatch(SupplementEffectAnalyzer::activeNow);
        LocalDate until = active ? null : periods.stream()
                                                 .map(Supplement::getUntil)
                                                 .filter(java.util.Objects::nonNull)
                                                 .max(LocalDate::compareTo)
                                                 .orElse(null);
        long months = periods.stream()
                             .mapToLong(s -> s.monthsTaken(today))
                             .sum();
        List<String> doses = periods.stream()
                                    .map(s -> "%s %s, %s – %s".formatted(s.getDose() == null ? "?" : fmt(s.getDose()),
                                                                          s.getUnit() == null ? "" : s.getUnit(),
                                                                          s.getSince(),
                                                                          s.getUntil() == null ? "teraz"
                                                                                  : s.getUntil()))
                                    .toList();
        List<String> names = periods.stream()
                                    .map(Supplement::getName)
                                    .distinct()
                                    .toList();
        Optional<HealthRecordType> lab = SupplementSafety.byCode(nutrient)
                                                         .flatMap(n -> n.labs()
                                                                        .stream()
                                                                        .findFirst())
                                                         .map(HealthRecordType::valueOf);
        if (lab.isEmpty()) {
            return new Effect(nutrient, names, since.toString(), str(until), active, months, doses, null, null,
                              List.of(), null, NO_LAB);
        }
        HealthRecordType type = lab.get();
        List<HealthRecord> ofType = records.stream()
                                           .filter(r -> r.getType() == type && r.getDate() != null
                                                   && r.getValue() != null)
                                           .sorted(Comparator.comparing(HealthRecord::getDate))
                                           .toList();
        HealthRecord before = ofType.stream()
                                    .filter(r -> !r.getDate()
                                                   .isAfter(since))
                                    .reduce((a, b) -> b)
                                    .orElse(null);
        LocalDate afterFrom = since.plusWeeks(MIN_WEEKS);
        List<HealthRecord> after = ofType.stream()
                                         .filter(r -> !r.getDate()
                                                        .isBefore(afterFrom))
                                         .toList();
        Integer change = null;
        String verdict;
        if (after.isEmpty()) {
            verdict = afterFrom.isAfter(today) ? TOO_EARLY : NO_CHECK;
        } else if (before == null) {
            verdict = NO_BASELINE;
        } else {
            double last = after.get(after.size() - 1)
                               .getValue();
            change = before.getValue() == 0 ? null
                    : (int) Math.round(100.0 * (last - before.getValue()) / before.getValue());
            boolean higherIsBetter = type != HealthRecordType.TSH && type != HealthRecordType.TG;
            if (change == null || Math.abs(change) < CHANGE_PCT) {
                verdict = SAME;
            } else if (type == HealthRecordType.TSH) {
                verdict = "zmiana";
            } else {
                verdict = (change > 0) == higherIsBetter ? BETTER : WORSE;
            }
        }
        return new Effect(nutrient, names, since.toString(), str(until), active, months, doses, type.name(),
                          before == null ? null : point(before), after.stream()
                                                                      .map(SupplementEffectAnalyzer::point)
                                                                      .toList(), change, verdict);
    }

    public static boolean activeNow(Supplement s) {
        return s.isActive() && s.getUntil() == null;
    }

    private static LabPoint point(HealthRecord r) {
        return new LabPoint(r.getDate()
                             .toString(), r.getValue(), r.getUnit());
    }

    private static String str(LocalDate d) {
        return d == null ? null : d.toString();
    }

    static String fmt(double v) {
        return SupplementSafety.fmt(v);
    }
}
