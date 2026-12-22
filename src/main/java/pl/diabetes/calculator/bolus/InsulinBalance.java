package pl.diabetes.calculator.bolus;

import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.model.nightscout.response.Treatment;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The meal balance (AD-20): what the carbs eaten still need and what the boluses still give, both on one
 * {@link InsulinCurve}. The order of a bolus and a food does not matter, so the pump clock does not either.
 *
 * @param carbNeed        Σ carbs / IC × remaining(age), U
 * @param carbs           Σ carbs × remaining(age), g (what the need stands for)
 * @param bolusIob        Σ insulin × remaining(age) of manual boluses and SMB, U
 * @param lastManualBolus the newest manual (not SMB) bolus, null when none; only for the informational meal list
 * @param hypoTreatments  carbs entries left out as a hypo treatment by glucose (not by name) that still weigh at least
 *                        {@link #NAMED_MIN_GRAMS} g, e.g. {@code 12 g 2 garści orzeszki ziemne Felix}; the reply names
 *                        them, so a meal taken for a hypo treatment is seen at once
 */
public record InsulinBalance(double carbNeed, double carbs, double bolusIob, Instant lastManualBolus,
                             List<String> hypoTreatments) {

    /** Carbs eaten while glucose was below this treat a hypo (see {@link #eatenWhileLow}). */
    static final int HYPO_BG = 80;
    static final double HYPO_MAX_CARBS = 20;
    /** The reading the glucose at a carbs entry is taken from may be this old (CGM gaps). */
    private static final long HYPO_BEFORE = 30 * 60_000L;
    /** CGM lags: a low shown this soon after the entry was already there when eating. */
    private static final long HYPO_AFTER = 10 * 60_000L;
    /** A hypo treatment is named in the reply while its carbs still weigh this much (carbs × remaining), g. */
    static final double NAMED_MIN_GRAMS = 1;
    private static final int NAME_MAX_LENGTH = 40;

    public InsulinBalance {
        hypoTreatments = hypoTreatments == null ? List.of() : List.copyOf(hypoTreatments);
    }

    /** Without hypo treatments to name. */
    public InsulinBalance(double carbNeed, double carbs, double bolusIob, Instant lastManualBolus) {
        this(carbNeed, carbs, bolusIob, lastManualBolus, List.of());
    }

    /**
     * @param treatments Nightscout treatments of the last DIA
     * @param glucose    CGM readings of the same span (for the hypo rule)
     * @param carbRatio  IC now, g/U
     */
    public static InsulinBalance of(List<Treatment> treatments, List<GlucoseEntry> glucose, double carbRatio,
                                    InsulinCurve curve, List<String> ignoredFoodNames, Instant now) {
        double need = 0;
        double carbs = 0;
        double iob = 0;
        Long lastManual = null;
        List<String> hypo = new ArrayList<>();
        long nowMillis = now.toEpochMilli();
        for (Treatment t : treatments) {
            if (!t.valid() || t.getDate() == null) {
                continue;
            }
            double remaining = curve.remaining((nowMillis - t.getDate()) / 60_000.0);
            if (t.getCarbs() != null && t.getCarbs() > 0 && t.durationMillis() == 0) {
                if (!isHypoTreatment(t, glucose, ignoredFoodNames)) {
                    need += t.getCarbs() / carbRatio * remaining;
                    carbs += t.getCarbs() * remaining;
                } else if (!ignoredByName(t, ignoredFoodNames) && t.getCarbs() * remaining >= NAMED_MIN_GRAMS) {
                    hypo.add(describe(t));
                }
            }
            if (t.getInsulin() != null && t.getInsulin() > 0) {
                iob += t.getInsulin() * remaining;
                if (!t.isSmb() && (lastManual == null || t.getDate() > lastManual)) {
                    lastManual = t.getDate();
                }
            }
        }
        return new InsulinBalance(need, carbs, iob, lastManual == null ? null : Instant.ofEpochMilli(lastManual), hypo);
    }

    /**
     * Carbs that treat a low, not a meal: glucose tablets by name, or a small entry (up to {@link #HYPO_MAX_CARBS} g)
     * {@link #eatenWhileLow eaten while low}: a full meal eaten right after a low still needs its bolus. The event type
     * says nothing: AAPS uploads every carbs-only entry as {@code Carb Correction}, snacks included.
     */
    static boolean isHypoTreatment(Treatment t, List<GlucoseEntry> glucose, List<String> ignoredFoodNames) {
        if (ignoredByName(t, ignoredFoodNames)) {
            return true;
        }
        return t.getCarbs() != null && t.getCarbs() <= HYPO_MAX_CARBS && eatenWhileLow(t.getDate(), glucose);
    }

    /**
     * The glucose when eating was below {@link #HYPO_BG}: the newest reading of the {@link #HYPO_BEFORE} before the
     * entry, or any reading in the {@link #HYPO_AFTER} after it (CGM lag). Not any reading of the 30 min before: a
     * dinner of three foods eaten at 87 and rising, 12 min after a 78, was taken for three hypo treatments and got
     * 0 U (17.12.2026 16:02).
     */
    static boolean eatenWhileLow(long at, List<GlucoseEntry> glucose) {
        GlucoseEntry before = null;
        for (GlucoseEntry e : glucose) {
            if (e.getSgv() == null || e.getSgv() <= 0) {
                continue;
            }
            if (e.getDate() > at && e.getDate() <= at + HYPO_AFTER && e.getSgv() < HYPO_BG) {
                return true;
            }
            if (e.getDate() <= at && e.getDate() >= at - HYPO_BEFORE
                && (before == null || e.getDate() > before.getDate())) {
                before = e;
            }
        }
        return before != null && before.getSgv() < HYPO_BG;
    }

    private static boolean ignoredByName(Treatment t, List<String> ignoredFoodNames) {
        if (t.getNotes() == null) {
            return false;
        }
        String notes = t.getNotes()
                        .toLowerCase(Locale.ROOT);
        return ignoredFoodNames.stream()
                               .anyMatch(name -> !name.isBlank() && notes.contains(name.toLowerCase(Locale.ROOT)));
    }

    /** {@code 12 g 2 garści orzeszki ziemne Felix}: grams and the first line of the notes, {@code AAPS} without. */
    private static String describe(Treatment t) {
        String name = t.getNotes() == null ? "" : t.getNotes()
                                                   .strip()
                                                   .lines()
                                                   .findFirst()
                                                   .orElse("")
                                                   .replaceFirst("^[•\\s]+", "")
                                                   .strip();
        if (name.isEmpty()) {
            name = "AAPS";
        } else if (name.length() > NAME_MAX_LENGTH) {
            name = name.substring(0, NAME_MAX_LENGTH - 1) + "…";
        }
        return Math.round(t.getCarbs()) + " g " + name;
    }
}
