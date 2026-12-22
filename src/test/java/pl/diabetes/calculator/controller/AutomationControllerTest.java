package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.model.entity.Automation;
import pl.diabetes.calculator.repository.AutomationRepository;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AutomationControllerTest {

    private final AutomationRepository repository = mock(AutomationRepository.class);
    private final AutomationController controller = new AutomationController(repository);

    AutomationControllerTest() {
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static Automation stored(LocalDate since) {
        Automation a = new Automation();
        a.setId(UUID.randomUUID());
        a.setName("Niska glikemia");
        a.setRule("gdy BG < 80 → cel 120");
        a.setSince(since);
        return a;
    }

    @Test
    void addsAnActiveAutomationStartingToday() {
        var response = controller.add(new AutomationController.AutomationRequest(" Noc ", " po 23:00 → cel 110 ", null,
                                                                                 null));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(201);
        var body = (AutomationController.AutomationResponse) response.getBody();
        assertThat(body.name()).isEqualTo("Noc");
        assertThat(body.rule()).isEqualTo("po 23:00 → cel 110");
        assertThat(body.since()).isEqualTo(LocalDate.now()
                                                    .toString());
        assertThat(body.active()).isTrue();
    }

    @Test
    void rejectsBadInput() {
        assertThat(AutomationController.validate(new AutomationController.AutomationRequest("", "x", null, null)))
                .isNotNull();
        assertThat(AutomationController.validate(new AutomationController.AutomationRequest("x", " ", null, null)))
                .isNotNull();
        assertThat(AutomationController.validate(new AutomationController.AutomationRequest(
                "x", "y".repeat(AutomationController.MAX_RULE + 1), null, null))).isNotNull();
        assertThat(AutomationController.validate(new AutomationController.AutomationRequest(
                "x", "y", LocalDate.now()
                                   .plusDays(1), null))).isNotNull();
        assertThat(AutomationController.validate(new AutomationController.AutomationRequest("x", "y", null,
                                                                                            null))).isNull();
    }

    @Test
    void changeEndsTheOldPeriodTheDayBeforeAndStartsANewOne() {
        Automation old = stored(LocalDate.of(2026, 1, 1));
        when(repository.findById(old.getId())).thenReturn(Optional.of(old));

        var response = controller.change(old.getId(), new AutomationController.ChangeRequest(
                "gdy BG < 90 → cel 130", LocalDate.of(2026, 6, 1)));

        ArgumentCaptor<Automation> saved = ArgumentCaptor.forClass(Automation.class);
        verify(repository, times(2)).save(saved.capture());
        assertThat(saved.getAllValues()
                        .get(0)
                        .getUntil()).isEqualTo(LocalDate.of(2026, 5, 31));
        assertThat(saved.getAllValues()
                        .get(0)
                        .isActive()).isFalse();
        Automation next = saved.getAllValues()
                               .get(1);
        assertThat(next.getName()).isEqualTo("Niska glikemia");
        assertThat(next.getRule()).isEqualTo("gdy BG < 90 → cel 130");
        assertThat(next.getSince()).isEqualTo(LocalDate.of(2026, 6, 1));
        assertThat(response.getStatusCode()
                           .value()).isEqualTo(200);
        assertThat(controller.change(old.getId(), new AutomationController.ChangeRequest("x", LocalDate.of(2025, 12, 1)))
                             .getStatusCode()
                             .value()).isEqualTo(400);
    }

    @Test
    void stopEndsThePeriodAndRefusesAnEndBeforeTheStart() {
        Automation a = stored(LocalDate.of(2026, 3, 1));
        when(repository.findById(a.getId())).thenReturn(Optional.of(a));

        assertThat(controller.stop(a.getId(), new AutomationController.StopRequest(LocalDate.of(2026, 2, 1)))
                             .getStatusCode()
                             .value()).isEqualTo(400);
        var response = controller.stop(a.getId(), new AutomationController.StopRequest(LocalDate.of(2026, 4, 1)));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(200);
        assertThat(a.getUntil()).isEqualTo(LocalDate.of(2026, 4, 1));
        assertThat(a.activeNow()).isFalse();
    }
}
