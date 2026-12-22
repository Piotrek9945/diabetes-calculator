package pl.diabetes.calculator.report;

import pl.diabetes.calculator.model.entity.Supplement;
import pl.diabetes.calculator.report.health.SupplementEffectAnalyzer;

import java.util.List;

/**
 * The medicines and supplements the user takes now, from the "Suplementy i leki" tile (table {@code supplement}),
 * as short Polish lines for the report agents' {@code <pacjent>}: "Ebivol 5mg 0,5 tabl. – 1x dziennie koło 22:00
 * (od 2022-01-01)".
 */
public final class PatientMedications {

    /** Said when nothing is entered: the agent may ask once. */
    public static final String NONE = "brak wpisanych w kafelku „Suplementy i leki”";

    private PatientMedications() {
    }

    /** Active entries of {@code kind} ({@link Supplement#MEDICATION} or {@link Supplement#SUPPLEMENT}). */
    public static List<String> active(List<Supplement> all, String kind) {
        if (all == null) {
            return List.of();
        }
        return all.stream()
                  .filter(s -> kind.equals(s.getKind()) && SupplementEffectAnalyzer.activeNow(s))
                  .map(PatientMedications::line)
                  .toList();
    }

    /** The active entries of {@code kind}, or {@link #NONE}. */
    public static Object describe(List<Supplement> all, String kind) {
        List<String> lines = active(all, kind);
        return lines.isEmpty() ? NONE : lines;
    }

    static String line(Supplement s) {
        StringBuilder b = new StringBuilder(s.getName());
        if (s.getDose() != null) {
            String dose = s.getDose() == Math.rint(s.getDose()) ? String.valueOf(s.getDose()
                                                                                   .longValue())
                    : String.valueOf(s.getDose())
                            .replace('.', ',');
            b.append(' ')
             .append(dose);
            if (s.getUnit() != null && !s.getUnit()
                                         .isBlank()) {
                b.append(' ')
                 .append(s.getUnit());
            }
        }
        if (s.getRoutine() != null && !s.getRoutine()
                                        .isBlank()) {
            b.append(" – ")
             .append(s.getRoutine());
        }
        if (s.getSince() != null) {
            b.append(" (od ")
             .append(s.getSince())
             .append(')');
        }
        return b.toString();
    }
}
