package pl.diabetes.calculator.report.data;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;

/**
 * One named Nightscout profile with all its time segments (basal U/h, carb ratio g/U, ISF mg/dl/U, targets).
 * Unlike {@link pl.diabetes.calculator.cache.ProfileCache} it keeps every ISF segment and does not need a request
 * scope, so the scheduled report can use it.
 */
public record TherapyProfile(String name, double dia, List<Segment> basal, List<Segment> carbRatio,
                             List<Segment> sensitivity, List<Segment> targetLow, List<Segment> targetHigh) {

    public record Segment(int startSecond, double value) {
    }

    /**
     * The profile from a {@code Profile Switch}'s {@code profileJson} (what AAPS actually used). DIA comes from its
     * {@code iCfg} when the profile has no {@code dia}. Null when the text is missing or unreadable.
     */
    public static TherapyProfile fromProfileJson(String name, String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            JsonNode node = new com.fasterxml.jackson.databind.ObjectMapper().readTree(json);
            if (!node.has("basal")) {
                return null;
            }
            TherapyProfile p = parse(name, node);
            if (!node.has("dia")) {
                InsulinConfig insulin = InsulinConfig.parse(node.path("iCfg"));
                if (insulin != null && insulin.diaHours() != null) {
                    p = new TherapyProfile(name, insulin.diaHours(), p.basal(), p.carbRatio(), p.sensitivity(),
                                           p.targetLow(), p.targetHigh());
                }
            }
            return p;
        } catch (Exception e) {
            return null;
        }
    }

    public static TherapyProfile parse(String name, JsonNode node) {
        // NaN = the profile has no DIA (the Nightscout profile store often lacks it; AAPS 4 keeps it in iCfg)
        return new TherapyProfile(name, node.path("dia")
                                            .asDouble(Double.NaN),
                                  segments(node, "basal"),
                                  segments(node, "carbratio"),
                                  segments(node, "sens"),
                                  segments(node, "target_low"),
                                  segments(node, "target_high"));
    }

    private static List<Segment> segments(JsonNode profile, String property) {
        List<Segment> result = new ArrayList<>();
        for (JsonNode segment : profile.path(property)) {
            int seconds = segment.has("timeAsSeconds") ? segment.get("timeAsSeconds")
                                                                .asInt() : LocalTime.parse(segment.path("time")
                                                                                                  .asText("00:00"))
                                                                                    .toSecondOfDay();
            result.add(new Segment(seconds, segment.path("value")
                                                   .asDouble()));
        }
        result.sort((a, b) -> Integer.compare(a.startSecond(), b.startSecond()));
        return result;
    }

    static double valueAt(List<Segment> segments, LocalTime time) {
        if (segments.isEmpty()) {
            return Double.NaN;
        }
        int second = time.toSecondOfDay();
        double value = segments.get(0)
                               .value();
        for (Segment segment : segments) {
            if (segment.startSecond() <= second) {
                value = segment.value();
            }
        }
        return value;
    }

    public double basalAt(LocalTime time) {
        return valueAt(basal, time);
    }

    public double carbRatioAt(LocalTime time) {
        return valueAt(carbRatio, time);
    }

    public double sensitivityAt(LocalTime time) {
        return valueAt(sensitivity, time);
    }

    public double targetLowAt(LocalTime time) {
        return valueAt(targetLow, time);
    }

    public double targetHighAt(LocalTime time) {
        return targetHigh.isEmpty() ? targetLowAt(time) : valueAt(targetHigh, time);
    }
}
