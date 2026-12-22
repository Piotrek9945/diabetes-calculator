package pl.diabetes.calculator.bolus;

/**
 * One meal bolus proposal and its terms ({@link BolusCalculator}), U unless noted.
 *
 * @param carbs              carbs behind the meal part, g: the balance's carbs in action, or the request's own when the
 *                           treatments could not be read
 * @param requestCarbs       carbs added by the request (0 for the reminder and the meal view), g
 * @param fullMealDose       the carb need, U ({@code carbs / IC} weighted by the insulin curve)
 * @param fraction           part of it given at once (meal window)
 * @param iobPart            insulin on board taken off: bolus IOB + basal IOB (not below 0)
 * @param safetyFactor       1, the falling factor, or 0 (no bolus now)
 * @param safetyNote         why the safety rule applied, null when it did not
 * @param activityFactor     the meal part's activity factor (steps of the last hour), 1 = none
 * @param doseIgnoringSafety the dose without the glucose safety factor ("as usual")
 * @param correctionIsf      the ISF of the correction and the trend, mg/dl/U; null without one
 */
public record BolusProposal(String window, double carbs, double requestCarbs, double fullMealDose, double fraction,
                            double mealPart, double correction, double trend, double iobPart, double safetyFactor,
                            String safetyNote, double proposedDose, BolusContext context, double activityFactor,
                            double doseIgnoringSafety, Double correctionIsf) {

    /** True when the glucose rule cancels the dose (0 now, whatever the meal needs). */
    public boolean noBolusNow() {
        return safetyFactor == 0 && safetyNote != null;
    }

    /**
     * The meal part not yet covered by insulin on board, without the correction and the trend (the loop's job). The
     * reminder decides on this: those two terms change between the reply and the check 5 min later.
     */
    public double mealDoseNotCovered() {
        return Math.max(0, mealPart - iobPart);
    }

    /** The dose the replies show: the usual one, also when the glucose rule cancels it (the warning says so). */
    public double shownDose() {
        return noBolusNow() ? doseIgnoringSafety : proposedDose;
    }
}
