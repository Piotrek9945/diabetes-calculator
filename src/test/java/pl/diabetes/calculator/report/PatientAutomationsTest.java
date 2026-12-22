package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.Automation;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PatientAutomationsTest {

    private static Automation automation(String name, String rule, LocalDate since, LocalDate until) {
        Automation a = new Automation();
        a.setName(name);
        a.setRule(rule);
        a.setSince(since);
        a.setUntil(until);
        return a;
    }

    @Test
    void listsOnlyActiveAutomationsWithTheirRuleAndStart() {
        var on = automation("Niska glikemia", "gdy BG < 80 i spada → cel 120 mg/dl na 30 min",
                            LocalDate.of(2026, 11, 1), null);
        var stopped = automation("Noc", "po 23:00 → cel 110", LocalDate.of(2026, 10, 1), LocalDate.of(2026, 11, 30));

        assertThat(PatientAutomations.describe(List.of(on, stopped))).isEqualTo(
                List.of("Niska glikemia – gdy BG < 80 i spada → cel 120 mg/dl na 30 min (od 2026-11-01)"));
    }

    @Test
    void saysNothingIsEnteredWhenThereAreNoActiveOnes() {
        assertThat(PatientAutomations.describe(List.of())).isEqualTo(PatientAutomations.NONE);
        assertThat(PatientAutomations.describe(null)).isEqualTo(PatientAutomations.NONE);
    }
}
