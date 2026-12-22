package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.CronExpression;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.metrics.BloodPressureReadings;
import pl.diabetes.calculator.report.data.LoopState;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HealthAnalyzersTest {

    private static final LocalDate TO = LocalDate.of(2026, 11, 30);
    private static final HealthPeriod NOVEMBER = HealthPeriod.month(YearMonth.of(2026, 11));

    private final ReportFixture fixture = new ReportFixture(TO, 90).glucose(t -> 120);
    private final List<WearableDaily> wearable = new ArrayList<>();
    private final List<HealthRecord> records = new ArrayList<>();
    private final List<WeeklyReport> weekly = new ArrayList<>();
    private final ReportProperties.Patient patient = new ReportProperties.Patient();
    private List<String> offered = List.of("HBA1C", "BP", "LDL");

    private HealthData data() {
        return new HealthData(NOVEMBER, LocalDate.of(2026, 12, 6), fixture.build(), wearable, records, weekly,
                              List.of(), patient, offered);
    }

    private WearableDaily day(LocalDate date) {
        WearableDaily w = new WearableDaily();
        w.setDate(date);
        wearable.add(w);
        return w;
    }

    private static HealthRecord record(HealthRecordType type, Double value, LocalDate date) {
        HealthRecord r = new HealthRecord();
        r.setType(type);
        r.setValue(value);
        r.setDate(date);
        return r;
    }

    @Test
    void periodsAndLabels() {
        assertThat(HealthPeriod.previousMonth(LocalDate.of(2026, 12, 6))).isEqualTo(NOVEMBER);
        assertThat(NOVEMBER.label()).isEqualTo("listopad 2026");
        assertThat(NOVEMBER.previous()).isEqualTo(HealthPeriod.month(YearMonth.of(2026, 10)));
        HealthPeriod last30 = HealthPeriod.lastDays(LocalDate.of(2026, 12, 6), 30);
        assertThat(last30.from()).isEqualTo(LocalDate.of(2026, 11, 7));
        assertThat(last30.isCalendarMonth()).isFalse();
        assertThat(last30.previous()).isEqualTo(new HealthPeriod(LocalDate.of(2026, 10, 8),
                                                                 LocalDate.of(2026, 11, 6)));
        assertThat(last30.label()).isEqualTo("2026-11-07 – 2026-12-06");
    }

    @Test
    void firstSundayCronIsTheFirstSundayOfTheNextMonth() {
        CronExpression cron = CronExpression.parse("0 0 19 1-7 * SUN");
        ZonedDateTime after = ZonedDateTime.of(2026, 12, 6, 20, 0, 0, 0, ReportFixture.ZONE);
        ZonedDateTime next = cron.next(after);
        assertThat(next.toLocalDate()).isEqualTo(LocalDate.of(2027, 1, 3));
        assertThat(cron.next(next)
                       .toLocalDate()).isEqualTo(LocalDate.of(2027, 2, 7));
    }

    @Test
    void sleepCountsShortNightsWeekendShiftAndStatus() {
        // 10 nights in the last days of November: 4 short ones, weekend wake-ups 2 h later
        for (int i = 0; i < 10; i++) {
            LocalDate date = TO.minusDays(i);
            WearableDaily w = day(date);
            boolean weekend = date.getDayOfWeek()
                                  .getValue() >= 6;
            w.setSleepMinutes(i < 4 ? 330 : 450);
            w.setSleepStart(LocalTime.of(23, 30));
            w.setSleepEnd(weekend ? LocalTime.of(9, 0) : LocalTime.of(7, 0));
            w.setDeepSleepMinutes(80);
        }

        SleepAnalyzer.Sleep s = SleepAnalyzer.analyze(data());

        assertThat(s.nights()).isEqualTo(10);
        assertThat(s.shortNightsPct()).isEqualTo(40);
        assertThat(s.hours()).isEqualTo(6.7);
        assertThat(s.weekendWakeShift()).isEqualTo(120);
        assertThat(s.bedtime()).isEqualTo("23:30");
        assertThat(s.deepPct()).isEqualTo(19.9);
        assertThat(s.status()).isEqualTo(AreaStatus.ATTENTION);
        assertThat(SleepAnalyzer.status(0, null, null, null, null)).isEqualTo(AreaStatus.NO_DATA);
        assertThat(SleepAnalyzer.status(10, 5.8, 10, null, null)).isEqualTo(AreaStatus.CONCERN);
        assertThat(SleepAnalyzer.status(10, 7.5, 0, 30, 30)).isEqualTo(AreaStatus.GOOD);
    }

    @Test
    void nightHypoIsCounted() {
        long hypoStart = fixture.at(TO.minusDays(2), 3, 0);
        fixture.entries.clear();
        fixture.glucose(t -> t >= hypoStart && t < hypoStart + 40 * ReportFixture.MIN ? 60 : 120);
        day(TO.minusDays(2)).setSleepMinutes(420);
        day(TO.minusDays(3)).setSleepMinutes(480);

        SleepAnalyzer.Sleep s = SleepAnalyzer.analyze(data());

        assertThat(s.hypoNights()).isEqualTo(1);
        assertThat(s.hoursOnHypoNights()).isEqualTo(7.0);
    }

    @Test
    void earlyWarningNeedsHighRestingHeartRateAndAutosens() {
        for (int i = 0; i < 20; i++) {
            day(TO.minusDays(i)).setRestingHeartRate(i == 3 ? 66 : 58);
        }
        long sick = fixture.at(TO.minusDays(3), 12, 0);
        fixture.loopStates.add(new LoopState(sick, 1.2, null, null, null, null));
        fixture.loopStates.add(new LoopState(sick + ReportFixture.HOUR, 1.25, null, null, null, null));
        fixture.loopStates.add(new LoopState(fixture.at(TO.minusDays(5), 12, 0), 1.3, null, null, null, null));

        RecoveryAnalyzer.Recovery r = RecoveryAnalyzer.analyze(data());

        assertThat(r.baselineRestingHeartRate()).isEqualTo(58);
        // day 5 has autosens but a normal heart rate: no warning
        assertThat(r.warningDays()).singleElement()
                                   .asString()
                                   .startsWith(TO.minusDays(3) + ": tętno spoczynkowe 66");
        assertThat(r.status()).isEqualTo(AreaStatus.GOOD);
    }

    @Test
    void activityPerWeekAgainstWho() {
        for (int i = 0; i < 14; i++) {
            WearableDaily w = day(TO.minusDays(i));
            w.setSteps(6000);
            if (i % 7 == 0) {
                w.setExerciseMinutes(60);
            }
        }

        ActivityAnalyzer.Activity a = ActivityAnalyzer.analyze(data());

        assertThat(a.days()).isEqualTo(14);
        assertThat(a.exerciseMinPerWeek()).isEqualTo(60);
        assertThat(a.activeDays()).isEqualTo(2);
        assertThat(a.status()).isEqualTo(AreaStatus.ATTENTION); // 6000 steps a day; 60 min of sessions is not enough to lift or lower it
        assertThat(ActivityAnalyzer.status(5, null, 9000)).isEqualTo(AreaStatus.GOOD);
        assertThat(ActivityAnalyzer.status(5, 0, 9000)).isEqualTo(AreaStatus.GOOD); // no session never lowers it
        assertThat(ActivityAnalyzer.status(5, 100, 9000)).isEqualTo(AreaStatus.GOOD);
        assertThat(ActivityAnalyzer.status(5, 150, 3000)).isEqualTo(AreaStatus.GOOD); // sessions can raise it
        assertThat(ActivityAnalyzer.status(5, 80, 3000)).isEqualTo(AreaStatus.ATTENTION);
        assertThat(ActivityAnalyzer.status(5, null, 3000)).isEqualTo(AreaStatus.CONCERN);
        assertThat(ActivityAnalyzer.status(0, null, null)).isEqualTo(AreaStatus.NO_DATA);
    }

    @Test
    void samsungScoresAndActivitySummaryAreAveraged() {
        for (int i = 0; i < 10; i++) {
            WearableDaily w = day(TO.minusDays(i));
            w.setSteps(5000);
            w.setSleepMinutes(420);
            w.setSleepScore(i < 5 ? 70 : 90); // mean 80
            w.setEnergyScore(i == 0 ? null : 84);
            w.setActiveMinutes(50 + i); // mean 54.5
            w.setActiveCalories(200);
            w.setCaloriesTotal(2100);
            w.setFloors(i % 2 == 0 ? 10 : 0);
        }
        WearableDaily october = day(LocalDate.of(2026, 10, 20));
        october.setSteps(7000);
        october.setSleepMinutes(400);
        october.setSleepScore(60);
        october.setEnergyScore(70);
        october.setActiveMinutes(30);

        SleepAnalyzer.Sleep s = SleepAnalyzer.analyze(data());
        RecoveryAnalyzer.Recovery r = RecoveryAnalyzer.analyze(data());
        ActivityAnalyzer.Activity a = ActivityAnalyzer.analyze(data());

        assertThat(s.sleepScore()).isEqualTo(80);
        assertThat(s.previousSleepScore()).isEqualTo(60);
        assertThat(s.sleepScoreNights()).isEqualTo(10);
        assertThat(r.energyScore()).isEqualTo(84);
        assertThat(r.previousEnergyScore()).isEqualTo(70);
        assertThat(r.energyDays()).isEqualTo(9);
        assertThat(r.baselineEnergyScore()).isEqualTo(84); // 10 days of history, median
        assertThat(a.activeMinutes()).isEqualTo(55);
        assertThat(a.previousActiveMinutes()).isEqualTo(30);
        assertThat(a.activeCalories()).isEqualTo(200);
        assertThat(a.caloriesTotal()).isEqualTo(2100);
        assertThat(a.floors()).isEqualTo(5);
    }

    @Test
    void weightUsesTheFormOverTheScaleAndBodyFatSetsTheStatus() {
        day(LocalDate.of(2026, 11, 2)).setWeightKg(93.0);
        WearableDaily last = day(LocalDate.of(2026, 11, 28));
        last.setWeightKg(92.4);
        last.setBodyFatPct(30.9);
        records.add(record(HealthRecordType.WEIGHT, 92.0, LocalDate.of(2026, 11, 28)));
        records.add(record(HealthRecordType.WAIST, 99.0, LocalDate.of(2026, 9, 1)));
        patient.setHeightCm(180);

        BodyAnalyzer.Body b = BodyAnalyzer.analyze(data());

        assertThat(b.weightKg()).isEqualTo(92.0);
        assertThat(b.weightChangeKg()).isEqualTo(-1.0);
        assertThat(b.bmi()).isEqualTo(28.4);
        assertThat(b.waistDate()).isEqualTo("2026-09-01");
        assertThat(b.status()).isEqualTo(AreaStatus.CONCERN);
        assertThat(BodyAnalyzer.status(80.0, 23.0, 15.0, 85.0, 0.5)).isEqualTo(AreaStatus.GOOD);
        assertThat(BodyAnalyzer.status(80.0, 23.0, 15.0, 85.0, 1.5)).isEqualTo(AreaStatus.ATTENTION);
    }

    @Test
    void bloodPressureClassesAndMissingReadingsWithHypertension() {
        assertThat(BloodPressureAnalyzer.category(118, 68)).isEqualTo("prawidłowe");
        assertThat(BloodPressureAnalyzer.category(132, 82)).isEqualTo("podwyższone");
        assertThat(BloodPressureAnalyzer.category(136, 80)).startsWith("nadciśnienie");
        assertThat(BloodPressureAnalyzer.status(125, 78, true)).isEqualTo(AreaStatus.GOOD);
        assertThat(BloodPressureAnalyzer.status(131, 78, true)).isEqualTo(AreaStatus.ATTENTION);
        assertThat(BloodPressureAnalyzer.status(null, null, false)).isEqualTo(AreaStatus.NO_DATA);

        patient.setConditions(List.of("nadciśnienie tętnicze"));
        assertThat(BloodPressureAnalyzer.analyze(data())
                                        .status()).isEqualTo(AreaStatus.ATTENTION);

        WearableDaily w = day(TO.minusDays(1));
        w.setBpSystolic(140);
        w.setBpDiastolic(90);
        records.add(record(HealthRecordType.BP_SYS, 130.0, TO.minusDays(2)));
        records.add(record(HealthRecordType.BP_DIA, 80.0, TO.minusDays(2)));
        BloodPressureAnalyzer.BloodPressure bp = BloodPressureAnalyzer.analyze(data());
        assertThat(bp.days()).isEqualTo(2);
        assertThat(bp.systolic()).isEqualTo(135);
        assertThat(bp.diastolic()).isEqualTo(85);
        // two days are not a series: indicative only, so attention instead of concern
        assertThat(bp.status()).isEqualTo(AreaStatus.ATTENTION);
        assertThat(bp.protocol()).startsWith("za mało pomiarów");

        // a 4-day series: the first day (160/100) is left out, the rest is 140/90 → concern
        records.add(record(HealthRecordType.BP_SYS, 160.0, TO.minusDays(4)));
        records.add(record(HealthRecordType.BP_DIA, 100.0, TO.minusDays(4)));
        records.add(record(HealthRecordType.BP_SYS, 140.0, TO.minusDays(3)));
        records.add(record(HealthRecordType.BP_DIA, 90.0, TO.minusDays(3)));
        records.removeIf(r -> TO.minusDays(2).equals(r.getDate()));
        WearableDaily w2 = day(TO);
        w2.setBpSystolic(140);
        w2.setBpDiastolic(90);
        bp = BloodPressureAnalyzer.analyze(data());
        assertThat(bp.days()).isEqualTo(3);
        assertThat(bp.systolic()).isEqualTo(140);
        assertThat(bp.status()).isEqualTo(AreaStatus.CONCERN);
        assertThat(bp.protocol()).startsWith("krótka seria");
    }

    @Test
    void severalBloodPressureReadingsOfADayAreAveragedAndKeepTheirPartOfDay() {
        LocalDate date = TO.minusDays(2);
        // saved out of order: each systolic goes with the diastolic entered together with it
        records.add(pressure(HealthRecordType.BP_DIA, 90.0, date, "wieczór", 2000));
        records.add(pressure(HealthRecordType.BP_SYS, 120.0, date, "rano", 1000));
        records.add(pressure(HealthRecordType.BP_SYS, 140.0, date, "wieczór", 1999));
        records.add(pressure(HealthRecordType.BP_DIA, 70.0, date, "rano", 1001));

        BloodPressureAnalyzer.BloodPressure bp = BloodPressureAnalyzer.analyze(data());

        assertThat(bp.days()).isEqualTo(1);
        assertThat(bp.systolic()).isEqualTo(130);
        assertThat(bp.diastolic()).isEqualTo(80);
        assertThat(bp.measurements()).containsExactly(
                new BloodPressureReadings.Reading(date.toString(), "rano", 120, 70),
                new BloodPressureReadings.Reading(date.toString(), "wieczór", 140, 90));
        assertThat(bp.partsOfDay()).containsExactly(
                new BloodPressureReadings.PartMean("rano", 1, 120, 70),
                new BloodPressureReadings.PartMean("wieczór", 1, 140, 90));
    }

    @Test
    void partsOfDayBoundaries() {
        assertThat(BloodPressureReadings.partOfDay(LocalTime.of(4, 59))).isEqualTo("noc");
        assertThat(BloodPressureReadings.partOfDay(LocalTime.of(5, 0))).isEqualTo("rano");
        assertThat(BloodPressureReadings.partOfDay(LocalTime.of(11, 0))).isEqualTo("dzień");
        assertThat(BloodPressureReadings.partOfDay(LocalTime.of(17, 0))).isEqualTo("wieczór");
        assertThat(BloodPressureReadings.partOfDay(LocalTime.of(22, 0))).isEqualTo("noc");
    }

    private static HealthRecord pressure(HealthRecordType type, Double value, LocalDate date, String partOfDay,
                                         long createdMillis) {
        HealthRecord r = record(type, value, date);
        r.setPartOfDay(partOfDay);
        r.setCreatedAt(Instant.ofEpochMilli(createdMillis));
        return r;
    }

    @Test
    void calendarMarksNeverOverdueSoonAndOk() {
        offered = List.of("HBA1C", "LDL", "EGFR", "EYE_EXAM");
        records.add(record(HealthRecordType.HBA1C, 6.8, LocalDate.of(2026, 5, 1)));     // due 2026-11-01
        records.add(record(HealthRecordType.LDL, 90.0, LocalDate.of(2026, 1, 20)));    // due 2027-01-20
        records.add(record(HealthRecordType.EGFR, 100.0, LocalDate.of(2026, 10, 1)));  // due 2027-10-01

        PreventiveCareCalendar.Calendar c = PreventiveCareCalendar.analyze(data());

        assertThat(c.checks()).extracting(PreventiveCareCalendar.CheckDue::type, PreventiveCareCalendar.CheckDue::status)
                              .containsExactly(
                                      org.assertj.core.groups.Tuple.tuple("HBA1C", PreventiveCareCalendar.DueStatus.OVERDUE),
                                      org.assertj.core.groups.Tuple.tuple("LDL", PreventiveCareCalendar.DueStatus.DUE_SOON),
                                      org.assertj.core.groups.Tuple.tuple("EGFR", PreventiveCareCalendar.DueStatus.OK),
                                      org.assertj.core.groups.Tuple.tuple("EYE_EXAM", PreventiveCareCalendar.DueStatus.NEVER));
        assertThat(c.overdue()).isEqualTo(2);
        assertThat(c.status()).isEqualTo(AreaStatus.ATTENTION);
    }

    @Test
    void summaryHasEveryAreaAndTheWeeklyReports() {
        WeeklyReport w = new WeeklyReport();
        w.setReportDate(LocalDate.of(2026, 11, 29));
        w.setStatus(WeeklyReport.Status.SENT);
        w.setAnalysisJson("{\"summary\":\"Dobry tydzień\"}");
        weekly.add(w);

        HealthSummary s = HealthAnalyzer.analyze(data());

        assertThat(s.scorecard()).extracting(HealthSummary.Area::area)
                                 .containsExactlyElementsOf(HealthAnalysis.AREAS);
        assertThat(s.scorecard()
                    .get(0)
                    .status()).isEqualTo(AreaStatus.GOOD); // flat 120 mg/dl
        assertThat(s.scorecard()
                    .get(7)
                    .status()).isEqualTo(AreaStatus.NO_DATA);
        assertThat(s.weekly()).singleElement()
                              .satisfies(r -> assertThat(r.summary()).isEqualTo("Dobry tydzień"));
        assertThat(s.dataNotes()).anyMatch(n -> n.contains("Brak danych z zegarka"));
    }

    private static pl.diabetes.calculator.model.entity.WellbeingCheckin wb(LocalDate week, int stress,
                                                                           Integer... who5) {
        var c = ReportFixture.checkin(week, 0, stress);
        c.setWho5(new ArrayList<>(List.of(who5)));
        return c;
    }

    private WellbeingAnalyzer.Wellbeing wellbeing(pl.diabetes.calculator.model.entity.WellbeingCheckin... checkins) {
        fixture.wellbeing.clear();
        fixture.wellbeing.addAll(List.of(checkins));
        return WellbeingAnalyzer.analyze(data());
    }

    private static final LocalDate W1 = LocalDate.of(2026, 11, 9);
    private static final LocalDate W2 = LocalDate.of(2026, 11, 16);

    @Test
    void wellbeingStatus() {
        assertThat(wellbeing().status()).isEqualTo(AreaStatus.NO_DATA);
        assertThat(wellbeing(wb(W1, 4, 4, 4, 4, 4, 4), wb(W2, 4, 4, 4, 4, 3, 3)).status()).isEqualTo(AreaStatus.GOOD);
        var attention = wellbeing(wb(W1, 4, 3, 3, 3, 3, 2), wb(W2, 4, 3, 3, 3, 3, 3));
        assertThat(attention.status()).isEqualTo(AreaStatus.ATTENTION);
        assertThat(attention.who5Mean()).isEqualTo(58);
        var concern = wellbeing(wb(W1, 4, 4, 4, 4, 4, 4), wb(W2, 4, 2, 1, 1, 1, 1));
        assertThat(concern.status()).isEqualTo(AreaStatus.CONCERN);
        assertThat(concern.who5Min()).isEqualTo(24);
        var single = wellbeing(wb(W1, 4, 2, 2, 2, 2, 2));
        assertThat(single.status()).isEqualTo(AreaStatus.ATTENTION);
        assertThat(single.indicative()).isTrue();
        assertThat(wellbeing(wb(W1, 8, 4, 4, 4, 4, 4), wb(W2, 7, 4, 4, 4, 4, 4)).status())
                .isEqualTo(AreaStatus.ATTENTION);
        var hypo1 = wb(W1, 4, 4, 4, 4, 4, 4);
        var hypo2 = wb(W2, 4, 4, 4, 4, 4, 4);
        hypo1.setDistressSources(List.of("HYPO"));
        hypo2.setDistressSources(List.of("HYPO", "TECH"));
        var hypo3 = wb(LocalDate.of(2026, 11, 23), 4, 4, 4, 4, 4, 4);
        hypo3.setDistressSources(List.of("HYPO"));
        var hypo = wellbeing(hypo1, hypo2, hypo3); // TECH in 1 of 3 weeks is not frequent
        assertThat(hypo.status()).isEqualTo(AreaStatus.ATTENTION);
        assertThat(hypo.frequentSources()).containsExactly("strach przed niedocukrzeniem");
    }

    @Test
    void wellbeingIgnoresWeeksOutsideThePeriod() {
        var w = wellbeing(wb(LocalDate.of(2026, 10, 19), 4, 0, 0, 0, 0, 0), wb(W1, 4, 4, 4, 4, 4, 4),
                          wb(LocalDate.of(2026, 11, 30), 4, 4, 4, 4, 4, 4));
        assertThat(w.weeks()).isEqualTo(2);
        assertThat(w.who5Min()).isEqualTo(80);
    }

    @Test
    void wellbeingAreaInTheScorecard() {
        fixture.wellbeing.add(wb(W1, 5, 4, 4, 4, 4, 4));
        fixture.wellbeing.add(wb(W2, 5, 4, 4, 4, 4, 3));

        HealthSummary summary = HealthAnalyzer.analyze(data());

        assertThat(summary.scorecard()).filteredOn(a -> a.area()
                                                         .equals("Samopoczucie"))
                                       .singleElement()
                                       .satisfies(a -> {
                                           assertThat(a.status()).isEqualTo(AreaStatus.GOOD);
                                           assertThat(a.headline()).isEqualTo("WHO-5 śr. 78 (2 tyg.), stres 5/10");
                                       });
        assertThat(summary.dataNotes()).noneMatch(n -> n.contains("jeszcze nie zbierane"));
        assertThat(summary.wellbeing()
                          .weeks()).isEqualTo(2);
    }

    @Test
    void getNotesToolReturnsNotesOfThePeriodOnly() throws Exception {
        var zone = java.time.ZoneId.of("Europe/Warsaw");
        fixture.notes.add(new pl.diabetes.calculator.report.data.ReportData.UserNote(
                LocalDate.of(2026, 11, 10).atTime(12, 0).atZone(zone).toInstant(), "Nightscout Note",
                "Czy to przez alkohol?"));
        fixture.notes.add(new pl.diabetes.calculator.report.data.ReportData.UserNote(
                LocalDate.of(2026, 10, 20).atTime(12, 0).atZone(zone).toInstant(), "notatka", "starsza notatka"));
        var tools = new HealthReportTools(data());

        String period = tools.execute("get_notes", new com.fasterxml.jackson.databind.ObjectMapper().readTree("{}"));
        String longer = tools.execute("get_notes",
                                      new com.fasterxml.jackson.databind.ObjectMapper().readTree("{\"days\":60}"));

        assertThat(period).contains("Czy to przez alkohol?").contains("Nightscout Note")
                          .doesNotContain("starsza notatka");
        assertThat(longer).contains("Czy to przez alkohol?").contains("starsza notatka");
    }

    @Test
    void getWellbeingToolListsWeeksWithLabels() throws Exception {
        var old = wb(LocalDate.of(2026, 10, 5), 6, 3, 3, 3, 3, 3);
        var recent = wb(W2, 5, 4, 4, 4, 4, 4);
        recent.setDistressSources(List.of("TECH"));
        recent.setNote("pompa się zatkała");
        fixture.wellbeing.add(recent);
        fixture.wellbeing.add(old);
        var m = new com.fasterxml.jackson.databind.ObjectMapper();
        var tools = new HealthReportTools(data());

        String four = tools.execute("get_wellbeing", m.readTree("{\"weeks\":4}"));
        String all = tools.execute("get_wellbeing", m.readTree("{\"weeks\":26}"));

        assertThat(four).contains("2026-11-16 – 2026-11-22")
                        .contains("sprzęt (pompa, sensor, pętla)")
                        .contains("pompa się zatkała")
                        .contains("\"who5\":80")
                        .doesNotContain("2026-10-05");
        assertThat(all).contains("2026-10-05");
        assertThat(all.indexOf("2026-11-16")).isLessThan(all.indexOf("2026-10-05"));
        assertThat(HealthReportTools.SPECS).anyMatch(s -> s.name()
                                                           .equals("get_wellbeing"));
    }
}
