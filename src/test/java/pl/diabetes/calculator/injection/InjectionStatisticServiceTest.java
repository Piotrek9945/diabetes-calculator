package pl.diabetes.calculator.injection;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class InjectionStatisticServiceTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 7, 12, 0);

    private final InjectionStatisticService service = new InjectionStatisticService(null, null);

    @Test
    void sensorsAreCountedSeparatelyAndDoNotSkewSetStatistics() {
        List<Injection> all = List.of(
                injection(Area.LEFT_BELLY, 5, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED, 60, 130),
                injection(Area.LEFT_BELLY, 5, InjectionType.INFUSION_SET, InfusionSetProblem.INFUSION_SET_VEIN, 50, null),
                injection(Area.LEFT_BELLY, 5, InjectionType.SENSOR, InfusionSetProblem.NORMALLY_USED, 10, null));

        InjectionResponse row = service.getInjectionHistory(all, NOW)
                                       .get(0);

        assertThat(row.getRecordCount()).isEqualTo(2);
        assertThat(row.getSensorCount()).isEqualTo(1);
        assertThat(row.getAvgGlucose()).isEqualTo(130);
        assertThat(row.getProblems()).containsExactly("1 x Zakładając wkłucie trafiłem w żyłę");
        assertThat(row.getLastUsed()).isEqualTo(NOW.minusDays(10));
        // the vein (50 days ago, 360 days) blocks longer than the sensor (10 days ago, 90 days)
        assertThat(row.getBlockedUntil()).isEqualTo(NOW.minusDays(50)
                                                       .plusDays(360));
        assertThat(row.getBlockReason()).isEqualTo("Zakładając wkłucie trafiłem w żyłę (360 dni)");
    }

    @Test
    void blockReasonNamesTheInsertionThatBlocksLongest() {
        List<Injection> all = List.of(
                injection(Area.LEFT_BELLY, 1, InjectionType.SENSOR, InfusionSetProblem.NORMALLY_USED, 10, null),
                injection(Area.LEFT_BELLY, 2, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED, 3, null),
                injection(Area.LEFT_BELLY, 3, InjectionType.INFUSION_SET, InfusionSetProblem.INFUSION_SET_BIG_PAIN, 20,
                          null),
                injection(Area.LEFT_BELLY, 4, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED, 40, null));

        List<InjectionResponse> rows = service.getInjectionHistory(all, NOW);

        assertThat(rows).extracting(InjectionResponse::getBlockReason)
                        .containsExactly("sensor (90 dni)", "zestaw infuzyjny (30 dni)", "Zakładając wkłucie poczułem duży ból (180 dni)", null);
    }

    @Test
    void customProblemShowsItsTextAndBlocksForItsDaysUnlessAnotherInsertionBlocksLonger() {
        Injection custom = injection(Area.LEFT_BELLY, 6, InjectionType.INFUSION_SET, InfusionSetProblem.CUSTOM, 10, null);
        custom.setProblemText("krwawiło");
        custom.setProblemBlockDays(100);

        InjectionResponse row = service.getInjectionHistory(List.of(custom), NOW)
                                       .get(0);

        assertThat(row.getProblems()).containsExactly("1 x krwawiło");
        assertThat(row.getBlockedUntil()).isEqualTo(NOW.minusDays(10)
                                                       .plusDays(100));
        assertThat(row.getBlockReason()).isEqualTo("krwawiło (100 dni)");

        // after the problem is removed the normal 30 days apply (10 days ago: still blocked, 20 left)
        custom.setProblem(InfusionSetProblem.NORMALLY_USED);
        custom.setProblemText(null);
        custom.setProblemBlockDays(null);
        row = service.getInjectionHistory(List.of(custom), NOW)
                     .get(0);
        assertThat(row.getBlockedUntil()).isEqualTo(NOW.minusDays(10)
                                                       .plusDays(30));
        assertThat(row.getProblems()).isEmpty();
    }

    @Test
    void siteIsFreeWhenEveryInsertionIsOldEnough() {
        List<Injection> all = List.of(
                injection(Area.RIGHT_BELLY, 3, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED, 31, null));

        InjectionResponse row = service.getInjectionHistory(all, NOW)
                                       .get(0);

        assertThat(row.getBlockedUntil()).isNull();
        assertThat(row.getAvgGlucose()).isNull();
        assertThat(row.getProblems()).isEmpty();
    }

    @Test
    void rowsAreOrderedByAreaAndIndexWithoutAnUpperIndexLimit() {
        List<Injection> all = List.of(
                injection(Area.RIGHT_BELLY, 1, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED, 1, null),
                injection(Area.LEFT_BELLY, 70, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED, 1, null),
                injection(Area.LEFT_BELLY, 2, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED, 1, null));

        List<InjectionResponse> rows = service.getInjectionHistory(all, NOW);

        assertThat(rows).extracting(InjectionResponse::getArea, InjectionResponse::getIndex)
                        .containsExactly(org.assertj.core.groups.Tuple.tuple(Area.LEFT_BELLY, 2),
                                         org.assertj.core.groups.Tuple.tuple(Area.LEFT_BELLY, 70),
                                         org.assertj.core.groups.Tuple.tuple(Area.RIGHT_BELLY, 1));
    }

    @Test
    void insertionsOlderThan36MonthsAreLeftOut() {
        Injection old = injection(Area.LEFT_BELLY, 8, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED,
                                  0, 200);
        old.setDate(NOW.minusMonths(36)
                       .minusDays(1));
        Injection recent = injection(Area.LEFT_BELLY, 8, InjectionType.INFUSION_SET, InfusionSetProblem.NORMALLY_USED,
                                     100, 130);
        Injection twoAndHalfYears = injection(Area.LEFT_BELLY, 9, InjectionType.INFUSION_SET,
                                              InfusionSetProblem.NORMALLY_USED, 0, 180);
        twoAndHalfYears.setDate(NOW.minusMonths(30));
        Injection onlyOld = injection(Area.LEFT_BELLY, 10, InjectionType.INFUSION_SET,
                                      InfusionSetProblem.NORMALLY_USED, 0, 180);
        onlyOld.setDate(NOW.minusMonths(37));

        List<InjectionResponse> rows = service.getInjectionHistory(List.of(old, recent, twoAndHalfYears, onlyOld), NOW);

        assertThat(rows).extracting(InjectionResponse::getIndex)
                        .containsExactly(8, 9);
        assertThat(rows.get(0)
                       .getRecordCount()).isEqualTo(1);
        assertThat(rows.get(0)
                       .getAvgGlucose()).isEqualTo(130);
    }

    private static Injection injection(Area area, int index, InjectionType type, InfusionSetProblem problem,
                                       int daysAgo, Integer avg) {
        Injection injection = new Injection();
        injection.setArea(area);
        injection.setIndex(index);
        injection.setInjectionType(type);
        injection.setProblem(problem);
        injection.setDate(NOW.minusDays(daysAgo));
        injection.setAvgGlucose(avg);
        return injection;
    }

    @Test
    void sensorProblemsAreCountedAndBlockTheSite() {
        List<Injection> all = List.of(
                injection(Area.LEFT_BELLY, 7, InjectionType.SENSOR, InfusionSetProblem.SENSOR_VEIN, 100, null),
                injection(Area.LEFT_BELLY, 8, InjectionType.SENSOR, InfusionSetProblem.SENSOR_SMALL_PAIN, 10, null));

        List<InjectionResponse> rows = service.getInjectionHistory(all, NOW);

        assertThat(rows.get(0).getProblems()).containsExactly("1 x Zakładając sensor trafiłem w żyłę");
        // 100 days ago: a normal sensor would be free after 90 days, a vein blocks 360
        assertThat(rows.get(0).getBlockReason()).isEqualTo("Zakładając sensor trafiłem w żyłę (360 dni)");
        // a small pain keeps the normal 90 days
        assertThat(rows.get(1).getBlockReason()).isEqualTo("Zakładając sensor poczułem mały ból (90 dni)");
    }
}
