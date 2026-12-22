package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class HypoTreatmentTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 10);

    @Test
    void foodEatenDuringALowIsAHypoTreatmentNotAMeal() {
        ReportFixture f = new ReportFixture(LocalDate.of(2026, 12, 12), 10);
        long low = f.at(DAY, 3, 40);
        long dinner = f.at(DAY, 19, 0);
        f.glucose(t -> t >= low - 20 * 60_000L && t <= low + 5 * 60_000L ? 62 : 120)
         .carbs(low, 20, "• 1 szt jabłko")
         .carbs(dinner, 50, "• 2 kromki chleb")
         .bolus(dinner, 5);
        ReportData data = f.build();

        MealImpactAnalyzer.MealAnalysis a = MealImpactAnalyzer.analyze(data, data.historyStartMillis(),
                                                                       data.endMillis());

        assertThat(a.hypoTreatments()).singleElement()
                                      .satisfies(t -> {
                                          assertThat(t.carbs()).isEqualTo(20.0);
                                          assertThat(t.lowestBg()).isEqualTo(62);
                                          assertThat(t.time()).isEqualTo("2026-12-10 03:40");
                                      });
        assertThat(a.outcomes()).singleElement()
                                .satisfies(m -> assertThat(m.carbs()).isEqualTo(50.0));
    }
}
