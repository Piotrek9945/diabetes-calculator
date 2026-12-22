package pl.diabetes.calculator.bolus;

import pl.diabetes.calculator.config.MealFollowUpProperties;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.report.data.LoopState;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;

/**
 * Whether the check after a big meal (AD-23) asks for an extra dose, and how much. All must hold:
 * <ul>
 *     <li>a proposal with the balance, not blocked by a glucose rule, with at least {@code minCarbsInAction} g of
 *     carbs in action;</li>
 *     <li>glucose at least {@code minBg}, risen at least {@code minRise15} over 15 min and {@code minRise30} over 30 min
 *     (a steady rise, not a wobble);</li>
 *     <li>no reading below {@code lowBg} within {@code noLowWithin} (a rebound after a hypo is no meal to follow up);</li>
 *     <li>the newest loop run expects at least {@code minEventualBg} and sees insulin missing ({@code insulinReq} > 0):
 *     the loop counts the insulin on board, so it knows when glucose is about to fall (15.12.2026 14:37: 182 and
 *     rising, eventualBG 88, then 56);</li>
 *     <li>the dose, the smaller of the calculator's and the loop's {@code insulinReq}, at least {@code minDose}.</li>
 * </ul>
 * Replayed on 20 days of CGM and loop runs (to 18.12.2026): 10 checks, 9 followed by a peak above 180, none by a
 * hypo.
 */
public final class MealFollowUpRule {

    private static final long MIN = 60_000L;
    private static final long RISE30_TOLERANCE = 3 * MIN;

    private MealFollowUpRule() {
    }

    /**
     * @param send      send the notification
     * @param dose      the dose to give, IU (0 when not notified)
     * @param reason    {@code wysłano}, or why not (Polish, for the log and table {@code meal_follow_up})
     * @param rise30    glucose change over 30 min, mg/dl; null without the readings
     * @param lowestBg  lowest reading within {@code noLowWithin}; null without readings
     */
    public record Decision(boolean send, double dose, String reason, Integer rise30, Integer lowestBg) {
    }

    /**
     * @param proposal the dose now (null when there is none)
     * @param glucose  CGM readings of at least {@code noLowWithin} before {@code now}
     * @param loop     the newest loop run, null when none is recent
     */
    public static Decision decide(BolusProposal proposal, List<GlucoseEntry> glucose, LoopState loop,
                                  MealFollowUpProperties p, Instant now) {
        Integer rise30 = rise30(glucose);
        Integer lowest = lowest(glucose, now.toEpochMilli() - p.getNoLowWithin()
                                                                .toMillis());
        if (proposal == null || proposal.context()
                                        .balance() == null) {
            return no("brak dawki (brak danych)", rise30, lowest);
        }
        BolusContext c = proposal.context();
        if (proposal.noBolusNow()) {
            return no("teraz bez bolusa: " + proposal.safetyNote(), rise30, lowest);
        }
        double carbs = c.balance()
                        .carbs();
        if (carbs < p.getMinCarbsInAction()) {
            return no("węglowodany w działaniu %d g < %d g".formatted(Math.round(carbs),
                                                                     Math.round(p.getMinCarbsInAction())),
                      rise30, lowest);
        }
        if (c.bg() == null || c.bg() < p.getMinBg()) {
            return no("BG %s < %d".formatted(c.bg() == null ? "brak" : c.bg(), Math.round(p.getMinBg())), rise30,
                      lowest);
        }
        if (c.delta15() == null || c.delta15() < p.getMinRise15()) {
            return no("wzrost w 15 min %s < %d".formatted(c.delta15() == null ? "brak" : Math.round(c.delta15()),
                                                          Math.round(p.getMinRise15())), rise30, lowest);
        }
        if (rise30 == null || rise30 < p.getMinRise30()) {
            return no("wzrost w 30 min %s < %d".formatted(rise30 == null ? "brak" : rise30,
                                                          Math.round(p.getMinRise30())), rise30, lowest);
        }
        if (lowest != null && lowest < p.getLowBg()) {
            return no("hipo %d mg/dl w ostatnich %d h".formatted(lowest, p.getNoLowWithin()
                                                                         .toHours()), rise30, lowest);
        }
        if (loop == null || loop.eventualBg() == null || loop.insulinReq() == null) {
            return no("brak pętli (eventualBG, insulinReq)", rise30, lowest);
        }
        if (loop.eventualBg() < p.getMinEventualBg()) {
            return no("pętla przewiduje %d < %d".formatted(Math.round(loop.eventualBg()),
                                                           Math.round(p.getMinEventualBg())), rise30, lowest);
        }
        if (loop.insulinReq() <= 0) {
            return no("pętla nie widzi brakującej insuliny", rise30, lowest);
        }
        double dose = round(Math.min(proposal.proposedDose(), loop.insulinReq()));
        if (dose < p.getMinDose()) {
            return no("dawka %s < %s IU".formatted(BolusCalculator.format(dose), BolusCalculator.format(p.getMinDose())),
                      rise30, lowest);
        }
        return new Decision(true, dose, "wysłano", rise30, lowest);
    }

    /** The newest reading minus the one 27-33 min before it; null without both. */
    static Integer rise30(List<GlucoseEntry> glucose) {
        List<GlucoseEntry> valid = glucose.stream()
                                          .filter(e -> e.getSgv() != null && e.getSgv() > 0)
                                          .sorted(Comparator.comparingLong(GlucoseEntry::getDate))
                                          .toList();
        if (valid.isEmpty()) {
            return null;
        }
        GlucoseEntry newest = valid.get(valid.size() - 1);
        long target = newest.getDate() - 30 * MIN;
        return valid.stream()
                    .filter(e -> Math.abs(e.getDate() - target) <= RISE30_TOLERANCE)
                    .min(Comparator.comparingLong(e -> Math.abs(e.getDate() - target)))
                    .map(e -> newest.getSgv() - e.getSgv())
                    .orElse(null);
    }

    private static Integer lowest(List<GlucoseEntry> glucose, long since) {
        return glucose.stream()
                      .filter(e -> e.getSgv() != null && e.getSgv() > 0 && e.getDate() >= since)
                      .map(GlucoseEntry::getSgv)
                      .min(Integer::compare)
                      .orElse(null);
    }

    private static Decision no(String reason, Integer rise30, Integer lowest) {
        return new Decision(false, 0, reason, rise30, lowest);
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
