package pl.diabetes.calculator.injection;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
public class InjectionSiteServiceTest {

    @Mock
    private InjectionRepository injectionRepository;

    @Mock
    private InjectionStatisticService statisticService;

    @Mock
    private BlockedIndexService blockedIndexService;

    @InjectMocks
    private InjectionSiteService injectionSiteService;

    @BeforeEach
    public void clearDraw() {
        InjectionSiteService.RECENTLY_SUGGESTED_LOCATION = null;
    }

    @Test
    public void problemGoesToTheLatestInfusionSetNotToASensor() {
        Injection set = injection(Area.LEFT_BELLY, 4, InjectionType.INFUSION_SET, LocalDateTime.now()
                                                                                              .minusDays(2));
        Injection sensor = injection(Area.LEFT_ARM, 1, InjectionType.SENSOR, LocalDateTime.now()
                                                                                        .minusDays(1));
        when(injectionRepository.findAllByOrderByDateDesc()).thenReturn(List.of(sensor, set));

        boolean marked = injectionSiteService.addInfusionSetProblem(InfusionSetProblem.INFUSION_SET_BIG_PAIN);

        assertThat(marked).isTrue();
        assertThat(set.getProblem()).isEqualTo(InfusionSetProblem.INFUSION_SET_BIG_PAIN);
        assertThat(sensor.getProblem()).isEqualTo(InfusionSetProblem.NORMALLY_USED);
        verify(injectionRepository).save(set);
    }

    @Test
    public void sensorProblemGoesToTheLatestSensor() {
        Injection set = injection(Area.LEFT_BELLY, 4, InjectionType.INFUSION_SET, LocalDateTime.now()
                                                                                              .minusDays(1));
        Injection sensor = injection(Area.LEFT_ARM, 1, InjectionType.SENSOR, LocalDateTime.now()
                                                                                        .minusDays(2));
        when(injectionRepository.findAllByOrderByDateDesc()).thenReturn(List.of(set, sensor));

        assertThat(injectionSiteService.addInfusionSetProblem(InfusionSetProblem.SENSOR_VEIN)).isTrue();

        assertThat(sensor.getProblem()).isEqualTo(InfusionSetProblem.SENSOR_VEIN);
        assertThat(set.getProblem()).isEqualTo(InfusionSetProblem.NORMALLY_USED);
        verify(injectionRepository).save(sensor);
    }

