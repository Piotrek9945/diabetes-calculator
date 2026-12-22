package pl.diabetes.calculator.bolus;

import java.util.ArrayList;
import java.util.List;

/**
 * The context-aware meal bolus as a balance (AD-20), like the AAPS bolus wizard:
 * <pre>
 * meal       = carb need × fraction of the meal window × activity (steps of the last hour)
 * correction = (BG − target) / ISF
 * trend      = clamp(Δ15 × horizon / 15, ±cap) / ISF          (Trend Arrow Adjustment Tool-like, ISF-based)
 * iob        = weight × (bolus IOB + max(0, basal IOB))
 * proposal   = clamp((meal + correction + trend − iob) × safety, 0, carb need × cap)
 * </pre>
 * Carb need and bolus IOB: {@link InsulinBalance}, the carbs and boluses of the last DIA on one insulin curve, so the
 * order of a bolus and a food does not matter. When the treatments could not be read, the meal part is the request's
 * own carbs and the IOB the loop's total; without a loop run either, or without IC, there is no proposal. ISF of the
 * correction and the trend: the loop's 24-hour average when sent and {@code averageIsfForCorrection}, else the newest
 * run's (AD-19). Safety: no bolus below {@code noBolusBelow} or when glucose is predicted below {@code predictedLow} in
 * the trend horizon; × {@code fallingFactor} below {@code fallingBelow} and falling.
 */
public final class BolusCalculator {

    private BolusCalculator() {
    }

    /**
     * @param requestCarbs carbs the request added now, g (the meal part when the treatments could not be read)
     * @param window       meal window of the hour (śniadanie, obiad, kolacja, późno)
     * @return null without IC, or when neither the treatments nor a loop run could be read
     */
    public static BolusProposal propose(BolusContext c, MealBolusProperties p, String window, double requestCarbs) {
        if (c.carbRatio() == null || c.carbRatio() <= 0) {
            return null;
        }
        double basal = c.basalIob() == null ? 0 : c.basalIob();
        double need;
        double carbs;
        double onBoard;
        if (c.balance() != null) {
            need = c.balance()
                    .carbNeed();
            carbs = c.balance()
                     .carbs();
            onBoard = c.balance()
                       .bolusIob() + Math.max(0, basal);
        } else if (c.iob() != null) {
            need = requestCarbs / c.carbRatio();
            carbs = requestCarbs;
            onBoard = c.iob() - Math.min(0, basal); // a negative basal IOB never raises the dose
        } else {
            return null;
        }
        double fraction = p.fractionFor(window);
        double activity = activityFactor(c, p);
        double meal = need * fraction * activity;
        boolean bgKnown = c.bg() != null;
        Double isf = correctionIsf(c, p);
        boolean isfKnown = isf != null;
        double correction = bgKnown && isfKnown && c.targetBg() != null ? (c.bg() - c.targetBg()) / isf : 0;
        double ahead = c.delta15() == null ? 0 : c.delta15() * p.getTrendHorizonMinutes() / 15.0;
        double trend = isfKnown ? clamp(ahead, -p.getTrendCap(), p.getTrendCap()) / isf : 0;
        double iob = p.getIobWeight() * onBoard;
        double raw = meal + correction + trend - iob;
        double safety = 1;
        String note = null;
        if (bgKnown) {
            double predicted = c.bg() + ahead;
            if (c.bg() < p.getNoBolusBelow() || (c.delta15() != null && predicted < p.getPredictedLow())) {
                safety = 0;
                note = "BG %d%s: najpierw zjedz, bolus po 15-20 min albo zostaw pętli".formatted(
                        c.bg(), c.delta15() != null && c.delta15() < 0 ? " i spada" : "");
            } else if (c.bg() < p.getFallingBelow() && c.delta15() != null && c.delta15() < 0) {
                safety = p.getFallingFactor();
                note = "BG %d i spada: dawka × %s".formatted(c.bg(), format(p.getFallingFactor()));
            }
        }
        double cap = need * p.getCapFactor();
        double proposed = round(clamp(raw * safety, 0, cap));
        return new BolusProposal(window, carbs, requestCarbs, round(need), fraction, round(meal), round(correction),
                                 round(trend), round(iob), safety, note, proposed, c, activity,
                                 round(clamp(raw, 0, cap)), isf);
    }

    /**
     * The largest dose that keeps glucose at about {@code safeBg} when only {@code eatenShare} of {@code uncertainGrams}
     * (approximate watch signals, docs §8.5) was eaten; not below 0, not rounded. A rising trend is not counted: it may
     * already be the snack. Null without the glucose, the ISF, the IC or the balance.
     */
    static Double safeDose(BolusProposal b, MealBolusProperties p, double uncertainGrams, double eatenShare,
                           double safeBg) {
        BolusContext c = b.context();
        Double isf = b.correctionIsf();
        if (c.bg() == null || isf == null || c.carbRatio() == null || c.balance() == null) {
            return null;
        }
        double notEaten = (1 - eatenShare) * uncertainGrams / c.carbRatio();
        double need = Math.max(0, c.balance()
                                   .carbNeed() - notEaten) * b.activityFactor();
        double falling = c.delta15() == null ? 0
                : clamp(c.delta15() * p.getTrendHorizonMinutes() / 15.0, -p.getTrendCap(), 0);
        double onBoard = c.balance()
                          .bolusIob() + Math.max(0, c.basalIob() == null ? 0 : c.basalIob());
        return Math.max(0, need + (c.bg() - safeBg + falling) / isf - onBoard);
    }

