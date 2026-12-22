package pl.diabetes.calculator.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * One local clock hour of watch data (Health Connect hourly aggregate), stored as a JSON array in
 * {@code wearable_daily.hours}. null = no data in that hour.
 *
 * @param hour  0-23, local clock hour the bucket starts at
 * @param steps steps in that hour
 * @param hrAvg mean heart rate (bpm) in that hour
 * @param hrMin lowest heart rate
 * @param hrMax highest heart rate
 * @param activeMinutes minutes of activity in that hour (Samsung Health "active time", via the Samsung Health Data SDK)
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WearableHour(int hour, Integer steps, Integer hrAvg, Integer hrMin, Integer hrMax, Integer activeMinutes) {

    public WearableHour(int hour, Integer steps, Integer hrAvg, Integer hrMin, Integer hrMax) {
        this(hour, steps, hrAvg, hrMin, hrMax, null);
    }

    private static final ObjectMapper MAPPER = new ObjectMapper().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);

    @JsonIgnore
    public boolean isEmpty() {
        return steps == null && hrAvg == null && hrMin == null && hrMax == null && activeMinutes == null;
    }

    /** Parses the stored column; empty list for null, blank or unreadable text. */
    public static List<WearableHour> parse(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            return MAPPER.readValue(json, new TypeReference<List<WearableHour>>() {
            });
        } catch (JsonProcessingException e) {
            return List.of();
        }
    }

    public static String toJson(List<WearableHour> hours) {
        try {
            return MAPPER.writeValueAsString(hours);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
