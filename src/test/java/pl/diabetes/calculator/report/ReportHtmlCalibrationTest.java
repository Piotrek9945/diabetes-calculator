package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.metrics.BolusCalibrationAnalyzer;
import pl.diabetes.calculator.report.metrics.EcarbsModelFitter;
import pl.diabetes.calculator.report.metrics.WbtCalibrationAnalyzer;
import pl.diabetes.calculator.report.metrics.WbtCalibrationAnalyzer.PeriodStats;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The WBT and meal-dose blocks of the weekly mail: verdict first, before → after, no noise from a too small fit. */
class ReportHtmlCalibrationTest {

    private static PeriodStats stats(String period, String group, int meals, double hypo, double cob, double late) {
        return new PeriodStats(period, group, meals, hypo, cob, 80.0, 40.0, late, 3.0, 5.0);
    }

    private static EcarbsModelFitter.Fit fit(int meals, boolean hypoOverride) {
        return new EcarbsModelFitter.Fit(meals, 12, 0, 1.0, meals < 12 ? "za mało danych" : "średnia", hypoOverride,
                                         List.of(new EcarbsModelFitter.Param("wbt-ecarbs.factor", 0.4, 0.477, 0.3,
                                                                             "zmniejszyć"),
                                                 new EcarbsModelFitter.Param("wbt-ecarbs.per-wbt", 0.05, -0.026, null,
                                                                             "bez zmian"),
                                                 new EcarbsModelFitter.Param("wbt-ecarbs.max-factor", 0.6, null, 0.5,
                                                                             "zmniejszyć")),
                                         List.of(new EcarbsModelFitter.Band("2-4 WBT", 1, 2.0, 0.45),
                                                 new EcarbsModelFitter.Band("ponad 4 WBT", 8, 0.45, 0.49),
                                                 new EcarbsModelFitter.Band("węglowodany > 40 g", 8, 0.75, 0.46)),
                                         "note");
    }

    private static WbtCalibrationAnalyzer.WbtCalibration wbt(EcarbsModelFitter.Fit fit) {
        return new WbtCalibrationAnalyzer.WbtCalibration(
                "wbt-ecarbs.factor: 0.4 (...)", "do 2026-12-10: 100% WBT", "2026-12-11", 40, 8,
                List.of(stats("przed zmianą", "co najmniej 1 WBT", 39, 41, 53, 19),
                        stats("przed zmianą", "1-2 WBT", 19, 47, 47, 11),
                        stats("przed zmianą", "poniżej 1 WBT", 15, 40, 33, 9),
                        stats("po zmianie", "co najmniej 1 WBT", 40, 28, 32, 24),
                        stats("po zmianie", "1-2 WBT", 14, 43, 62, 33),
                        stats("po zmianie", "poniżej 1 WBT (bez eCarbs)", 21, 29, 41, 15)),
                "zmniejszyć factor", "wbt-ecarbs.factor: 0.4 → 0.3, wbt-ecarbs.max-factor: 0.6 → 0.5",
                "40 posiłków: hipo w 6 h 27.5%", fit);
    }

    @Test
    void wbtShowsVerdictAndBeforeAfterAndHidesATooSmallFit() {
        StringBuilder h = new StringBuilder();
        ReportHtmlRenderer.wbtCalibration(h, wbt(fit(9, true)));
        String html = h.toString();

        assertThat(html).contains("Sugestia: część WBT do AAPS (posiłek 2 WBT z węglowodanami) 40% → 30%",
                                  "górny limit części WBT 60% → 50%", "Czy po zmianie z 2026-12-11 jest lepiej?",
                                  "39 → 40", "41% → ", ">28%<", "✓ lepiej",
                                  // the "below 1 WBT" rows of both periods are one row
                                  "15 → 21", "(teraz bez eCarbs)",
                                  "9 z 12 potrzebnych bloków", "nie z dopasowania")
                        .doesNotContain("Dopasowane", "Potrzebna część", "0.477", "Wychodzi z posiłków");
        // more hypos and a higher late rise
        assertThat(html).contains("✗ gorzej");
    }

    @Test
    void wbtFitWithEnoughBlocksExplainsTheValuesInPercent() {
        StringBuilder h = new StringBuilder();
        ReportHtmlRenderer.wbtCalibration(h, wbt(fit(14, true)));
        String html = h.toString();

        assertThat(html).contains("Wychodzi z posiłków", "<td style=\"" + ReportHtmlRenderer.TD + "\">48%</td>",
                                  "zmniejszyć do 30%", "tylko zmniejszenia",
                                  "Było potrzebne", "reguły dają za mało", "pasują")
                        // a band of 1 block is noise
                        .doesNotContain("2-4 WBT");
    }

    @Test
    void parseChangesTurnsKeysIntoPercent() {
        assertThat(ReportHtmlRenderer.parseChanges("wbt-ecarbs.factor: 0.4 → 0.3"))
                .singleElement()
                .satisfies(c -> assertThat(c).containsExactly("wbt-ecarbs.factor",
                                                              "część WBT do AAPS (posiłek 2 WBT z węglowodanami)",
                                                              "40%", "30%"));
        assertThat(ReportHtmlRenderer.parseChanges("wbt-ecarbs.factor: 0.3")).singleElement()
                                                                              .satisfies(c -> assertThat(c[2]).isEmpty());
        assertThat(ReportHtmlRenderer.parseChanges(null)).isEmpty();
        assertThat(ReportHtmlRenderer.parseChanges("coś innego")).isEmpty();
    }

    @Test
    void mealDoseShowsTheSuggestionFirstAndFractionsInPercent() {
        var windows = List.of(
                new BolusCalibrationAnalyzer.WindowStats("śniadanie", "meal-bolus.fraction-breakfast", 0.9, 8, 0.0,
                                                         31.0, 1.14, "bez zmian", null),
                new BolusCalibrationAnalyzer.WindowStats("obiad", "meal-bolus.fraction-lunch", 0.9, 16, 38.0, 51.0,
                                                         1.19, "zmniejszyć", 0.85));
        var activity = new BolusCalibrationAnalyzer.ActivityStats(
                List.of(new BolusCalibrationAnalyzer.StepsGroup("kroki < 1000", 47, 21.0, 38.0)), "za mało danych",
                "1 posiłków ze zmniejszoną dawką (potrzeba 5)", List.of());
        var c = new BolusCalibrationAnalyzer.BolusCalibration("dawka = WZÓR", 167, 59, windows, "nie dotyczy", null,
                                                              "od 15.12.2026 ...", activity,
                                                              List.of("meal-bolus.fraction-lunch: 0.9 → 0.85"),
                                                              List.of());
        StringBuilder h = new StringBuilder();
        ReportHtmlRenderer.bolusCalibration(h, c);
        String html = h.toString();

        assertThat(html.indexOf("Sugestia: mniejsza część dawki 90% → 85%: obiad"))
                .isGreaterThan(0)
                .isLessThan(html.indexOf("dawka = WZÓR"));
        assertThat(html).contains("167 dawek z kalkulatora w 28 dniach, 59 z nich", "zmniejszyć do 85%",
                                  "meal-bolus.fraction-lunch: 0.9 → 0.85", "za mało danych")
                        // "nie dotyczy" and the steps table without enough data are noise
                        .doesNotContain("Waga IOB", "kroki &lt; 1000", "kroki < 1000");
    }
}
