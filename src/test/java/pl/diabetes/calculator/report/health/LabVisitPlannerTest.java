package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LabVisitPlannerTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 7);
    private static final List<String> OFFERED = List.of("HBA1C", "LDL", "EGFR", "BP", "WEIGHT", "EYE_EXAM");

    private static HealthRecord record(HealthRecordType type, LocalDate date) {
        HealthRecord r = new HealthRecord();
        r.setType(type);
        r.setValue(type.isValueRequired() ? 1.0 : null);
        r.setDate(date);
        return r;
    }

    @Test
    void everyLabTestIsCheckedAtMostEverySixMonths() {
        for (HealthRecordType t : HealthRecordType.catalog()) {
            if (t.isLab()) {
                assertThat(t.getIntervalMonths()).as(t.name())
                                                 .isGreaterThanOrEqualTo(HealthRecordType.MIN_LAB_INTERVAL_MONTHS);
            }
        }
    }

    @Test
    void visitWaitsForTheFirstDueTestAndBundlesWhatFallsDueBeforeTheFollowingOne() {
        // HbA1c and eGFR 2 months ago (6-month gap: not before April), LDL due in March waits for that visit, where
        // HbA1c is due too
        List<HealthRecord> records = List.of(record(HealthRecordType.HBA1C, LocalDate.of(2026, 10, 7)),
                                             record(HealthRecordType.EGFR, LocalDate.of(2026, 10, 7)),
                                             record(HealthRecordType.LDL, LocalDate.of(2026, 3, 1)),
                                             record(HealthRecordType.WEIGHT, LocalDate.of(2026, 12, 6)));

        LabVisitPlanner.LabVisit v = LabVisitPlanner.plan(records, OFFERED, TODAY);

        assertThat(v.lastVisit()).isEqualTo("2026-10-07");
        assertThat(v.nextVisit()).isEqualTo("2027-04-07");
        assertThat(v.status()).isEqualTo(LabVisitPlanner.VisitStatus.PLANNED);
        // eGFR is due 2027-10-07, at the following visit, so it is not in this package
        assertThat(v.tests()).extracting(LabVisitPlanner.BundledTest::type)
                             .containsExactly("HBA1C", "LDL");
    }

    @Test
    void overdueTestMakesTheVisitDueNowAndPullsInTestsDueBeforeTheFollowingOne() {
        List<HealthRecord> records = List.of(record(HealthRecordType.HBA1C, LocalDate.of(2026, 4, 1)),
                                             record(HealthRecordType.LDL, LocalDate.of(2026, 3, 1)),
                                             record(HealthRecordType.EGFR, LocalDate.of(2025, 11, 1)));

        LabVisitPlanner.LabVisit v = LabVisitPlanner.plan(records, OFFERED, TODAY);

        assertThat(v.status()).isEqualTo(LabVisitPlanner.VisitStatus.NOW);
        assertThat(v.nextVisit()).isEqualTo("2026-12-07");
        assertThat(v.tests()).extracting(LabVisitPlanner.BundledTest::type, LabVisitPlanner.BundledTest::reason)
                             .containsExactly(
                                     org.assertj.core.groups.Tuple.tuple("HBA1C", "zaległe od 2026-10-01"),
                                     org.assertj.core.groups.Tuple.tuple("LDL",
                                                                         "termin 2027-03-01 wypada przed kolejną wizytą"),
                                     org.assertj.core.groups.Tuple.tuple("EGFR", "zaległe od 2026-11-01"));
    }

    @Test
    void withoutAnyLabResultTheVisitIsDueTodayWithTheTrackedLabTests() {
        LabVisitPlanner.LabVisit v = LabVisitPlanner.plan(List.of(), OFFERED, TODAY);

        assertThat(v.lastVisit()).isNull();
        assertThat(v.nextVisit()).isEqualTo("2026-12-07");
        assertThat(v.status()).isEqualTo(LabVisitPlanner.VisitStatus.NOW);
        // home measurements (BP, weight) and doctor exams (eye) are never in the lab package
        assertThat(v.tests()).extracting(LabVisitPlanner.BundledTest::type)
                             .containsExactly("HBA1C", "LDL", "EGFR");
        assertThat(v.tests()).allMatch(t -> t.reason()
                                             .equals("nigdy nie wykonane"));
    }

    @Test
    void recentlyDoneHba1cIsNotRecommendedBeforeTheVisit() {
        List<HealthRecord> records = List.of(record(HealthRecordType.HBA1C, LocalDate.of(2026, 9, 7)),
                                             record(HealthRecordType.LDL, LocalDate.of(2026, 9, 7)),
                                             record(HealthRecordType.EGFR, LocalDate.of(2026, 9, 7)));

        LabVisitPlanner.LabVisit v = LabVisitPlanner.plan(records, OFFERED, TODAY);

        assertThat(v.nextVisit()).isEqualTo("2027-03-07");
        assertThat(v.status()).isEqualTo(LabVisitPlanner.VisitStatus.PLANNED);
        assertThat(LabVisitPlanner.describe(v)).isEqualTo("2027-03-07 (zaplanowana): HbA1c");
    }

    @Test
    void noTrackedLabTestGivesNoVisit() {
        LabVisitPlanner.LabVisit v = LabVisitPlanner.plan(List.of(), List.of("BP", "WEIGHT"), TODAY);

        assertThat(v.status()).isEqualTo(LabVisitPlanner.VisitStatus.NONE);
        assertThat(v.nextVisit()).isNull();
        assertThat(v.tests()).isEmpty();
    }
}