    @Test
    public void problemNamesAreParsedAndTheOldVeinIsTheInfusionSetVein() {
        assertThat(InfusionSetProblem.getEnum("sensor_big_pain")).isEqualTo(InfusionSetProblem.SENSOR_BIG_PAIN);
        assertThat(InfusionSetProblem.getEnum("VEIN")).isEqualTo(InfusionSetProblem.INFUSION_SET_VEIN);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> InfusionSetProblem.getEnum("UNSTICK"))
                                       .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                                               () -> injectionSiteService.addInfusionSetProblem(
                                                       InfusionSetProblem.NORMALLY_USED))
                                       .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void customProblemGoesToTheLatestInsertionOfTheTypeWithTextAndBlockDays() {
        Injection set = injection(Area.LEFT_BELLY, 4, InjectionType.INFUSION_SET, LocalDateTime.now()
                                                                                              .minusDays(1));
        when(injectionRepository.findAllByOrderByDateDesc()).thenReturn(List.of(set));

        assertThat(injectionSiteService.addCustomProblem(InjectionType.INFUSION_SET, "  krwawiło ", 45)).isTrue();

        assertThat(set.getProblem()).isEqualTo(InfusionSetProblem.CUSTOM);
        assertThat(set.getProblemText()).isEqualTo("krwawiło");
        assertThat(set.getProblemBlockDays()).isEqualTo(45);
        assertThat(InjectionSelector.blockDaysOf(set)).isEqualTo(45);
        assertThat(InjectionSelector.problemDescription(set)).isEqualTo("krwawiło");
    }

    @Test
    public void customProblemWithoutDaysDoesNotExtendTheNormalBlock() {
        Injection sensor = injection(Area.LEFT_ARM, 1, InjectionType.SENSOR, LocalDateTime.now());
        when(injectionRepository.findAllByOrderByDateDesc()).thenReturn(List.of(sensor));

        assertThat(injectionSiteService.addCustomProblem(InjectionType.SENSOR, "swędzi", null)).isTrue();

        assertThat(InjectionSelector.blockDaysOf(sensor)).isEqualTo(90);
        // a template after it replaces the text
        assertThat(injectionSiteService.addInfusionSetProblem(InfusionSetProblem.SENSOR_VEIN)).isTrue();
        assertThat(sensor.getProblemText()).isNull();
        assertThat(InjectionSelector.blockDaysOf(sensor)).isEqualTo(360);
    }

    @Test
    public void customProblemIsValidated() {
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> injectionSiteService.addCustomProblem(InjectionType.SENSOR, " ", 1))
                                       .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> injectionSiteService.addCustomProblem(InjectionType.SENSOR, "x", -1))
                                       .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> injectionSiteService.addCustomProblem(null, "x", 1))
                                       .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    public void removingAProblemClearsItAndTheBlockFallsBackToTheNormalOne() {
        Injection set = injection(Area.LEFT_BELLY, 4, InjectionType.INFUSION_SET, LocalDateTime.now());
        set.setProblem(InfusionSetProblem.INFUSION_SET_VEIN);
        when(injectionRepository.findById(set.getId())).thenReturn(java.util.Optional.of(set));

        assertThat(injectionSiteService.removeProblem(set.getId())).isTrue();

        assertThat(set.getProblem()).isEqualTo(InfusionSetProblem.NORMALLY_USED);
        assertThat(InjectionSelector.blockDaysOf(set)).isEqualTo(30);
        assertThat(injectionSiteService.removeProblem(java.util.UUID.randomUUID())).isFalse();
    }

    @Test
    public void siteProblemsListOnlyInsertionsOfThatSiteWithAProblem() {
        Injection withProblem = injection(Area.LEFT_BELLY, 4, InjectionType.INFUSION_SET, LocalDateTime.now());
        withProblem.setProblem(InfusionSetProblem.INFUSION_SET_BIG_PAIN);
        Injection clean = injection(Area.LEFT_BELLY, 4, InjectionType.SENSOR, LocalDateTime.now());
        Injection other = injection(Area.LEFT_BELLY, 5, InjectionType.INFUSION_SET, LocalDateTime.now());
        other.setProblem(InfusionSetProblem.INFUSION_SET_VEIN);
        when(injectionRepository.findAllByOrderByDateDesc()).thenReturn(List.of(withProblem, clean, other));

        var problems = injectionSiteService.getSiteProblems(Area.LEFT_BELLY, 4);

        assertThat(problems).hasSize(1);
        assertThat(problems.get(0).problem()).isEqualTo("Zakładając wkłucie poczułem duży ból");
        assertThat(problems.get(0).blockDays()).isEqualTo(180);
    }

    @Test
    public void drawingALocationSavesNothing() {
        when(injectionRepository.findAll()).thenReturn(List.of());

        assertThat(injectionSiteService.determineLocation(Area.LEFT_BELLY)).isPresent();

        verify(injectionRepository, never()).save(any());
        verify(injectionRepository, never()).saveAndFlush(any());
    }

    @Test
    public void noLocationWhenEverySiteIsBlocked() {
        List<Injection> all = new ArrayList<>();
        for (int i = 1; i <= 32; i++) {
            all.add(injection(Area.LEFT_BELLY, i, InjectionType.INFUSION_SET, LocalDateTime.now()));
        }
        when(injectionRepository.findAll()).thenReturn(all);

        assertThat(injectionSiteService.determineLocation(Area.LEFT_BELLY)).isEmpty();
        // another area has no blocks of its own
        assertThat(injectionSiteService.determineLocation(Area.RIGHT_BELLY)).isPresent();
    }

    @Test
    public void addInfusionSetSavesTheGivenSiteAndClosesThePreviousSet() {
        when(injectionRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        Injection saved = injectionSiteService.addInfusionSet(Area.RIGHT_BELLY, 7);

        assertThat(saved.getArea()).isEqualTo(Area.RIGHT_BELLY);
        assertThat(saved.getIndex()).isEqualTo(7);
        assertThat(saved.getInjectionType()).isEqualTo(InjectionType.INFUSION_SET);
        verify(statisticService).setAverageGlucoseOfLastInfusionSet();
    }

    @Test
    public void sensorAfterAnInfusionSetDoesNotReuseItsDraw() {
        when(injectionRepository.findAll()).thenReturn(List.of());
        when(injectionRepository.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        int index = injectionSiteService.determineLocation(Area.LEFT_BELLY)
                                      .orElseThrow();
        injectionSiteService.addInfusionSet(Area.LEFT_BELLY, index);

        assertThat(injectionSiteService.addSensorToRecentLocation()).isFalse();
        verify(injectionRepository, never()).save(any());
    }

    @Test
    public void sensorIsSavedAtTheRecentDraw() {
        when(injectionRepository.findAll()).thenReturn(List.of());
        int index = injectionSiteService.determineLocation(Area.LEFT_ARM)
                                      .orElseThrow();

        assertThat(injectionSiteService.addSensorToRecentLocation()).isTrue();
        ArgumentCaptor<Injection> captor = ArgumentCaptor.forClass(Injection.class);
        verify(injectionRepository).save(captor.capture());
        assertThat(captor.getValue()
                         .getInjectionType()).isEqualTo(InjectionType.SENSOR);
        assertThat(captor.getValue()
                         .getIndex()).isEqualTo(index);
        // a second call (e.g. a repeated webhook) adds nothing
        assertThat(injectionSiteService.addSensorToRecentLocation()).isFalse();
    }

    @Test
    public void blockedIndexesAreNeverDrawn() {
        when(injectionRepository.findAll()).thenReturn(List.of());
        java.util.Set<Integer> blocked = new java.util.HashSet<>(java.util.stream.IntStream.rangeClosed(1, 32)
                                                                                           .boxed()
                                                                                           .toList());
        blocked.remove(7);
        when(blockedIndexService.getBlocked(Area.LEFT_BELLY)).thenReturn(blocked);

        assertThat(injectionSiteService.determineLocation(Area.LEFT_BELLY)).contains(7);
        blocked.add(7);
        assertThat(injectionSiteService.determineLocation(Area.LEFT_BELLY)).isEmpty();
    }

    private static Injection injection(Area area, int index, InjectionType type, LocalDateTime date) {
        Injection injection = new Injection();
        injection.setId(java.util.UUID.randomUUID());
        injection.setArea(area);
        injection.setIndex(index);
        injection.setInjectionType(type);
        injection.setDate(date);
        return injection;
    }
}
