package pl.diabetes.calculator.report.data;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * The insulin AAPS 4.0 doses with, from the {@code icfg} of a {@code Profile Switch} (or {@code iCfg} inside its
 * {@code profileJson}): the user's label, the end of insulin action (DIA) and the activity peak of the oref insulin
 * curve, and the concentration (1.0 = U100).
 */
public record InsulinConfig(String label, Double diaHours, Integer peakMinutes, Double concentration) {

    /** Null when the node has no insulin data. */
    public static InsulinConfig parse(JsonNode node) {
        if (node == null || node.isNull() || node.isMissingNode() || !node.has("insulinEndTime")) {
            return null;
        }
        long end = node.path("insulinEndTime")
                       .asLong(0);
        long peak = node.path("insulinPeakTime")
                        .asLong(0);
        String label = node.path("insulinLabel")
                           .asText(null);
        return new InsulinConfig(label == null || label.isBlank() ? null : label,
                                 end > 0 ? Math.round(end / 360_000.0) / 10.0 : null,
                                 peak > 0 ? (int) (peak / 60_000) : null,
                                 node.has("concentration") ? node.path("concentration")
                                                                 .asDouble() : null);
    }

    /** "U100" for concentration 1.0. */
    public String concentrationLabel() {
        return concentration == null ? null : "U" + Math.round(concentration * 100);
    }
}
