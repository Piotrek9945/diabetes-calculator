package pl.diabetes.calculator.bolus;

import java.time.Instant;
import java.util.List;

/**
 * What the meal bolus proposal knows at a moment. A field is null when its data are missing or too old.
 *
 * @param bg             newest CGM reading, mg/dl
 * @param delta15        its change over the last 15 min, mg/dl
 * @param iob            total insulin on board of the newest loop run, U (used only when the treatments read failed)
 * @param cob            carbs on board of the newest loop run, g (logged only)
 * @param isf            ISF the loop used (Dynamic ISF), else the profile's (with Profile Switch %), mg/dl/U
 * @param targetBg       the loop's target (temporary target included), else the middle of the profile target
 * @param carbRatio      IC of the profile in effect (Profile Switch % applied), g/U
 * @param profilePercent percent of the active Profile Switch
 * @param missing        data that could not be read or were too old ("CGM", "pętla", "profil", "insulina", "zabiegi", "kroki")
 * @param stepsLastHour  steps in the last hour (phone, Health Connect through Home Assistant); null when unknown
 * @param averageIsf     the loop's 24-hour average ISF (AAPS {@code isfMgdlForCarbs}), mg/dl/U; null when not sent
 * @param basalIob       basal insulin on board of the newest loop run, U (may be negative)
 * @param balance        carb need and bolus IOB from the treatments of the last DIA (AD-20); null when they could not
 *                       be read or there is no IC
 * @param bgAt           when the {@code bg} reading was taken; null without one
 */
public record BolusContext(Instant at, Integer bg, Double delta15, Double iob, Double cob, Double isf, Double targetBg,
                           Double carbRatio, Integer profilePercent, List<String> missing, Integer stepsLastHour,
                           Double averageIsf, Double basalIob, InsulinBalance balance, Instant bgAt) {

    /** Without the time of the reading. */
    public BolusContext(Instant at, Integer bg, Double delta15, Double iob, Double cob, Double isf, Double targetBg,
                        Double carbRatio, Integer profilePercent, List<String> missing, Integer stepsLastHour,
                        Double averageIsf, Double basalIob, InsulinBalance balance) {
        this(at, bg, delta15, iob, cob, isf, targetBg, carbRatio, profilePercent, missing, stepsLastHour, averageIsf,
             basalIob, balance, null);
    }

    /** Without the balance and the basal IOB. */
    public BolusContext(Instant at, Integer bg, Double delta15, Double iob, Double cob, Double isf, Double targetBg,
                        Double carbRatio, Integer profilePercent, List<String> missing, Integer stepsLastHour,
                        Double averageIsf) {
        this(at, bg, delta15, iob, cob, isf, targetBg, carbRatio, profilePercent, missing, stepsLastHour, averageIsf,
             null, null);
    }

    /** Without the average ISF. */
    public BolusContext(Instant at, Integer bg, Double delta15, Double iob, Double cob, Double isf, Double targetBg,
                        Double carbRatio, Integer profilePercent, List<String> missing, Integer stepsLastHour) {
        this(at, bg, delta15, iob, cob, isf, targetBg, carbRatio, profilePercent, missing, stepsLastHour, null);
    }

    /** Without steps. */
    public BolusContext(Instant at, Integer bg, Double delta15, Double iob, Double cob, Double isf, Double targetBg,
                        Double carbRatio, Integer profilePercent, List<String> missing) {
        this(at, bg, delta15, iob, cob, isf, targetBg, carbRatio, profilePercent, missing, null);
    }

    public BolusContext withBalance(InsulinBalance balance, Double basalIob) {
        return new BolusContext(at, bg, delta15, iob, cob, isf, targetBg, carbRatio, profilePercent, missing,
                                stepsLastHour, averageIsf, basalIob, balance, bgAt);
    }

    /** The newest manual bolus, null when none or unknown (the informational meal list). */
    public Instant lastManualBolus() {
        return balance == null ? null : balance.lastManualBolus();
    }
}
