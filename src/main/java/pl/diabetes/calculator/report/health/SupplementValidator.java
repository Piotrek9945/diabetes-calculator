package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.HealthRecordType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Checks the agent's supplement advice against {@link SupplementSafety} after the answer: the daily dose plus what the
 * user already takes must stay under the upper limit, iron needs a recent ferritin, potassium is never advised.
 * Nothing is removed; a blocked item is shown without its dose and with the warning.
 */
public final class SupplementValidator {

    /** Ferritin older than this does not count for iron advice. */
    static final int FERRITIN_MONTHS = 12;
    static final List<String> NEW_DOSE = List.of("zacznij teraz", "zwiększ", "kontynuuj", "zmniejsz");

    private SupplementValidator() {
    }

    /**
     * Marks the blocked items of a stored answer: each {@code nutrition.supplementation} item with a dose-blocking
     * warning gets {@code "blocked": true} and {@code "blockedReason"}, so later reports and the web page do not show
     * the dose as a recommendation. Returns the JSON unchanged when nothing is blocked or it cannot be read.
     */
    public static String markBlocked(String json, HealthAnalysis.Nutrition nutrition, NutritionSummary summary,
                                     LocalDate today) {
        if (json == null) {
            return null;
        }
        java.util.Map<String, String> blocked = new java.util.LinkedHashMap<>();
        for (Warning w : validate(nutrition, summary, today)) {
            if (w.blockDose()) {
                blocked.merge(w.item(), w.message(), (a, b) -> a + "; " + b);
            }
        }
        if (blocked.isEmpty()) {
            return json;
        }
        try {
            var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
            var root = mapper.readTree(json);
            for (var item : root.path("nutrition")
                                .path("supplementation")) {
                String reason = blocked.get(item.path("name")
                                                .asText(""));
                if (reason != null && item instanceof com.fasterxml.jackson.databind.node.ObjectNode o) {
                    o.put("blocked", true);
                    o.put("blockedReason", reason);
                }
            }
            return mapper.writeValueAsString(root);
        } catch (Exception e) {
            return json;
        }
    }

    /** @param blockDose the dose must not be shown */
    public record Warning(String item, String message, boolean blockDose) {
    }

    public static List<Warning> validate(HealthAnalysis.Nutrition nutrition, NutritionSummary summary,
                                         LocalDate today) {
        List<Warning> result = new ArrayList<>();
        if (nutrition == null || nutrition.supplementation() == null) {
            return result;
        }
        for (HealthAnalysis.SupplementAdvice a : nutrition.supplementation()) {
            if (a == null || a.name() == null) {
                continue;
            }
            String item = a.name();
            SupplementSafety.Nutrient n = SupplementSafety.byCode(a.nutrient())
                                                          .or(() -> SupplementSafety.forName(a.name()))
                                                          .orElse(null);
            boolean gives = NEW_DOSE.contains(a.status());
            if (n != null && n.noSupplement() && gives) {
                result.add(new Warning(item, n.label() + ": nie suplementować bez lekarza – " + n.note(), true));
                continue;
            }
            if (n != null && n.blockWithoutLab() && gives && !recentLab(summary, n.labs()
                                                                               .get(0), today)) {
                result.add(new Warning(item, n.label() + " bez aktualnego wyniku " + n.labs()
                                                                                    .get(0)
                        + " (ostatnie " + FERRITIN_MONTHS + " mies.) – najpierw badanie", true));
                continue;
            }
            if (n != null && gives && n.upperLimit() != null && a.dailyAmount() > 0) {
                Double dose = SupplementSafety.toNutrientUnit(n, a.dailyAmount(), a.amountUnit());
                if (dose == null) {
                    result.add(new Warning(item, "jednostka %s nie pasuje do %s (%s)".formatted(a.amountUnit(),
                                                                                               n.label(), n.unit()),
                                           false));
                } else {
                    double other = otherDoses(summary, n, a.name(), "zacznij teraz".equals(a.status()));
                    double total = dose + other;
                    if (total > n.upperLimit() + 1e-9) {
                        result.add(new Warning(item, "%s %s %s%s przekracza górny bezpieczny poziom (UL %s %s, %s)"
                                .formatted(n.label(), SupplementSafety.fmt(round(total)), n.unit(),
                                           other > 0 ? " razem z innymi suplementami" : "",
                                           SupplementSafety.fmt(n.upperLimit()), n.unit(), n.source()), true));
                    }
                }
            }
            if ("zacznij teraz".equals(a.status()) && a.dailyAmount() <= 0) {
                result.add(new Warning(item, "brak dawki dziennej", false));
            }
            if (blank(a.whyImportant()) || blank(a.evidence()) || blank(a.whyThisProduct())
                    || blank(a.whyThisDosing())) {
                result.add(new Warning(item, "brak pełnego uzasadnienia (dlaczego ważne / skąd wniosek / dlaczego "
                        + "ten produkt / dlaczego ta dawka)", false));
            }
        }
        return result;
    }

    /**
     * Daily amount of the nutrient from the user's other active supplements (not the one being advised). For a
     * verdict on a supplement already taken ({@code newOne} false) its single-nutrient products are replaced by the
     * advice, so they do not count.
     */
    static double otherDoses(NutritionSummary summary, SupplementSafety.Nutrient n, String advisedName,
                             boolean newOne) {
        double sum = 0;
        if (summary == null) {
            return 0;
        }
        for (NutritionSummary.SupplementView s : summary.supplements()) {
            if (!s.active() || s.dose() == null || s.name() == null || s.name()
                                                                         .equalsIgnoreCase(advisedName)) {
                continue;
            }
            if (SupplementSafety.allForName(s.name())
                                .stream()
                                .noneMatch(x -> x.code()
                                                 .equals(n.code()))) {
                continue;
            }
            // the advice for a supplement already taken replaces it: "witamina D3" advice vs "Vigantoletten D3"
            if (!newOne && SupplementSafety.allForName(s.name())
                                           .size() == 1) {
                continue;
            }
            Double d = SupplementSafety.toNutrientUnit(n, s.dose(), s.unit());
            if (d != null) {
                sum += d;
            }
        }
        return sum;
    }

    private static boolean recentLab(NutritionSummary summary, String type, LocalDate today) {
        if (summary == null) {
            return false;
        }
        return summary.nutrientLabs()
                      .stream()
                      .filter(l -> l.type()
                                    .equals(type) && l.value() != null && !"brak".equals(l.date()))
                      .anyMatch(l -> !LocalDate.parse(l.date())
                                               .isBefore(today.minusMonths(FERRITIN_MONTHS)));
    }

    /** Lab type label for messages. */
    static String label(String type) {
        try {
            return HealthRecordType.valueOf(type)
                                   .getLabel();
        } catch (RuntimeException e) {
            return type;
        }
    }

    private static double round(double v) {
        return Math.round(v * 10) / 10.0;
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
