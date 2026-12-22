package pl.diabetes.calculator.report.metrics;

/**
 * CGM and insulin summary of one period (international consensus ranges, Battelino 2019; GRI Klonoff 2023).
 * Percentages are of the readings. Insulin and carbs are per day.
 *
 * @param coveragePct   readings / expected 5-minute readings
 * @param veryLowPct    below 54 mg/dl
 * @param lowPct        54-69
 * @param inRangePct    70-180 (TIR)
 * @param tightRangePct 70-140 (TITR)
 * @param highPct       181-250
 * @param veryHighPct   above 250
 * @param gri           Glycemia Risk Index 0-100, zone A (best) .. E
 */
public record GlucoseMetrics(String from, String to, int days, int readings, Double coveragePct, Double mean,
                             Double sd, Double cv, Double gmi, Double veryLowPct, Double lowPct, Double inRangePct,
                             Double tightRangePct, Double highPct, Double veryHighPct, Double lbgi, Double hbgi,
                             Double gri, String griZone, int hypoEvents, int severeHypoEvents, int hyperEvents,
                             Double insulinPerDay, Double basalPerDay, Double bolusPerDay, Double smbPerDay,
                             Double carbsPerDay) {

    /** GRI hypoglycaemia component (Klonoff 2023): %&lt;54 + 0.8 × %54-69; GRI = 3 × hypo + 1.6 × hyper. */
    @com.fasterxml.jackson.annotation.JsonProperty("griHypo")
    public Double griHypo() {
        return veryLowPct == null || lowPct == null ? null : Stats.r1(veryLowPct + 0.8 * lowPct);
    }

    /** GRI hyperglycaemia component: %&gt;250 + 0.5 × %181-250. */
    @com.fasterxml.jackson.annotation.JsonProperty("griHyper")
    public Double griHyper() {
        return veryHighPct == null || highPct == null ? null : Stats.r1(veryHighPct + 0.5 * highPct);
    }

    public boolean hasData() {
        return readings > 0;
    }
}
