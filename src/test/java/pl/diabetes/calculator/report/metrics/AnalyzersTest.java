package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.diabetes.calculator.report.ReportFixture.HOUR;
import static pl.diabetes.calculator.report.ReportFixture.MIN;

class AnalyzersTest {

    private static final LocalDate LAST = LocalDate.of(2026, 11, 29);

    @Test
    void loopRaisingBasalAt3amGivesIncreaseSignal() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        for (int d = 0; d < 28; d++) {
            LocalDate day = LAST.minusDays(d);
            // the loop runs 160% of the planned 1.0 U/h from 3:00 to 6:00 every night
            for (int m = 0; m < 180; m += 30) {
                f.tempBasal(f.at(day, 3, m), 1.6, 30);
            }
            f.tempBasal(f.at(day, 6, 0), 1.0, 30);
        }
        ReportData data = f.build();

        SettingsSignalsCalculator.SettingsSignals s = SettingsSignalsCalculator.calculate(data, List.of(),
                                                                                         data.historyStartMillis(),
                                                                                         data.endMillis());

        // hourly signals pooled with the neighbouring hours, consecutive hours with the same direction merged
        SettingsSignalsCalculator.Signal night = basalAt(s, 4);
        assertThat(night.direction()).isEqualTo("zwiększyć");
        assertThat(night.period()
                        .substring(0, 5)).isLessThanOrEqualTo("03:00");
        assertThat(night.period()
                        .substring(6)).isGreaterThanOrEqualTo("06:00");
        assertThat(night.samples()).isGreaterThanOrEqualTo(SettingsSignalsCalculator.HIGH_CONFIDENCE_SAMPLES);
        assertThat(night.changePct()).isBetween(10.0, 20.0);
        assertThat(basalAt(s, 10).direction()).isEqualTo("bez zmian");
        assertThat(s.hours()).hasSize(24);
    }

    @Test
    void foodWithUnderCountedCarbsIsFlagged() {
        // "drożdżówka" logged as 30 g, but each time glucose rises 150 mg/dl with only a 3 U bolus (IC 10, ISF 50):
        // effective = 3 * 10 + 150 * 10 / 50 = 60 g -> ratio 2.0
        ReportFixture f = new ReportFixture(LAST, 10);
        long[] meals = new long[6];
        for (int d = 0; d < meals.length; d++) {
            meals[d] = f.at(LAST.minusDays(d), 12, 0);
        }
        f.glucose(t -> {
            for (long m : meals) {
                if (t >= m && t < m + 2 * HOUR) {
                    return 100 + (int) ((t - m) * 150 / (2 * HOUR));
                }
                if (t >= m + 2 * HOUR && t < m + 8 * HOUR) {
                    return 250;
                }
            }
            return 100;
        });
        for (long m : meals) {
            f.carbs(m, 30, "1 sztuka drożdżówka")
             .bolus(m, 3);
        }
        ReportData data = f.build();

        MealImpactAnalyzer.MealAnalysis a = MealImpactAnalyzer.analyze(data, data.historyStartMillis(),
                                                                       data.endMillis());

        assertThat(a.foods()).hasSize(1);
        MealImpactAnalyzer.FoodImpact food = a.foods()
                                              .get(0);
        assertThat(food.food()).isEqualTo("drożdżówka");
        assertThat(food.medianCarbRatio()).isEqualTo(2.0);
        assertThat(food.verdict()).startsWith("prawdopodobnie ~100% więcej");
    }

    @Test
    void lateDinnerFollowedByHighNightsIsSignificantFactor() {
        ReportFixture f = new ReportFixture(LAST, 20);
        List<Long> lateNights = new java.util.ArrayList<>();
        for (int d = 1; d < 20; d++) {
            LocalDate day = LAST.minusDays(d);
            if (d % 2 == 0) {
                f.carbs(f.at(day, 22, 0), 40, "1 sztuka pizza");
                lateNights.add(f.at(day.plusDays(1), 0, 0));
            } else {
                f.carbs(f.at(day, 18, 0), 40, "1 sztuka pizza");
            }
        }
        f.glucose(t -> lateNights.stream()
                                 .anyMatch(n -> t >= n && t < n + 7 * HOUR) ? 200 : 120);
        ReportData data = f.build();

        FactorAnalyzer.FactorAnalysis a = FactorAnalyzer.analyze(data, data.historyStartMillis(), data.endMillis());

        assertThat(a.significant()).anySatisfy(e -> {
            assertThat(e.factor()).isEqualTo("późna kolacja (po 21)");
            assertThat(e.value()).isEqualTo("tak");
            assertThat(e.outcome()).isEqualTo("noc 0-6: średnia");
            assertThat(e.difference()).isEqualTo(80.0);
        });
    }

    @Test
    void fewSamplesGiveNoData() {
        ReportFixture f = new ReportFixture(LAST, 3).glucose(t -> 120);
        f.carbs(f.at(LAST, 12, 0), 50, "1 sztuka pizza");
        ReportData data = f.build();

        SettingsSignalsCalculator.SettingsSignals s = SettingsSignalsCalculator.calculate(
                data, MealImpactAnalyzer.outcomes(data, data.historyStartMillis(), data.endMillis()),
                data.historyStartMillis(), data.endMillis());

        assertThat(s.signals()
                    .stream()
                    .filter(x -> x.area()
                                  .equals("IC"))).allSatisfy(x -> assertThat(x.direction()).isEqualTo("brak danych"));
        assertThat(MealImpactAnalyzer.analyze(data, data.historyStartMillis(), data.endMillis())
                                     .foods()).isEmpty();
    }

    @Test
    void riskUsesHba1cAndFlagsOverdueChecks() {
        GlucoseMetrics cgm = new GlucoseMetrics("a", "b", 14, 4000, 100.0, 150.0, 40.0, 26.0, 6.9, 0.5, 2.0, 65.0,
                                                45.0, 25.0, 7.5, 1.0, 5.0, 30.0, "B", 2, 0, 3, 50.0, 20.0, 15.0, 15.0,
                                                200.0);
        pl.diabetes.calculator.model.entity.HealthRecord a1c = new pl.diabetes.calculator.model.entity.HealthRecord();
        a1c.setType(pl.diabetes.calculator.model.entity.HealthRecordType.HBA1C);
        a1c.setValue(8.4);
        a1c.setDate(LocalDate.of(2026, 3, 1));

        RiskAssessmentCalculator.RiskAssessment r = RiskAssessmentCalculator.assess(
                cgm, List.of(a1c), new pl.diabetes.calculator.report.ReportProperties.Patient(),
                LocalDate.of(2026, 12, 1));

        // 9 months old HbA1c is overdue (every 6 months) and too old to use, so GMI 6.9 and TIR 65 decide
        assertThat(r.overdueChecks()).anyMatch(s -> s.startsWith("HbA1c"));
        assertThat(r.risks()
                    .get(0)
                    .level()).isEqualTo("umiarkowane");
        assertThat(r.consensusTargetsMissed()).anyMatch(s -> s.startsWith("TIR"));
        assertThat(r.missingChecks()).contains("badanie dna oka")
                                     .doesNotContain("TSH", "obwód talii");
    }

    @Test
    void riskGivesDueDateAndStatusOfEveryCheckLikeTheMonthlyCalendar() {
        GlucoseMetrics cgm = new GlucoseMetrics("a", "b", 14, 4000, 100.0, 150.0, 40.0, 26.0, 6.9, 0.5, 2.0, 65.0,
                                                45.0, 25.0, 7.5, 1.0, 5.0, 30.0, "B", 2, 0, 3, 50.0, 20.0, 15.0, 15.0,
                                                200.0);
        LocalDate today = LocalDate.of(2026, 12, 7);
        var a1c = record(pl.diabetes.calculator.model.entity.HealthRecordType.HBA1C, LocalDate.of(2026, 9, 7));
        var ldl = record(pl.diabetes.calculator.model.entity.HealthRecordType.LDL, LocalDate.of(2026, 1, 20));
        var egfr = record(pl.diabetes.calculator.model.entity.HealthRecordType.EGFR, LocalDate.of(2025, 11, 1));
        List<pl.diabetes.calculator.model.entity.HealthRecord> records = List.of(a1c, ldl, egfr);

        RiskAssessmentCalculator.RiskAssessment r = RiskAssessmentCalculator.assess(
                cgm, records, new pl.diabetes.calculator.report.ReportProperties.Patient(), today, null,
                List.of("HBA1C", "LDL", "EGFR"));

        // HbA1c 3 months old: up to date, the AI must not recommend it
        assertThat(r.latestResults()).extracting(RiskAssessmentCalculator.LabValue::type,
                                                 RiskAssessmentCalculator.LabValue::dueDate,
                                                 RiskAssessmentCalculator.LabValue::status)
                                     .containsExactly(
                                             org.assertj.core.groups.Tuple.tuple("HBA1C", "2027-03-07", "aktualne"),
                                             org.assertj.core.groups.Tuple.tuple("LDL", "2027-01-20", "wkrótce"),
                                             org.assertj.core.groups.Tuple.tuple("EGFR", "2026-11-01", "zaległe"));
        assertThat(r.notDueChecks()).containsExactly("HbA1c (ostatnio 2026-09-07, następne 2027-03-07)");
        assertThat(r.overdueChecks()).containsExactly("eGFR (ostatnio 2025-11-01, termin minął 2026-11-01)");
        // the last lab visit (HbA1c) was 3 months ago and visits are at least 6 months apart: the overdue eGFR and
        // LDL (due in January) wait for the visit in March, together with HbA1c
        assertThat(r.labVisit()
                    .status()).isEqualTo(pl.diabetes.calculator.report.health.LabVisitPlanner.VisitStatus.PLANNED);
        assertThat(r.labVisit()
                    .nextVisit()).isEqualTo("2027-03-07");
        assertThat(r.labVisit()
                    .tests()).extracting(pl.diabetes.calculator.report.health.LabVisitPlanner.BundledTest::type)
                             .containsExactly("HBA1C", "LDL", "EGFR");

        // the monthly calendar gives the same statuses for the same records and day
        var calendar = pl.diabetes.calculator.report.health.PreventiveCareCalendar.analyze(
                records, List.of("HBA1C", "LDL", "EGFR"), today);
        assertThat(calendar.checks()).extracting(c -> c.status()
                                                       .label())
                                     .containsExactly("aktualne", "wkrótce", "zaległe");
    }

    private static pl.diabetes.calculator.model.entity.HealthRecord record(
            pl.diabetes.calculator.model.entity.HealthRecordType type, LocalDate date) {
        var r = new pl.diabetes.calculator.model.entity.HealthRecord();
        r.setType(type);
        r.setValue(5.0);
        r.setDate(date);
        return r;
    }

    @Test
    void diagnosedHypertensionCountsAsCardiovascularFactor() {
        GlucoseMetrics cgm = new GlucoseMetrics("a", "b", 14, 4000, 100.0, 140.0, 40.0, 26.0, 6.6, 0.5, 2.0, 75.0,
                                                50.0, 20.0, 4.5, 1.0, 3.0, 20.0, "B", 1, 0, 2, 50.0, 20.0, 15.0, 15.0,
                                                200.0);
        pl.diabetes.calculator.report.ReportProperties.Patient patient =
                new pl.diabetes.calculator.report.ReportProperties.Patient();
        patient.setBirthYear(1992);
        patient.setDiagnosisYear(2017);
        patient.setSmoker(false);
        patient.setConditions(List.of("nadciśnienie tętnicze", "stłuszczenie wątroby"));

        RiskAssessmentCalculator.Risk cv = RiskAssessmentCalculator.assess(cgm, List.of(), patient,
                                                                           LocalDate.of(2026, 12, 6))
                                                                   .risks()
                                                                   .stream()
                                                                   .filter(r -> r.area()
                                                                                 .equals("sercowo-naczyniowe"))
                                                                   .findFirst()
                                                                   .orElseThrow();

        assertThat(cv.level()).isEqualTo("umiarkowane");
        assertThat(cv.reasons()).anyMatch(s -> s.startsWith("rozpoznane nadciśnienie tętnicze"))
                                .anyMatch(s -> s.contains("stłuszczenie wątroby"))
                                .noneMatch(s -> s.contains("ciśnienie,") || s.endsWith("ciśnienie"));
    }

    @Test
    void unloggedRiseIsReportedAsDataGap() {
        ReportFixture f = new ReportFixture(LAST, 7);
        long rise = f.at(LAST, 16, 0);
        f.glucose(t -> t >= rise && t < rise + 60 * MIN ? 110 + (int) ((t - rise) / MIN) * 2 : 110);
        ReportData data = f.build();

        DataCompletenessAnalyzer.DataCompleteness c = DataCompletenessAnalyzer.analyze(
                data, GlucoseMetricsCalculator.metrics(data, data.weekStartMillis(), data.endMillis()));

        assertThat(c.unexplainedRises()).hasSize(1);
        assertThat(c.unexplainedRises()
                    .get(0)
                    .start()).isEqualTo("2026-11-29 16:00");
    }

    /** The basal signal whose 1-hour-aligned period contains {@code hour}. */
    private static SettingsSignalsCalculator.Signal basalAt(SettingsSignalsCalculator.SettingsSignals s, int hour) {
        String at = "%02d:00".formatted(hour);
        return s.signals()
                .stream()
                .filter(x -> x.area()
                              .startsWith("baza") && x.period()
                                                      .substring(0, 5)
                                                      .compareTo(at) <= 0 && x.period()
                                                                              .substring(6)
                                                                              .compareTo(at) > 0)
                .findFirst()
                .orElseThrow(() -> new AssertionError("brak sygnału bazy o " + at + ": " + s.signals()));
    }

    /** Two weeks with a check-in (16-29.11), 3 worse days each with high glucose; the weeks before have none. */
    private static ReportData worseDaysData() {
        ReportFixture f = new ReportFixture(LAST, 28);
        List<LocalDate> worse = List.of(LocalDate.of(2026, 11, 17), LocalDate.of(2026, 11, 19),
                                        LocalDate.of(2026, 11, 21), LocalDate.of(2026, 11, 24),
                                        LocalDate.of(2026, 11, 26), LocalDate.of(2026, 11, 28));
        f.wellbeing.add(ReportFixture.checkin(LocalDate.of(2026, 11, 16), 3, 5, worse.subList(0, 3)
                                                                                    .toArray(LocalDate[]::new)));
        f.wellbeing.add(ReportFixture.checkin(LocalDate.of(2026, 11, 23), 3, 5, worse.subList(3, 6)
                                                                                    .toArray(LocalDate[]::new)));
        f.glucose(t -> worse.stream()
                            .anyMatch(d -> t >= f.at(d, 0, 0) && t < f.at(d.plusDays(1), 0, 0)) ? 190 : 120);
        return f.build();
    }

    @Test
    void worseDayFactor() {
        ReportData data = worseDaysData();

        FactorAnalyzer.FactorAnalysis a = FactorAnalyzer.analyze(data, data.historyStartMillis(), data.endMillis());

        assertThat(a.significant()).anySatisfy(e -> {
            assertThat(e.factor()).isEqualTo("gorszy dzień (samopoczucie)");
            assertThat(e.value()).isEqualTo("tak");
            assertThat(e.outcome()).isEqualTo("średnia dnia");
            assertThat(e.days()).isEqualTo(6);
            assertThat(e.otherDays()).isEqualTo(8);
            assertThat(e.difference()).isEqualTo(70.0);
        });
    }

    @Test
    void noCheckinWeekHasNoFeature() {
        ReportData data = worseDaysData();

        var days = FactorAnalyzer.days(data, data.historyStartMillis(), data.endMillis());

        assertThat(days).filteredOn(d -> d.date()
                                          .compareTo("2026-11-16") < 0)
                        .isNotEmpty()
                        .allSatisfy(d -> assertThat(d.features()).doesNotContainKey("gorszy dzień (samopoczucie)"));
        assertThat(days).filteredOn(d -> d.date()
                                          .equals("2026-11-18"))
                        .singleElement()
                        .satisfies(d -> assertThat(d.features()).containsEntry("gorszy dzień (samopoczucie)", "nie"));
    }
}
