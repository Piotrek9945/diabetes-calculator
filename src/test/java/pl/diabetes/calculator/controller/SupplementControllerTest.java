package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.model.entity.Supplement;
import pl.diabetes.calculator.model.entity.SupplementDecision;
import pl.diabetes.calculator.report.SupplementRecommendationService;
import pl.diabetes.calculator.repository.SupplementDecisionRepository;
import pl.diabetes.calculator.repository.SupplementRepository;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SupplementControllerTest {

    private final SupplementRepository repository = mock(SupplementRepository.class);
    private final SupplementDecisionRepository decisions = mock(SupplementDecisionRepository.class);
    private final SupplementRecommendationService recommendations = mock(SupplementRecommendationService.class);
    private final SupplementController controller = new SupplementController(repository, decisions,
                                                                             recommendations);

    SupplementControllerTest() {
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(decisions.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void addsOwnSupplementWithDefaults() {
        var response = controller.add(new SupplementController.SupplementRequest(null, " Magnez ", 200.0, "mg", null,
                                                                                 null, null, null));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(201);
        var body = (SupplementController.SupplementResponse) response.getBody();
        assertThat(body.name()).isEqualTo("Magnez");
        assertThat(body.kind()).isEqualTo(Supplement.SUPPLEMENT);
        assertThat(body.source()).isEqualTo(Supplement.OWN);
        assertThat(body.since()).isEqualTo(LocalDate.now()
                                                    .toString());
        assertThat(body.active()).isTrue();
    }

    @Test
    void rejectsBadInput() {
        assertThat(SupplementController.validate(new SupplementController.SupplementRequest(null, "", null, null,
                                                                                             null, null, null,
                                                                                             null))).isNotNull();
        assertThat(SupplementController.validate(new SupplementController.SupplementRequest("PILL", "x", null, null,
                                                                                             null, null, null,
                                                                                             null))).isNotNull();
        assertThat(SupplementController.validate(new SupplementController.SupplementRequest(null, "x", -1.0, null,
                                                                                             null, null, null,
                                                                                             null))).isNotNull();
        assertThat(SupplementController.validate(new SupplementController.SupplementRequest(
                null, "x", null, null, null, LocalDate.now()
                                                       .plusDays(1), null, null))).isNotNull();
    }

    @Test
    void doseChangeEndsTheOldPeriodAndStartsANewOne() {
        Supplement old = new Supplement();
        old.setId(UUID.randomUUID());
        old.setKind(Supplement.SUPPLEMENT);
        old.setName("Witamina D3");
        old.setDose(2000.0);
        old.setUnit("IU");
        old.setRoutine("rano");
        old.setSince(LocalDate.of(2026, 1, 1));
        old.setSource(Supplement.OWN);
        when(repository.findById(old.getId())).thenReturn(Optional.of(old));

        var response = controller.changeDose(old.getId(), new SupplementController.DoseChangeRequest(
                1000.0, null, null, LocalDate.of(2026, 6, 1)));

        ArgumentCaptor<Supplement> saved = ArgumentCaptor.forClass(Supplement.class);
        verify(repository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()
                        .get(0)
                        .getUntil()).isEqualTo(LocalDate.of(2026, 5, 31));
        assertThat(saved.getAllValues()
                        .get(0)
                        .isActive()).isFalse();
        Supplement next = saved.getAllValues()
                               .get(1);
        assertThat(next.getDose()).isEqualTo(1000.0);
        assertThat(next.getUnit()).isEqualTo("IU");
        assertThat(next.getRoutine()).isEqualTo("rano");
        assertThat(next.getSince()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(response.getStatusCode()
                           .value()).isEqualTo(200);
        assertThat(controller.changeDose(old.getId(), new SupplementController.DoseChangeRequest(
                1000.0, null, null, LocalDate.of(2025, 12, 1)))
                             .getStatusCode()
                             .value()).isEqualTo(400);
    }

    @Test
    void stopEndsThePeriod() {
        Supplement s = new Supplement();
        s.setId(UUID.randomUUID());
        s.setName("Magnez");
        s.setSince(LocalDate.of(2026, 1, 1));
        when(repository.findById(s.getId())).thenReturn(Optional.of(s));

        controller.stop(s.getId(), new SupplementController.StopRequest(LocalDate.of(2026, 3, 1)));

        assertThat(s.getUntil()).isEqualTo(LocalDate.of(2026, 3, 1));
        assertThat(s.isActive()).isFalse();
        assertThat(s.monthsTaken(LocalDate.of(2026, 12, 1))).isEqualTo(2);
    }

    @Test
    void decisionIsStoredAndReplacesTheOldOne() {
        UUID report = UUID.randomUUID();
        SupplementDecision existing = new SupplementDecision();
        existing.setDecision(SupplementDecision.LATER);
        when(decisions.findFirstByReportIdAndRecommendationNameIgnoreCase(report, "witamina D3"))
                .thenReturn(Optional.of(existing));
        when(recommendations.nutrientOf(any(), anyString())).thenReturn(Optional.of("witamina D"));

        var ok = controller.decide(report, new SupplementController.DecisionRequest(" witamina D3 ", "declined",
                                                                                    " jem ryby ", null));
        var bad = controller.decide(report, new SupplementController.DecisionRequest("x", "MAYBE", null, null));

        assertThat(ok.getStatusCode()
                     .value()).isEqualTo(200);
        assertThat(existing.getDecision()).isEqualTo(SupplementDecision.DECLINED);
        assertThat(existing.getReason()).isEqualTo("jem ryby");
        assertThat(existing.getNutrient()).isEqualTo("witamina D");
        assertThat(bad.getStatusCode()
                      .value()).isEqualTo(400);
    }
}
