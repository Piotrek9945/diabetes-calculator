package pl.diabetes.calculator.report;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Where the monthly agent may read the source code of this calculator ({@code report.calculator-source-url}, a public
 * GitHub repository). The raw links are listed because web fetch opens only addresses present in the conversation.
 */
public final class CalculatorSources {

    private static final String MAIN = "src/main/java/pl/diabetes/calculator/";

    /** Files worth reading, relative to the repository root; a test checks that each exists. */
    static final List<String> FILES = List.of(
            MAIN + "bolus/BolusCalculator.java",
            MAIN + "bolus/MealBolusService.java",
            MAIN + "bolus/BolusContextService.java",
            MAIN + "bolus/InsulinBalance.java",
            MAIN + "bolus/InsulinCurve.java",
            MAIN + "bolus/BolusOfferService.java",
            MAIN + "bolus/MealFollowUpRule.java",
            MAIN + "scheduler/MealFollowUp.java",
            MAIN + "scheduler/MealBolusReminder.java",
            MAIN + "equivalent/calculator/CarbCalculator.java",
            MAIN + "equivalent/calculator/ProteinFatEquivalentCalculator.java",
            MAIN + "equivalent/calculator/ExtendedCarbsPlanner.java",
            "src/main/resources/application.yml",
            "docs/arc42/08-crosscutting-concepts.md");

    private CalculatorSources() {
    }

    /** The repository and the raw links of the key files; null when no repository is configured. */
    public static Map<String, Object> describe(String repositoryUrl) {
        if (repositoryUrl == null || repositoryUrl.isBlank()) {
            return null;
        }
        String raw = repositoryUrl.replace("https://github.com/", "https://raw.githubusercontent.com/") + "/master/";
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("repozytorium", repositoryUrl);
        m.put("pliki", FILES.stream()
                            .map(f -> raw + f)
                            .toList());
        return m;
    }
}
