package pl.diabetes.calculator.bolus;

import java.time.Instant;
import java.util.List;

/**
 * The dose to give now in a compact form for a watch face or a widget ({@code GET /bolus/now}).
 *
 * @param dose       the dose, IU, one decimal: the proposed one for {@code OK}, {@code NONE} and {@code NO_BG}, the usual one
 *                   (before the glucose rule) for {@code BLOCKED}; null for {@code UNAVAILABLE}
 * @param state      {@code OK} give it; {@code NONE} below {@code meal-bolus-reminder.min-dose}; {@code BLOCKED} the
 *                   glucose rule says no bolus now; {@code NO_BG} a dose was computed but there is no fresh CGM reading,
 *                   so the glucose rule and the correction were not applied; {@code UNAVAILABLE} no proposal (switched
 *                   off or data missing)
 * @param readingAt  epoch ms of the CGM reading the dose was computed from; null without one
 * @param computedAt epoch ms of the computation
 * @param bg         the glucose of that reading, mg/dl; null without one
 * @param delta15    its change over 15 min, mg/dl; null when unknown
 * @param reduced    true when the glucose rule only shrank the dose (low and falling), it is not cancelled
 * @param missing    inputs that could not be read or were too old, other than the CGM ("pętla", "profil", ...): the dose
 *                   comes from poorer data
 */
public record BolusNow(Double dose, State state, Long readingAt, long computedAt, Integer bg, Double delta15,
                       boolean reduced, List<String> missing) {

    public enum State { OK, NONE, BLOCKED, NO_BG, UNAVAILABLE }

    /** The same "is it due" rule as the meal replies ({@code shownDose() >= min-dose}). */
    public static BolusNow of(BolusProposal proposal, double minDose, Instant now) {
        if (proposal == null) {
            return new BolusNow(null, State.UNAVAILABLE, null, now.toEpochMilli(), null, null, false, List.of());
        }
        BolusContext c = proposal.context();
        List<String> all = c == null || c.missing() == null ? List.of() : c.missing();
        boolean noBg = all.contains("CGM");
        double shown = proposal.shownDose();
        State state = shown < minDose ? State.NONE
                : proposal.noBolusNow() ? State.BLOCKED
                : noBg ? State.NO_BG : State.OK;
        Instant bgAt = c == null ? null : c.bgAt();
        boolean reduced = proposal.safetyFactor() > 0 && proposal.safetyFactor() < 1;
        return new BolusNow(Math.round(shown * 10) / 10.0, state, bgAt == null ? null : bgAt.toEpochMilli(),
                            now.toEpochMilli(), c == null ? null : c.bg(), c == null ? null : c.delta15(), reduced,
                            all.stream().filter(m -> !m.equals("CGM")).toList());
    }
}
