package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.service.SnackSignalService;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Watch snack signals in the weekly report (docs §8.12). */
class SnackSignalAnalyzerTest {

    private static final LocalDate LAST = LocalDate.of(2026, 12, 31);
    private static final long HOUR = ReportFixture.HOUR;

    private static ReportFixture fixture() {
        return new ReportFixture(LAST, 28);
    }

    private static long at(ReportFixture f, int daysBack, int hour) {
        return f.at(LAST.minusDays(daysBack), hour, 0);
    }

    private static MealOutcome outcome(long start, Double ratio) {
        return new MealOutcome(start, "t", "obiad", 10, 0, List.of("x"), "kalkulator", null, null, 120, 30, 40, 100,
                               110, 0, false, false, 0.0, 0.5, null, true, true, 1, true, 10.0, ratio, 1.0, 0.0, 0,
                               false, null, null);
    }

    @Test
    void noSignalsMeansTooLittleData() {
        ReportData data = fixture().glucose(t -> 120).build();

        SnackSignalAnalyzer.SnackSignals s = SnackSignalAnalyzer.analyze(data, List.of(), 0.5);

        assertThat(s.count()).isZero();
        assertThat(s.hypoPct()).isNull();
        assertThat(s.suggestions()).containsExactly("za mało danych");
    }

    @Test
    void countsSignalsBySizeAndHyposWithin4h() {
        ReportFixture f = fixture();
        long low = at(f, 3, 12) + 2 * HOUR;
        f.glucose(t -> t >= low && t < low + 20 * ReportFixture.MIN ? 65 : 120)
         .carbs(at(f, 5, 12), 10, SnackSignalService.name(10, null))
         .carbs(at(f, 4, 12), 10, SnackSignalService.name(10, 2))
         .carbs(at(f, 3, 12), 5, SnackSignalService.name(5, null))
         .carbs(at(f, 2, 12), 40, "150 g pizza");

        SnackSignalAnalyzer.SnackSignals s = SnackSignalAnalyzer.analyze(f.build(), List.of(), 0.5);

        assertThat(s.count()).isEqualTo(3);
        assertThat(s.bySize()).isEqualTo(Map.of(5, 1, 10, 2));
        assertThat(s.hypo4h()).isEqualTo(1);
        assertThat(s.hypoPct()).isEqualTo(33.3);
    }

    @Test
    void tooManyHyposLowerTheGrams() {
        ReportFixture f = fixture();
        List<Long> lows = new ArrayList<>();
        for (int d = 1; d <= 10; d++) {
            f.carbs(at(f, d, 12), 10, SnackSignalService.name(10, null));
            if (d <= 2) {
                lows.add(at(f, d, 14));
            }
        }
        f.glucose(t -> lows.stream()
                           .anyMatch(l -> t >= l && t < l + 15 * ReportFixture.MIN) ? 60 : 120);

        SnackSignalAnalyzer.SnackSignals s = SnackSignalAnalyzer.analyze(f.build(), List.of(), 0.5);

        assertThat(s.suggestions()).hasSize(1);
        assertThat(s.suggestions()
                    .get(0)).startsWith("obniżyć gramy sygnałów o 5 g: hipo w 4 h po 20%");
    }

    @Test
    void signalDominatedBlocksWithHighRatioRaiseTheGrams() {
        ReportFixture f = fixture().glucose(t -> 120);
        List<MealOutcome> outcomes = new ArrayList<>();
        for (int d = 1; d <= 5; d++) {
            f.carbs(at(f, d, 12), 10, SnackSignalService.name(10, null));
            outcomes.add(outcome(at(f, d, 12), 1.6));
        }
        // a block led by a real meal does not count
        f.carbs(at(f, 6, 12), 5, SnackSignalService.name(5, null))
         .carbs(at(f, 6, 13), 60, "pizza");
        outcomes.add(outcome(at(f, 6, 12), 0.5));

        SnackSignalAnalyzer.SnackSignals s = SnackSignalAnalyzer.analyze(f.build(), outcomes, 0.5);

        assertThat(s.dominatedBlocks()).isEqualTo(5);
        assertThat(s.medianRatio()).isEqualTo(1.6);
        assertThat(s.suggestions()
                    .get(0)).startsWith("podnieść gramy sygnałów o 5 g");
    }

    @Test
    void eatenShareIsProposedFromTenBlocks() {
        List<Double> ratios = List.of(0.7, 0.7, 0.7, 0.9, 1.0, 1.1, 1.2, 1.4, 1.6, 2.0);

        assertThat(SnackSignalAnalyzer.suggestedShare(ratios, 0.5)).isEqualTo(0.7);
        assertThat(SnackSignalAnalyzer.suggestedShare(ratios, 0.7)).isNull();
        assertThat(SnackSignalAnalyzer.suggestedShare(ratios.subList(0, 9), 0.5)).isNull();
        assertThat(SnackSignalAnalyzer.suggestedShare(java.util.Collections.nCopies(10, 0.1), 0.5)).isEqualTo(0.3);
        assertThat(SnackSignalAnalyzer.suggestedShare(java.util.Collections.nCopies(10, 1.5), 0.5)).isEqualTo(0.8);
    }
}
