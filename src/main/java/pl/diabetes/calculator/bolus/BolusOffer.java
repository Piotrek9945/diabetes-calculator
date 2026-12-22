package pl.diabetes.calculator.bolus;

import pl.diabetes.calculator.config.SnackSignalProperties;

import java.util.List;

/**
 * The bolus the watch offers after a food was added ({@code GET /bolus/offer}, docs §8.5, AD-26): the calculator's dose; with
 * snack signals in the last {@code snack-signal.window} the smaller of it and the one still safe when only a part of their
 * approximate grams was eaten.
 *
 * @param dose    IU, one decimal; null for {@code BLOCKED} and {@code UNAVAILABLE}
 * @param state   {@code OK} offer it; {@code NONE} below {@code snack-signal.min-dose}; {@code BLOCKED} the glucose rule says
 *                no bolus now; {@code UNAVAILABLE} data missing
 * @param message Polish text for the watch; null for a plain {@code OK}
 */
public record BolusOffer(Double dose, State state, String message) {

    public enum State { OK, NONE, BLOCKED, UNAVAILABLE }

    /** Without the steps the dose is still good enough; without anything else it is not offered. */
    private static final String OPTIONAL = "kroki";

    /** @param signalGrams the signals whose real amount is unknown (the last {@code snack-signal.window}), g */
    static BolusOffer of(BolusProposal proposal, MealBolusProperties bolus, SnackSignalProperties snack,
                        double signalGrams) {
        if (proposal == null) {
            return new BolusOffer(null, State.UNAVAILABLE, "Brak dawki z kalkulatora");
        }
        List<String> missing = proposal.context()
                                       .missing()
                                       .stream()
                                       .filter(m -> !OPTIONAL.equals(m))
                                       .toList();
        Double safe = BolusCalculator.safeDose(proposal, bolus, signalGrams, snack.getEatenShare(), snack.getSafeBg());
        if (!missing.isEmpty() || safe == null) {
            return new BolusOffer(null, State.UNAVAILABLE,
                                 "Brak danych" + (missing.isEmpty() ? "" : ": " + String.join(", ", missing)));
        }
        if (proposal.noBolusNow()) {
            return new BolusOffer(null, State.BLOCKED, proposal.safetyNote());
        }
        double dose = Math.round((signalGrams > 0 ? Math.min(proposal.proposedDose(), safe)
                : proposal.proposedDose()) * 10) / 10.0;
        if (dose < snack.getMinDose()) {
            return new BolusOffer(dose, State.NONE, "Bez bolusa, resztą zajmie się pętla");
        }
        double carbs = proposal.carbs();
        return new BolusOffer(dose, State.OK, signalGrams > 0 && carbs > signalGrams + 1
                ? "Obejmuje też wcześniejszy posiłek (%d g w działaniu)".formatted(Math.round(carbs)) : null);
    }
}
