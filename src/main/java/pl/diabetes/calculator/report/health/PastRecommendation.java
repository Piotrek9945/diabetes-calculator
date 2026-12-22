package pl.diabetes.calculator.report.health;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A supplement item of an earlier monthly report ({@code nutrition.supplementation}), read back from its stored
 * answer so later reports and the web page know what was recommended.
 *
 * @param reportTo last day of the report's period
 */
public record PastRecommendation(UUID reportId, String reportTo, String name, String nutrient, String status,
                                 double dailyAmount, String amountUnit, String form, String productExamples,
                                 String routine, String duration, String whyImportant, String labToConfirm,
                                 String blockedReason) {

    /** The dose was held back by {@link SupplementValidator} (over the UL, iron without ferritin, potassium). */
    public boolean blocked() {
        return blockedReason != null;
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    /** True for a new supplement to start now (not a verdict on one taken, not "after a test", not blocked). */
    public boolean isStart() {
        return "zacznij teraz".equals(status) && !blocked();
    }

    /** The report's supplement items; empty for reports without the nutrition part or with broken JSON. */
    public static List<PastRecommendation> of(MonthlyHealthReport report) {
        List<PastRecommendation> result = new ArrayList<>();
        if (report == null || report.getAnalysisJson() == null) {
            return result;
        }
        try {
            JsonNode items = MAPPER.readTree(report.getAnalysisJson())
                                   .path("nutrition")
                                   .path("supplementation");
            for (JsonNode i : items) {
                String name = i.path("name")
                               .asText("")
                               .trim();
                if (name.isEmpty()) {
                    continue;
                }
                result.add(new PastRecommendation(report.getId(), report.getPeriodTo() == null ? null
                        : report.getPeriodTo()
                                .toString(), name, i.path("nutrient")
                                                    .asText(""), i.path("status")
                                                                  .asText(""), i.path("dailyAmount")
                                                                                .asDouble(0),
                                                  i.path("amountUnit")
                                                   .asText(""), i.path("form")
                                                                 .asText(""), i.path("productExamples")
                                                                               .asText(""),
                                                  i.path("routine")
                                                   .asText(""), i.path("duration")
                                                                 .asText(""), i.path("whyImportant")
                                                                               .asText(""),
                                                  i.path("labToConfirm")
                                                   .asText(""), i.path("blocked")
                                                                 .asBoolean(false) ? i.path("blockedReason")
                                                                                      .asText("wstrzymane") : null));
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }

    /** Catalog codes of the report's {@code nutrition.testsToDo} with their reasons; empty when none or broken. */
    public static List<String[]> testsToDo(MonthlyHealthReport report) {
        List<String[]> result = new ArrayList<>();
        if (report == null || report.getAnalysisJson() == null) {
            return result;
        }
        try {
            for (JsonNode t : MAPPER.readTree(report.getAnalysisJson())
                                    .path("nutrition")
                                    .path("testsToDo")) {
                String type = t.path("type")
                               .asText("")
                               .trim()
                               .toUpperCase();
                if (!type.isEmpty()) {
                    result.add(new String[]{type, t.path("reason")
                                                   .asText("")
                                                   .trim()});
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        return result;
    }
}
