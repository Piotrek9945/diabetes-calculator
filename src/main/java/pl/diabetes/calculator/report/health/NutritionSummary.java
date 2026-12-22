package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.Supplement;
import pl.diabetes.calculator.model.entity.SupplementDecision;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The nutrition part of {@link HealthSummary}, computed in Java: diet pattern, the user's supplements and medications
 * with their effect on labs, what earlier reports recommended and what the user decided, things that look
 * inconsistent (turned into questions by the agent), the nutrient labs and the custom tests.
 *
 * @param lowSunSeason September–April (vitamin D)
 * @param suspicions   inconsistencies to ask the user about ({@link #suspicions})
 */
public record NutritionSummary(FoodPatternAnalyzer.FoodPatterns foodPatterns, boolean lowSunSeason,
                               List<SupplementView> supplements, List<SupplementEffectAnalyzer.Effect> effects,
                               List<RecommendationView> pastRecommendations, List<String> suspicions,
                               List<LabValueView> nutrientLabs, List<CustomRecordView> customRecords) {

    /** Lab types that show nutrient status, given with their latest value. */
    static final List<HealthRecordType> NUTRIENT_LABS = List.of(
            HealthRecordType.VITAMIN_D, HealthRecordType.FERRITIN, HealthRecordType.HEMOGLOBIN, HealthRecordType.MCV,
            HealthRecordType.VITAMIN_B12, HealthRecordType.FOLATE, HealthRecordType.MAGNESIUM,
            HealthRecordType.POTASSIUM, HealthRecordType.OMEGA3_INDEX, HealthRecordType.TSH, HealthRecordType.ANTI_TPO,
            HealthRecordType.ANTI_TTG);
    /** Custom tests of the last this many months are listed. */
    static final int CUSTOM_MONTHS = 24;
    /** A dose this many times off the recommendation is asked about. */
    static final double DOSE_RATIO = 2.0;
    /** A supplement taken this long without a checking lab in the last year is flagged for review. */
    static final int REVIEW_MONTHS = 12;

    /** @param nutrient the matched nutrient ({@link SupplementSafety#NUTRIENTS}), null when unknown */
    public record SupplementView(String kind, String name, Double dose, String unit, String routine, String since,
                                 String until, boolean active, long monthsTaken, String source, String nutrient,
                                 String note) {
    }

    /** @param decision TAKING / DECLINED / LATER, null when the user has not decided */
    /** @param blockedReason why the code held the dose back (null = not blocked); the dose is then not advice */
    public record RecommendationView(String reportTo, String name, String nutrient, String status, double dailyAmount,
                                     String amountUnit, String decision, String reason, String blockedReason) {
    }

    public record LabValueView(String type, String label, Double value, String unit, String date, String qualifier) {
    }

    public record CustomRecordView(String name, Double value, String textValue, String unit, String date,
                                   String note) {
    }

    public static NutritionSummary analyze(HealthData data) {
        LocalDate today = data.today();
        LocalDate to = data.period()
                           .to();
        LocalDate from = data.report()
                             .historyStart()
                             .atZone(data.report()
                                         .zone())
                             .toLocalDate();
        FoodPatternAnalyzer.FoodPatterns patterns = FoodPatternAnalyzer.analyze(data.report()
                                                                                    .meals(), data.report()
                                                                                                  .zone(), from, to);
        List<Supplement> supplements = data.supplements();
        List<SupplementView> views = supplements.stream()
                                                .sorted(Comparator.comparing(SupplementEffectAnalyzer::activeNow)
                                                                  .reversed()
                                                                  .thenComparing(Supplement::getSince,
                                                                                 Comparator.nullsLast(
                                                                                         Comparator.reverseOrder())))
                                                .map(s -> view(s, today))
                                                .toList();
        List<SupplementEffectAnalyzer.Effect> effects = SupplementEffectAnalyzer.analyze(supplements, data.records(),
                                                                                         today);
        List<RecommendationView> past = new ArrayList<>();
        List<PastRecommendation> recommendations = new ArrayList<>();
        for (MonthlyHealthReport r : data.previousMonthly()) {
            for (PastRecommendation p : PastRecommendation.of(r)) {
                recommendations.add(p);
                SupplementDecision d = decision(data.decisions(), p).orElse(null);
                past.add(new RecommendationView(p.reportTo(), p.name(), p.nutrient(), p.status(), p.dailyAmount(),
                                                p.amountUnit(), d == null ? null : d.getDecision(),
                                                d == null ? null : d.getReason(), p.blockedReason()));
            }
        }
        return new NutritionSummary(patterns, SupplementSafety.lowSunSeason(today), views, effects, past,
                                    suspicions(supplements, recommendations, data.decisions(), effects,
                                               data.records(), today),
                                    nutrientLabs(data.records()), customRecords(data.records(), today));
    }

    static SupplementView view(Supplement s, LocalDate today) {
        return new SupplementView(s.getKind(), s.getName(), s.getDose(), s.getUnit(), s.getRoutine(),
                                  s.getSince() == null ? null : s.getSince()
                                                                 .toString(),
                                  s.getUntil() == null ? null : s.getUntil()
                                                                 .toString(),
                                  SupplementEffectAnalyzer.activeNow(s), s.monthsTaken(today), s.getSource(),
                                  SupplementSafety.forName(s.getName())
                                                  .map(SupplementSafety.Nutrient::code)
                                                  .orElse(null), s.getNote());
    }

    static Optional<SupplementDecision> decision(List<SupplementDecision> decisions, PastRecommendation p) {
        return decisions.stream()
                        .filter(d -> Objects.equals(d.getReportId(), p.reportId()) && d.getRecommendationName() != null
                                && d.getRecommendationName()
                                    .equalsIgnoreCase(p.name()))
                        .max(Comparator.comparing(SupplementDecision::getDate,
                                                  Comparator.nullsFirst(Comparator.naturalOrder())));
    }

    /**
     * Things that do not add up, for the agent to ask about (at most a few questions): a recommendation without a
     * decision, "taking" without an active supplement, a dose far from the recommended one, no effect after months,
     * a long supplement without a recent check, a lab jump without a logged supplement, a declined recommendation.
     */
    static List<String> suspicions(List<Supplement> supplements, List<PastRecommendation> recommendations,
                                   List<SupplementDecision> decisions, List<SupplementEffectAnalyzer.Effect> effects,
                                   List<HealthRecord> records, LocalDate today) {
        List<String> result = new ArrayList<>();
        List<Supplement> active = supplements.stream()
                                             .filter(SupplementEffectAnalyzer::activeNow)
                                             .toList();
        for (PastRecommendation p : recommendations) {
            if (!p.isStart()) {
                continue;
            }
            Optional<SupplementDecision> d = decision(decisions, p);
            Optional<Supplement> taken = active.stream()
                                               .filter(s -> sameNutrient(s, p))
                                               .findFirst();
            if (d.isEmpty() && taken.isEmpty()) {
                result.add("Zalecenie \"%s\" z przeglądu do %s nie ma decyzji i nie ma go na liście \"Suplementy i "
                                   .formatted(p.name(), p.reportTo())
                                   + "leki\": nie zaczęte, zapomniane czy brane bez wpisu?");
            } else if (d.isPresent() && "TAKING".equals(d.get()
                                                         .getDecision()) && taken.isEmpty()) {
                result.add("\"%s\" oznaczone jako brane, ale na liście nie ma aktywnego suplementu z tym składnikiem: "
                                   .formatted(p.name()) + "odstawione bez wpisu?");
            } else if (d.isPresent() && "DECLINED".equals(d.get()
                                                           .getDecision())) {
                String reason = d.get()
                                 .getReason();
                result.add("\"%s\" odrzucone przez użytkownika%s. Nie powtarzaj zalecenia bez nowych danych."
                                   .formatted(p.name(), reason == null || reason.isBlank() ? " (bez powodu – zapytaj raz "
                                           + "dlaczego)" : ": " + reason));
            }
            taken.ifPresent(s -> doseMismatch(s, p).ifPresent(result::add));
        }
        for (SupplementEffectAnalyzer.Effect e : effects) {
            if (!e.active()) {
                continue;
            }
            if (e.monthsTaken() >= 3 && SupplementEffectAnalyzer.NO_CHECK.equals(e.verdict())) {
                result.add("%s brany od %d mies. bez badania kontrolnego (%s): czy brany regularnie? Sprawdzić przy "
                                   .formatted(e.nutrient(), e.monthsTaken(), e.lab()) + "najbliższej wizycie.");
            }
            if (e.monthsTaken() >= 3 && (SupplementEffectAnalyzer.SAME.equals(e.verdict())
                    || SupplementEffectAnalyzer.WORSE.equals(e.verdict()))) {
                result.add("%s brany od %d mies., a %s: %s (%s%%). Czy brany codziennie, z posiłkiem z tłuszczem, w "
                                   .formatted(e.nutrient(), e.monthsTaken(), e.lab(), e.verdict(), e.changePct())
                                   + "tej dawce?");
            }
            boolean recentLab = e.labsAfter()
                                 .stream()
                                 .anyMatch(l -> !LocalDate.parse(l.date())
                                                         .isBefore(today.minusMonths(REVIEW_MONTHS)));
            if (e.monthsTaken() >= REVIEW_MONTHS && e.lab() != null && !recentLab) {
                result.add("%s brany od %d mies. bez badania w ostatnim roku: czy nadal potrzebny?"
                                   .formatted(e.nutrient(), e.monthsTaken()));
            }
        }
        result.addAll(unexplainedJumps(supplements, records));
        return result;
    }

    private static boolean sameNutrient(Supplement s, PastRecommendation p) {
        String n = SupplementEffectAnalyzer.nutrientKey(s);
        return n.equalsIgnoreCase(p.nutrient()) || s.getName()
                                                    .equalsIgnoreCase(p.name());
    }

    private static Optional<String> doseMismatch(Supplement s, PastRecommendation p) {
        Optional<SupplementSafety.Nutrient> n = SupplementSafety.byCode(p.nutrient());
        if (n.isEmpty() || p.dailyAmount() <= 0 || s.getDose() == null) {
            return Optional.empty();
        }
        Double taken = SupplementSafety.toNutrientUnit(n.get(), s.getDose(), s.getUnit());
        Double advised = SupplementSafety.toNutrientUnit(n.get(), p.dailyAmount(), p.amountUnit());
        if (taken == null || advised == null || advised == 0) {
            return Optional.empty();
        }
        double ratio = taken / advised;
        if (ratio > DOSE_RATIO || ratio < 1 / DOSE_RATIO) {
            return Optional.of("%s: brana dawka %s %s, zalecana %s %s – celowo inna?".formatted(
                    s.getName(), SupplementSafety.fmt(s.getDose()), s.getUnit(), SupplementSafety.fmt(p.dailyAmount()),
                    p.amountUnit()));
        }
        return Optional.empty();
    }

    /** A nutrient lab that rose by half or more without a logged supplement of that nutrient in between. */
    static List<String> unexplainedJumps(List<Supplement> supplements, List<HealthRecord> records) {
        List<String> result = new ArrayList<>();
        for (SupplementSafety.Nutrient n : SupplementSafety.NUTRIENT_LIST) {
            if (n.labs()
                 .isEmpty() || n.code()
                                .equals("jod")) {
                continue;
            }
            HealthRecordType type = HealthRecordType.valueOf(n.labs()
                                                              .get(0));
            List<HealthRecord> values = records.stream()
                                               .filter(r -> r.getType() == type && r.getValue() != null
                                                       && r.getDate() != null)
                                               .sorted(Comparator.comparing(HealthRecord::getDate))
                                               .toList();
            for (int i = 1; i < values.size(); i++) {
                HealthRecord a = values.get(i - 1);
                HealthRecord b = values.get(i);
                if (a.getValue() <= 0 || b.getValue() < a.getValue() * 1.5) {
                    continue;
                }
                boolean logged = supplements.stream()
                                            .anyMatch(s -> SupplementEffectAnalyzer.nutrientKey(s)
                                                                                   .equals(n.code())
                                                    && s.getSince() != null && !s.getSince()
                                                                                 .isAfter(b.getDate())
                                                    && (s.getUntil() == null || !s.getUntil()
                                                                                  .isBefore(a.getDate())));
                if (!logged) {
                    result.add("%s wzrosła z %s do %s (%s → %s) bez wpisanego suplementu: brany bez wpisu?".formatted(
                            type.getLabel(), SupplementSafety.fmt(a.getValue()), SupplementSafety.fmt(b.getValue()),
                            a.getDate(), b.getDate()));
                }
            }
        }
        return result;
    }

    static List<LabValueView> nutrientLabs(List<HealthRecord> records) {
        List<LabValueView> result = new ArrayList<>();
        for (HealthRecordType t : NUTRIENT_LABS) {
            records.stream()
                   .filter(r -> r.getType() == t && r.getDate() != null)
                   .max(Comparator.comparing(HealthRecord::getDate))
                   .ifPresentOrElse(r -> result.add(new LabValueView(t.name(), t.getLabel(), r.getValue(),
                                                                     r.getUnit(), r.getDate()
                                                                                   .toString(),
                                                                     r.getQualifier())),
                                    () -> result.add(new LabValueView(t.name(), t.getLabel(), null, t.getDefaultUnit(),
                                                                      "brak", null)));
        }
        return result;
    }

    static List<CustomRecordView> customRecords(List<HealthRecord> records, LocalDate today) {
        LocalDate from = today.minusMonths(CUSTOM_MONTHS);
        return records.stream()
                      .filter(r -> r.getType() == HealthRecordType.CUSTOM && r.getDate() != null
                              && !r.getDate()
                                   .isBefore(from))
                      .sorted(Comparator.comparing(HealthRecord::getDate)
                                        .reversed())
                      // a bound (">90") goes to textValue so the AI does not read the bound as the exact result
                      .map(r -> new CustomRecordView(r.displayLabel(), r.getValue(),
                                                     r.getTextValue() != null || r.getQualifier() == null
                                                             ? r.getTextValue() : r.valueText(), r.getUnit(),
                                                     r.getDate()
                                                      .toString(), r.getNote()))
                      .toList();
    }
}
