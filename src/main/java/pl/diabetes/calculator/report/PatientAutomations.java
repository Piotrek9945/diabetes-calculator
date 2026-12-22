package pl.diabetes.calculator.report;

import pl.diabetes.calculator.model.entity.Automation;

import java.util.List;

/**
 * The AndroidAPS automations that are on now, from the "Automatyzacje" tile (table {@code automation}), as short
 * Polish lines for the report agents: "Niska glikemia – gdy BG &lt; 80 i spada → cel 120 mg/dl na 30 min (od
 * 2026-11-01)".
 */
public final class PatientAutomations {

    /** Said when nothing is entered: it does not mean there are no automations, the agent may ask once. */
    public static final String NONE = "brak wpisanych w kafelku „Automatyzacje”";

    private PatientAutomations() {
    }

    /** The active entries, newest first as given. */
    public static List<String> active(List<Automation> all) {
        if (all == null) {
            return List.of();
        }
        return all.stream()
                  .filter(Automation::activeNow)
                  .map(PatientAutomations::line)
                  .toList();
    }

    /** The active entries, or {@link #NONE}. */
    public static Object describe(List<Automation> all) {
        List<String> lines = active(all);
        return lines.isEmpty() ? NONE : lines;
    }

    static String line(Automation a) {
        StringBuilder b = new StringBuilder(a.getName());
        if (a.getRule() != null && !a.getRule()
                                     .isBlank()) {
            b.append(" – ")
             .append(a.getRule()
                      .trim());
        }
        if (a.getSince() != null) {
            b.append(" (od ")
             .append(a.getSince())
             .append(')');
        }
        return b.toString();
    }
}
