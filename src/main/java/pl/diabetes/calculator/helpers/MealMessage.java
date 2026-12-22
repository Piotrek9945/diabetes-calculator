package pl.diabetes.calculator.helpers;

import pl.diabetes.calculator.bolus.BolusCalculator;
import pl.diabetes.calculator.bolus.BolusContext;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.MealFollowUpRule;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;

import java.util.ArrayList;
import java.util.List;

/**
 * The one reply style of the calculator apps (watch, phone, web, Home Assistant):
 * <pre>
 * ✅ Dodano posiłek                          (the header: what happened)
 * Podaj: 💉 2,3 IU
 *
 * Lista posiłków od ostatniego bolusa:
 * • 15 g chleb
 * 🌾 WW: 0,1
 * 🥩 WBT: 0,3
 *
 * 🧪 Sposób obliczenia: …
 * </pre>
 * The list holds the meals added after the last manual bolus ({@code bolus.MealsSinceBolus}), newest first like the
 * history. It is information only: the dose is the balance of all carbs and insulin on board (AD-20).
 */
public final class MealMessage {

    public static final String ADDED_HEADER = Emoji.TICK.getUnicode() + " Dodano posiłek";
    /** The prefix the apps look for in a reply that saved the meal but failed afterwards (watch, phone, controller). */
    public static final String ADDED_WITH_ERROR_PREFIX = Emoji.WARNING.getUnicode() + " Dodano posiłek";
    public static final String REMINDER_HEADER = Emoji.ALARM_CLOCK.getUnicode() + " Przypomnienie o podaniu insuliny";
    public static final String FOLLOW_UP_HEADER = Emoji.CHART_INCREASING.getUnicode()
                                                  + " Kontrola po posiłku: glukoza rośnie";
    public static final String STATE_HEADER = Emoji.FORK_AND_KNIFE_WITH_PLATE.getUnicode() + " Posiłki bez bolusa";
    static final String LIST_TITLE = "Lista posiłków od ostatniego bolusa:";
    static final String NO_MEALS = "Brak posiłków od ostatniego bolusa";

    private MealMessage() {
    }

    /**
     * @param header       first line(s), e.g. {@link #ADDED_HEADER}
     * @param dose         the dose to give, already formatted (without the unit); null = nothing worth giving (below
     *                     {@code meal-bolus-reminder.min-dose}): no dose, no calculation, only the list
     * @param extendedLine the AAPS extended carbs line of the meal, or null
     * @param foods        the meals to list
     * @param proposal     the calculation shown at the end, or null when there is none (without a dose only its
     *                     "no bolus now" glucose rule is shown)
     */
    public static String render(String header, String dose, String extendedLine, List<SingleFoodQueryResult> foods,
                                BolusProposal proposal) {
        List<String> response = new ArrayList<>();
        response.add(header);
        if (dose != null) {
            response.add("Podaj: " + Emoji.SYRINGE.getUnicode() + " " + dose + " IU");
            if (proposal != null && proposal.noBolusNow()) {
                response.add(Emoji.WARNING.getUnicode() + " " + proposal.safetyNote());
            }
            if (extendedLine != null) {
                response.add(extendedLine);
            }
            response.add("");
        } else if (proposal != null && proposal.noBolusNow()) {
            // no dose because of the glucose rule: say so, so the missing "Podaj" is not read as "no insulin needed"
            response.add(Emoji.WARNING.getUnicode() + " " + proposal.safetyNote());
            response.add("");
        }
        if (foods.isEmpty()) {
            response.add(NO_MEALS);
        } else {
            response.add(LIST_TITLE);
        }
        // newest first, like the history of the last 24 h (foods added in the same instant: the later one first)
        List<SingleFoodQueryResult> newestFirst = new ArrayList<>(foods.stream()
                .sorted(java.util.Comparator.comparing(SingleFoodQueryResult::getAddedAt))
                .toList());
        java.util.Collections.reverse(newestFirst);
        response.addAll(foodRows(newestFirst));
        if (dose != null && proposal != null) {
            response.add("");
            response.add(proposal.noBolusNow() ? BolusCalculator.lineOfUsualDose(proposal)
                                 : BolusCalculator.line(proposal));
        }
        return String.join(MessageResponseUtil.ENTER, response);
    }

    /**
     * The check after a big meal (AD-23): the dose, the rise and the loop's prediction, a note when the loop's
     * {@code insulinReq} made the dose smaller than the calculator's, then the calculator's arithmetic.
     */
    public static String followUp(BolusProposal proposal, MealFollowUpRule.Decision decision, LoopState loop) {
        List<String> response = new ArrayList<>();
        response.add(FOLLOW_UP_HEADER);
        response.add("Podaj: " + Emoji.SYRINGE.getUnicode() + " " + BolusCalculator.format(decision.dose()) + " IU");
        BolusContext c = proposal.context();
        response.add("BG %d: %s w 15 min, %s w 30 min; pętla przewiduje %d".formatted(
                c.bg(), signed(c.delta15()), signed(decision.rise30()), Math.round(loop.eventualBg())));
        if (decision.dose() < proposal.proposedDose()) {
            response.add("Dawka: mniejsza z kalkulatora (%s IU) i brakującej insuliny według pętli (%s IU)".formatted(
                    BolusCalculator.format(proposal.proposedDose()), BolusCalculator.format(decision.dose())));
        }
        response.add("");
        response.add(BolusCalculator.line(proposal));
        return String.join(MessageResponseUtil.ENTER, response);
    }

    private static String signed(Number value) {
        long rounded = Math.round(value.doubleValue());
        return (rounded > 0 ? "+" : "") + rounded;
    }

    /** {@code • food}, then its WW and WBT, for each food. */
    public static List<String> foodRows(List<SingleFoodQueryResult> foods) {
        List<String> rows = new ArrayList<>();
        for (SingleFoodQueryResult food : foods) {
            List<String> one = new ArrayList<>();
            SingleFoodQueryResult.addFoodItemRow(one, food.getCount(), food.getCountModifier(), food.getItem());
            rows.add(MessageResponseUtil.DOT + one.get(0));
            SingleFoodQueryResult.addCarbProteinFat(rows, food.getCarbEquivalent(), food.getProteinFatEquivalent());
        }
        return rows;
    }
}
