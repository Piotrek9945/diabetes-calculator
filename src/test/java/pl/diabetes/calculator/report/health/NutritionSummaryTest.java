package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.Supplement;
import pl.diabetes.calculator.model.entity.SupplementDecision;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.diabetes.calculator.report.health.SupplementEffectAnalyzerTest.lab;
import static pl.diabetes.calculator.report.health.SupplementEffectAnalyzerTest.supplement;

class NutritionSummaryTest {

    static final LocalDate TODAY = LocalDate.of(2026, 12, 7);
    static final UUID REPORT = UUID.randomUUID();

    static List<PastRecommendation> recommended(String name, String nutrient, double amount, String unit) {
        MonthlyHealthReport r = new MonthlyHealthReport();
        r.setId(REPORT);
        r.setPeriodTo(LocalDate.of(2026, 10, 31));
        r.setAnalysisJson("""
                {"nutrition":{"supplementation":[{"name":"%s","nutrient":"%s","status":"zacznij teraz",
                "dailyAmount":%s,"amountUnit":"%s"}],"testsToDo":[{"type":"VITAMIN_D","reason":"kontrola"}]}}
                """.formatted(name, nutrient, amount, unit));
        return PastRecommendation.of(r);
    }

    static SupplementDecision decision(String name, String decision, String reason) {
        SupplementDecision d = new SupplementDecision();
        d.setReportId(REPORT);
        d.setRecommendationName(name);
        d.setDecision(decision);
        d.setReason(reason);
        d.setDate(TODAY.minusDays(20));
        return d;
    }

    @Test
    void recommendationWithoutDecisionOrSupplementIsAsked() {
        var s = NutritionSummary.suspicions(List.of(), recommended("witamina D3", "witamina D", 2000, "IU"), List.of(),
                                            List.of(), List.of(), TODAY);

        assertThat(s).singleElement()
                     .asString()
                     .contains("nie ma decyzji");
    }

    @Test
    void takingWithoutAnActiveSupplementIsAsked() {
        var s = NutritionSummary.suspicions(List.of(), recommended("witamina D3", "witamina D", 2000, "IU"),
                                            List.of(decision("witamina D3", "TAKING", null)), List.of(), List.of(),
                                            TODAY);

        assertThat(s).singleElement()
                     .asString()
                     .contains("odstawione bez wpisu");
    }

    @Test
    void declinedRecommendationIsRespectedAndAskedWhyOnlyWithoutReason() {
        var withReason = NutritionSummary.suspicions(List.of(), recommended("omega-3", "omega-3", 1, "g"),
                                                     List.of(decision("omega-3", "DECLINED", "jem ryby")), List.of(),
                                                     List.of(), TODAY);
        var noReason = NutritionSummary.suspicions(List.of(), recommended("omega-3", "omega-3", 1, "g"),
                                                   List.of(decision("omega-3", "DECLINED", null)), List.of(),
                                                   List.of(), TODAY);

        assertThat(withReason).singleElement()
                              .asString()
                              .contains("jem ryby")
                              .contains("Nie powtarzaj");
        assertThat(noReason).singleElement()
                            .asString()
                            .contains("zapytaj raz");
    }

    @Test
    void doseFarFromTheRecommendationIsAsked() {
        Supplement taken = supplement("Witamina D3", 8000, "IU", TODAY.minusDays(30), null);

        var s = NutritionSummary.suspicions(List.of(taken), recommended("witamina D3", "witamina D", 2000, "IU"),
                                            List.of(decision("witamina D3", "TAKING", null)), List.of(), List.of(),
                                            TODAY);

        assertThat(s).singleElement()
                     .asString()
                     .contains("brana dawka 8000 IU, zalecana 2000 IU");
    }

    @Test
    void noEffectAfterMonthsAndNoCheckAreAsked() {
        Supplement d3 = supplement("Witamina D3", 2000, "IU", LocalDate.of(2026, 6, 1), null);
        Supplement mg = supplement("Magnez", 200, "mg", LocalDate.of(2026, 5, 1), null);
        List<HealthRecord> records = List.of(lab(HealthRecordType.VITAMIN_D, 20, LocalDate.of(2026, 5, 20)),
                                             lab(HealthRecordType.VITAMIN_D, 21, LocalDate.of(2026, 11, 20)));
        var effects = SupplementEffectAnalyzer.analyze(List.of(d3, mg), records, TODAY);

        var s = NutritionSummary.suspicions(List.of(d3, mg), List.of(), List.of(), effects, records, TODAY);

        assertThat(s).anySatisfy(x -> assertThat(x).contains("witamina D brany od 6 mies.")
                                                   .contains("bez zmian"))
                     .anySatisfy(x -> assertThat(x).contains("magnez brany od 7 mies. bez badania kontrolnego"));
    }

    @Test
    void labJumpWithoutALoggedSupplementIsAsked() {
        List<HealthRecord> records = List.of(lab(HealthRecordType.VITAMIN_D, 15, LocalDate.of(2026, 3, 1)),
                                             lab(HealthRecordType.VITAMIN_D, 40, LocalDate.of(2026, 10, 1)));

        assertThat(NutritionSummary.unexplainedJumps(List.of(), records)).singleElement()
                                                                       .asString()
                                                                       .contains("bez wpisanego suplementu");
        Supplement d3 = supplement("D3", 2000, "IU", LocalDate.of(2026, 4, 1), null);
        assertThat(NutritionSummary.unexplainedJumps(List.of(d3), records)).isEmpty();
    }

    @Test
    void pastRecommendationReadsTestsAndIgnoresBrokenJson() {
        MonthlyHealthReport broken = new MonthlyHealthReport();
        broken.setAnalysisJson("{not json");

        assertThat(PastRecommendation.of(broken)).isEmpty();
        assertThat(PastRecommendation.testsToDo(broken)).isEmpty();
        assertThat(recommended("D3", "witamina D", 2000, "IU")).singleElement()
                                                              .satisfies(p -> {
                                                                  assertThat(p.isStart()).isTrue();
                                                                  assertThat(p.dailyAmount()).isEqualTo(2000);
                                                              });
    }
}
