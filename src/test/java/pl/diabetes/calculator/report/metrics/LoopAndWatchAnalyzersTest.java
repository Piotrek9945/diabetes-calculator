package pl.diabetes.calculator.report.metrics;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static pl.diabetes.calculator.report.ReportFixture.HOUR;
import static pl.diabetes.calculator.report.ReportFixture.MIN;

class LoopAndWatchAnalyzersTest {

    private static final LocalDate LAST = LocalDate.of(2026, 11, 29);

    /** Loop runs every 5 minutes; ratio and used ISF (profile ISF in the fixture is 50). */
    private static void loop(ReportFixture f, int days, double ratio, Double isf) {
        for (long t = f.end.toEpochMilli() - days * ReportData.DAY; t < f.end.toEpochMilli(); t += 5 * MIN) {
            f.loopStates.add(new LoopState(t, ratio, isf, isf, 10.0, 100.0));
        }
    }

    @Test
    void persistentAutosensResistanceSaysProfileTooWeak() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        loop(f, 21, 1.2, 40.0);

        LoopStateAnalyzer.LoopAnalysis a = LoopStateAnalyzer.analyze(f.build());

        assertThat(a.days()).isEqualTo(21);
        assertThat(a.dynamicIsf()).isTrue();
        assertThat(a.sensitivityRatio()).isEqualTo(1.2);
        assertThat(a.pctResistant()).isEqualTo(100.0);
        assertThat(a.isfToProfile()).isEqualTo(0.8);
        assertThat(a.blocks()).hasSize(24)
                              .allSatisfy(b -> assertThat(b.sensitivityRatio()).isEqualTo(1.2));
        assertThat(a.lastDays()).hasSize(LoopStateAnalyzer.DAYS_SHOWN);
        assertThat(a.signals()).anySatisfy(s -> {
            assertThat(s.area()).isEqualTo("autosens");
            assertThat(s.direction()).startsWith("profil za słaby");
            assertThat(s.changePct()).isEqualTo(20.0);
            assertThat(s.confidence()).isEqualTo("średnia");
        });
        assertThat(a.signals()).anySatisfy(s -> {
            assertThat(s.area()).isEqualTo("ISF pętli");
            assertThat(s.direction()).contains("Dynamic ISF za duży");
        });
    }

    @Test
    void dynamicIsfSwitchedOnMidwayCountsOnlyItsOwnRuns() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        long switchOn = f.end.toEpochMilli() - 8 * ReportData.DAY;
        for (long t = f.end.toEpochMilli() - 20 * ReportData.DAY; t < f.end.toEpochMilli(); t += 5 * MIN) {
            // before: the loop used the profile ISF 50; since Dynamic ISF: 35
            f.loopStates.add(t < switchOn ? new LoopState(t, 1.0, null, 50.0, 10.0, 100.0)
                                     : new LoopState(t, 1.0, 35.0, 35.0, 10.0, 100.0));
        }

        LoopStateAnalyzer.LoopAnalysis a = LoopStateAnalyzer.analyze(f.build());

        assertThat(a.dynamicIsf()).isTrue();
        assertThat(a.dynamicIsfSince()).isEqualTo("2026-11-22");
        assertThat(a.isfToProfile()).isEqualTo(0.7);
        assertThat(a.signals()).anySatisfy(s -> {
            assertThat(s.area()).isEqualTo("ISF pętli");
            assertThat(s.samples()).isEqualTo(8);
        });
    }

    /** A run with insulin and carbs; ratio 1, no ISF. */
    private static LoopState run(long t, double iob, double basalIob, double cob, double dev, String status) {
        return new LoopState(t, 1.0, null, null, null, null, iob, basalIob, 0.001, cob, dev, null, null, null, status);
    }

    @Test
    void insulinCarbsAndDeviationAreAggregatedByPeriodHourAndDay() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        for (long t = f.end.toEpochMilli() - 14 * ReportData.DAY; t < f.end.toEpochMilli(); t += 5 * MIN) {
            int hour = java.time.Instant.ofEpochMilli(t)
                                        .atZone(ReportFixture.ZONE)
                                        .getHour();
            if (hour >= 2 && hour < 5) {
                // night: the loop keeps cutting the basal, no food
                f.loopStates.add(run(t, -0.4, -0.5, 0, -2, LoopState.CLOSED_LOOP));
            } else if (hour == 12) {
                f.loopStates.add(run(t, 3.0, 0.2, 40, 6, LoopState.CLOSED_LOOP));
            } else {
                f.loopStates.add(run(t, 0.5, 0.2, 0, 0, LoopState.CLOSED_LOOP));
            }
        }
        // the last day: loop suspended for 6 hours (status-only documents)
        long lastDay = f.at(LAST, 0, 0);
        f.loopStates.removeIf(s -> s.time() >= lastDay + 6 * HOUR && s.time() < lastDay + 12 * HOUR);
        for (long t = lastDay + 6 * HOUR; t < lastDay + 12 * HOUR; t += 5 * MIN) {
            f.loopStates.add(new LoopState(t, null, null, null, null, null, null, null, null, null, null, null, null,
                                           null, "Pętla wstrzymana"));
        }
        f.loopStates.sort(java.util.Comparator.comparingLong(LoopState::time));

        LoopStateAnalyzer.LoopAnalysis a = LoopStateAnalyzer.analyze(f.build());

        assertThat(a.samples()).isEqualTo((int) f.loopStates.stream()
                                                            .filter(LoopState::isLoopRun)
                                                            .count());
        assertThat(a.insulin()
                    .iob()).isEqualTo(0.5);
        assertThat(a.insulin()
                    .pctCob()).isBetween(4.0, 4.5);
        assertThat(a.insulin()
                    .cob()).isEqualTo(40.0);
        assertThat(a.insulin()
                    .activityPerHour()).isEqualTo(0.06);
        assertThat(a.insulin()
                    .pctClosedLoop()).isBetween(98.0, 99.0);
        assertThat(a.insulin()
                    .statuses()).containsKey("Pętla wstrzymana");

        LoopStateAnalyzer.LoopBlock night = a.blocks()
                                              .get(3);
        assertThat(night.basalIobFasting()).isEqualTo(-0.5);
        assertThat(night.pctBasalIobNegative()).isEqualTo(100.0);
        assertThat(night.deviationFasting()).isEqualTo(-2.0);
        LoopStateAnalyzer.LoopBlock noon = a.blocks()
                                             .get(12);
        assertThat(noon.iob()).isEqualTo(3.0);
        assertThat(noon.pctCob()).isEqualTo(100.0);
        assertThat(noon.fastingSamples()).isZero();
        assertThat(noon.deviationFasting()).isNull();

        LoopStateAnalyzer.LoopDay last = a.lastDays()
                                          .get(a.lastDays()
                                                .size() - 1);
        assertThat(last.date()).isEqualTo(LAST.toString());
        assertThat(last.pctClosedLoop()).isEqualTo(75.0);
        assertThat(last.otherStatuses()).containsEntry("Pętla wstrzymana", 25.0);
        assertThat(last.lowLoop()).isTrue();
        assertThat(last.deviationPlus()).isEqualTo(12 * 6.0);
        assertThat(last.deviationMinus()).isEqualTo(36 * -2.0);

        assertThat(a.signals()).anySatisfy(s -> {
            assertThat(s.area()).isEqualTo("baza (pętla)");
            assertThat(s.period()).isEqualTo("02:00-05:00");
            assertThat(s.direction()).contains("baza za wysoka")
                                     .contains("baza za mocna");
        });
        assertThat(a.signals()).noneSatisfy(s -> assertThat(s.period()).isEqualTo("12:00-13:00"));
        assertThat(a.signals()).anySatisfy(s -> {
            assertThat(s.area()).isEqualTo("pętla");
            assertThat(s.period()).isEqualTo(LAST.toString());
        });
    }

    @Test
    void fewLoopDaysGiveNoSignal() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        loop(f, 3, 1.3, null);

        LoopStateAnalyzer.LoopAnalysis a = LoopStateAnalyzer.analyze(f.build());

        assertThat(a.signals()).singleElement()
                               .satisfies(s -> assertThat(s.direction()).isEqualTo("brak danych"));
        assertThat(a.isfToProfile()).isNull();
    }

    @Test
    void noLoopDataIsEmptyNotAnError() {
        LoopStateAnalyzer.LoopAnalysis a = LoopStateAnalyzer.analyze(new ReportFixture(LAST, 7).glucose(t -> 120)
                                                                                                .build());

        assertThat(a.samples()).isZero();
        assertThat(a.signals()).isEmpty();
    }

    @Test
    void wornDaysWithoutASessionCountAsZeroExerciseMinutes() {
        WearableDaily workout = day(LAST, 5000, null, null, null);
        workout.setExerciseMinutes(30);
        WearableDaily none = day(LAST.minusDays(1), 4000, null, null, null);
        WearableDaily notWorn = day(LAST.minusDays(2), null, null, null, null);

        assertThat(WearableAnalyzer.exerciseMinutes(List.of(workout, none, notWorn))).isEqualTo(15);
        assertThat(WearableAnalyzer.exerciseMinutes(List.of(none))).isEqualTo(0);
        assertThat(WearableAnalyzer.exerciseMinutes(List.of(notWorn))).isNull();
        assertThat(WearableAnalyzer.exerciseMinutes(List.of())).isNull();
    }

    private static WearableDaily day(LocalDate date, Integer steps, Integer sleep, Integer sys, Integer dia) {
        WearableDaily w = new WearableDaily();
        w.setDate(date);
        w.setSteps(steps);
        w.setSleepMinutes(sleep);
        w.setBpSystolic(sys);
        w.setBpDiastolic(dia);
        return w;
    }

    @Test
    void watchSummaryAveragesOnlyDaysWithValues() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        f.wearable.add(day(LAST.minusDays(8), 4000, 420, null, null));
        f.wearable.add(day(LAST.minusDays(1), 10000, 360, 140, 90));
        f.wearable.add(day(LAST, 6000, null, 130, 80));

        WearableAnalyzer.WearableSummary s = WearableAnalyzer.summarize(f.build());

        assertThat(s.week()
                    .days()).isEqualTo(2);
        assertThat(s.week()
                    .steps()).isEqualTo(8000);
        assertThat(s.week()
                    .sleepHours()).isEqualTo(6.0);
        assertThat(s.week()
                    .bpSystolic()).isEqualTo(135);
        assertThat(s.week()
                    .bpDays()).isEqualTo(2);
        assertThat(s.previousWeek()
                    .steps()).isEqualTo(4000);
        assertThat(s.lastDate()).isEqualTo(LAST.toString());
        // two days of blood pressure are not enough for the risk assessment
        assertThat(s.homeBloodPressure()).isNull();
    }

    @Test
    void riskAssessmentListsRecentBloodPressureReadingsWithTheirPartOfDay() {
        GlucoseMetrics cgm = new GlucoseMetrics("a", "b", 14, 4000, 100.0, 140.0, 40.0, 26.0, 6.6, 0.5, 2.0, 75.0,
                                                50.0, 20.0, 4.5, 1.0, 3.0, 20.0, "B", 1, 0, 2, 50.0, 20.0, 15.0, 15.0,
                                                200.0);
        LocalDate today = LocalDate.of(2026, 12, 6);
        List<pl.diabetes.calculator.model.entity.HealthRecord> records = new java.util.ArrayList<>();
        for (Object[] v : new Object[][]{{"BP_SYS", 150.0, 40}, {"BP_SYS", 126.0, 1}, {"BP_DIA", 78.0, 1}}) {
            var r = new pl.diabetes.calculator.model.entity.HealthRecord();
            r.setType(pl.diabetes.calculator.model.entity.HealthRecordType.valueOf((String) v[0]));
            r.setValue((Double) v[1]);
            r.setDate(today.minusDays((Integer) v[2]));
            r.setPartOfDay("noc");
            records.add(r);
        }

        var assessment = RiskAssessmentCalculator.assess(cgm, records, new ReportProperties.Patient(), today);

        assertThat(assessment.bloodPressureReadings()).containsExactly(
                new BloodPressureReadings.Reading("2026-12-05", "noc", 126, 78));
    }

    @Test
    void homeBloodPressureCountsWhenNoLabValue() {
        GlucoseMetrics cgm = new GlucoseMetrics("a", "b", 14, 4000, 100.0, 140.0, 40.0, 26.0, 6.6, 0.5, 2.0, 75.0,
                                                50.0, 20.0, 4.5, 1.0, 3.0, 20.0, "B", 1, 0, 2, 50.0, 20.0, 15.0, 15.0,
                                                200.0);
        ReportProperties.Patient patient = new ReportProperties.Patient();
        patient.setBirthYear(1992);
        patient.setDiagnosisYear(2017);
        patient.setSmoker(false);

        RiskAssessmentCalculator.Risk cv = RiskAssessmentCalculator.assess(
                                                                           cgm, List.of(), patient, LocalDate.of(2026, 12, 6),
                                                                           new RiskAssessmentCalculator.HomeBloodPressure(138, 86, 10))
                                                                   .risks()
                                                                   .stream()
                                                                   .filter(r -> r.area()
                                                                                 .equals("sercowo-naczyniowe"))
                                                                   .findFirst()
                                                                   .orElseThrow();

        assertThat(cv.level()).isEqualTo("umiarkowane");
        assertThat(cv.reasons()).anyMatch(r -> r.equals("ciśnienie 138/86 (zegarek, średnia 10 dni)"));
    }

    @Test
    void shortSleepNightsAreAFactor() {
        ReportFixture f = new ReportFixture(LAST, 20);
        List<Long> badDays = new java.util.ArrayList<>();
        for (int d = 0; d < 20; d++) {
            LocalDate day = LAST.minusDays(d);
            boolean shortSleep = d % 2 == 0;
            f.wearable.add(day(day, 5000 + d * 100, shortSleep ? 300 : 450, null, null));
            if (shortSleep) {
                badDays.add(f.at(day, 0, 0));
            }
        }
        f.glucose(t -> badDays.stream()
                              .anyMatch(s -> t >= s && t < s + 24 * HOUR) ? 190 : 120);
        ReportData data = f.build();

        FactorAnalyzer.FactorAnalysis a = FactorAnalyzer.analyze(data, data.historyStartMillis(), data.endMillis());

        assertThat(a.significant()).anySatisfy(e -> {
            assertThat(e.factor()).isEqualTo("sen poprzedniej nocy");
            assertThat(e.value()).isEqualTo("< 6 h");
            assertThat(e.outcome()).isEqualTo("średnia dnia");
            assertThat(e.difference()).isEqualTo(70.0);
        });
        assertThat(a.unavailable()).noneMatch(u -> u.contains("zegarka"));
        assertThat(FactorAnalyzer.days(data, data.historyStartMillis(), data.endMillis())
                                 .get(0)
                                 .features()).containsKey("kroki (zegarek)");
    }

    @Test
    void bedtimeIsAveragedAcrossMidnightWithSleepStagesAndSpo2() {
        ReportFixture f = new ReportFixture(LAST, 28).glucose(t -> 120);
        WearableDaily a = day(LAST.minusDays(2), null, 420, null, null);
        a.setSleepStart(java.time.LocalTime.of(23, 40));
        a.setSleepEnd(java.time.LocalTime.of(6, 40));
        a.setDeepSleepMinutes(80);
        a.setSpo2Avg(95.0);
        a.setSpo2Min(91.0);
        WearableDaily b = day(LAST.minusDays(1), null, 400, null, null);
        b.setSleepStart(java.time.LocalTime.of(0, 30));
        b.setSleepEnd(java.time.LocalTime.of(7, 20));
        b.setDeepSleepMinutes(100);
        b.setSpo2Avg(96.0);
        b.setSpo2Min(89.0);
        b.setDistanceKm(5.0);
        f.wearable.add(a);
        f.wearable.add(b);

        WearableAnalyzer.Period week = WearableAnalyzer.summarize(f.build())
                                                       .week();

        assertThat(week.bedtime()).isEqualTo("00:05");
        assertThat(week.wakeTime()).isEqualTo("07:00");
        assertThat(week.bedtimeSdMin()).isNull(); // fewer than 3 nights
        assertThat(week.deepSleepMinutes()).isEqualTo(90);
        assertThat(week.spo2Avg()).isEqualTo(95.5);
        assertThat(week.spo2Min()).isEqualTo(89.0);
        assertThat(week.distanceKm()).isEqualTo(5.0);
    }

    @Test
    void irregularBedtimeShortDeepSleepAndLowSpo2AreFactors() {
        ReportFixture f = new ReportFixture(LAST, 20);
        List<Long> badDays = new java.util.ArrayList<>();
        for (int d = 0; d < 20; d++) {
            LocalDate date = LAST.minusDays(d);
            boolean late = d % 4 == 0;
            WearableDaily w = day(date, null, 420, null, null);
            w.setSleepStart(late ? java.time.LocalTime.of(2, 30) : java.time.LocalTime.of(23, 0));
            w.setSleepEnd(java.time.LocalTime.of(7, 0));
            w.setDeepSleepMinutes(late ? 40 : 100 + d);
            w.setSpo2Avg(late ? 92.0 : 96.0);
            f.wearable.add(w);
            if (late) {
                badDays.add(f.at(date, 0, 0));
            }
        }
        f.glucose(t -> badDays.stream()
                              .anyMatch(s -> t >= s && t < s + 24 * HOUR) ? 190 : 120);
        ReportData data = f.build();

        FactorAnalyzer.FactorAnalysis a = FactorAnalyzer.analyze(data, data.historyStartMillis(), data.endMillis());

        assertThat(a.significant()).anySatisfy(e -> {
            assertThat(e.factor()).isEqualTo("pora zaśnięcia");
            assertThat(e.value()).isEqualTo("nieregularna (> 1 h od mediany)");
        });
        assertThat(a.significant()).anySatisfy(e -> {
            assertThat(e.factor()).isEqualTo("sen głęboki");
            assertThat(e.value()).isEqualTo("krótki (dolne 25%)");
        });
        assertThat(a.significant()).anySatisfy(e -> {
            assertThat(e.factor()).isEqualTo("SpO2 w nocy");
            assertThat(e.value()).isEqualTo("niska (dolne 25%)");
        });
    }
}