    /** The loop's 24-hour average ISF when sent and chosen, else the newest run's; null without one. */
    static Double correctionIsf(BolusContext c, MealBolusProperties p) {
        if (p.isAverageIsfForCorrection() && c.averageIsf() != null && c.averageIsf() > 0) {
            return c.averageIsf();
        }
        return c.isf() != null && c.isf() > 0 ? c.isf() : null;
    }

    /** True when the correction used the 24-hour average ISF and not the newest run's. */
    private static boolean averageIsfUsed(BolusProposal b) {
        Double avg = b.context().averageIsf();
        return avg != null && b.correctionIsf() != null && avg.equals(b.correctionIsf());
    }

    /** 1, or less after many steps in the last hour, unless the loop's target shows an Activity temp target. */
    static double activityFactor(BolusContext c, MealBolusProperties p) {
        Integer steps = c.stepsLastHour();
        if (steps == null || (c.targetBg() != null && c.targetBg() >= p.getActivityTargetFrom())) {
            return 1;
        }
        return steps >= p.getStepsHigh() ? p.getActivityFactorHigh()
                : steps >= p.getStepsLow() ? p.getActivityFactorLow() : 1;
    }

    /**
     * The reply row under WW and WBT, e.g. {@code 🧪 Sposób obliczenia: 7.9 IU = 8.9 × 90% − korekta 0.4 + trend 0.3
     * (BG 87 (+6/15 min))}. Terms that are 0 are left out; the missing inputs are named.
     */
    public static String line(BolusProposal b) {
        return line(b, false);
    }

    /** The same row for the usual dose when the glucose rule cancels it (the warning is shown above it instead). */
    public static String lineOfUsualDose(BolusProposal b) {
        return line(b, true);
    }

    private static String line(BolusProposal b, boolean usualDose) {
        BolusContext c = b.context();
        StringBuilder s = new StringBuilder("🧪 Sposób obliczenia: ").append(format(usualDose ? b.doseIgnoringSafety()
                                                                                              : b.proposedDose()))
                                                                    .append(" IU");
        if (!usualDose && b.safetyNote() != null && b.safetyFactor() == 0) {
            s.append(" – ")
             .append(b.safetyNote());
        } else {
            s.append(" = ")
             .append("węglowodany ")
             .append(format(b.fullMealDose()))
             .append(" × ")
             .append(Math.round(b.fraction() * 100))
             .append("%");
            if (b.activityFactor() < 1) {
                s.append(" × ruch ")
                 .append(Math.round(b.activityFactor() * 100))
                 .append("%");
            }
            term(s, "korekta", b.correction());
            term(s, "trend", b.trend());
            term(s, "IOB", -b.iobPart());
            if (b.safetyNote() != null && !usualDose) {
                s.append("; ")
                 .append(b.safetyNote());
            }
        }
        List<String> inputs = new ArrayList<>();
        if (c.bg() != null) {
            inputs.add("BG " + c.bg() + (c.delta15() == null ? "" : " (%s/15 min)".formatted(signed(c.delta15()))));
        }
        if (averageIsfUsed(b) && (Math.abs(b.correction()) >= 0.05 || Math.abs(b.trend()) >= 0.05)) {
            inputs.add("ISF " + Math.round(b.correctionIsf()) + " (średnia 24 h)");
        }
        if (Math.abs(b.carbs() - b.requestCarbs()) >= 1) {
            inputs.add("węglowodany w działaniu %d g".formatted(Math.round(b.carbs())));
        }
        if (c.balance() != null && !c.balance()
                                     .hypoTreatments()
                                     .isEmpty()) {
            inputs.add("pominięte jako leczenie hipo: " + String.join(", ", c.balance()
                                                                          .hypoTreatments()));
        }
        if (c.stepsLastHour() != null && (b.activityFactor() < 1 || c.stepsLastHour() >= 1000)) {
            inputs.add(c.stepsLastHour() + " kroków/h");
        }
        if (!c.missing()
              .isEmpty()) {
            inputs.add("brak: " + String.join(", ", c.missing()));
        }
        if (!inputs.isEmpty()) {
            s.append(" (")
             .append(String.join(", ", inputs))
             .append(")");
        }
        return s.toString();
    }

    private static void term(StringBuilder s, String name, double value) {
        if (Math.abs(value) >= 0.05) {
            s.append(value < 0 ? " − " : " + ")
             .append(name)
             .append(" ")
             .append(format(Math.abs(value)));
        }
    }

    private static String signed(double value) {
        return (value > 0 ? "+" : value < 0 ? "−" : "") + Math.round(Math.abs(value));
    }

    /** One decimal place, formatted like the dose line above it ({@code NumberUtil}). */
    public static String format(double value) {
        return pl.diabetes.calculator.helpers.NumberUtil.roundDoubleToOneDecimalPlace(value);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
