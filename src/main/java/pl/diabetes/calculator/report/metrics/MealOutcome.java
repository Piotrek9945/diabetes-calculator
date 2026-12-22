package pl.diabetes.calculator.report.metrics;

import java.util.List;

/**
 * What happened after one meal (0-5 h). Glucose in mg/dl, insulin in U, carbs in g.
 *
 * @param peakRise        highest reading in 0-3 h minus the starting value
 * @param lateRise        highest reading in 3-6 h minus the reading at 3 h (fat/protein effect)
 * @param insulinBolus    manual boluses from 30 min before to 5 h after the start
 * @param insulinLoopExtra temp basal above the plan plus SMB in the same window
 * @param prebolusMin     minutes from the first bolus to the meal start (positive = bolus before eating)
 * @param isolated        no other meal 2 h before or 4 h after
 * @param blockMeals      meals in this meal's block (meals less than 4 h apart are analysed together)
 * @param blockLead       the block's meal with the most carbs; settings hints count each block once through it
 * @param effectiveCarbs  this meal's share of the carbs that explain the block's insulin and glucose change
 *                        (Autotune-like, approximate)
 * @param carbRatio       the block's effective / logged carbs (&gt;1.3: under-counted carbs or IC too weak)
 * @param iobStart        insulin on board at the meal start (AAPS loop), U; null outside {@code report.loop-days}
 * @param cobStart        carbs still on board from earlier meals at the start (AAPS loop), g
 * @param wbt             protein-fat units of the meal (full, whatever part of them went to AAPS)
 * @param hypo6h          a reading below 70 in 0-6 h (extended carbs act longer than 5 h)
 * @param cobAtLow        AAPS COB at the first reading below 70 in 0-6 h, g; null without such a reading or loop data
 * @param maxCob6h        highest AAPS COB in 0-6 h, g; null without loop data
 */
public record MealOutcome(@com.fasterxml.jackson.annotation.JsonIgnore long startMillis, String time, String window, double carbs, double extendedCarbs,
                          List<String> foods, String source, Double energy, Integer gi, Integer startBg,
                          Integer peakRise, Integer minutesToPeak, Integer minBg, Integer bg4h, Integer lateRise,
                          boolean hypo, boolean hyper, Double insulinBolus, Double insulinLoopExtra,
                          Integer prebolusMin, boolean isolated, boolean snack, int blockMeals,
                          boolean blockLead, Double effectiveCarbs, Double carbRatio, Double iobStart,
                          Double cobStart, double wbt, boolean hypo6h, Double cobAtLow, Double maxCob6h) {
}
