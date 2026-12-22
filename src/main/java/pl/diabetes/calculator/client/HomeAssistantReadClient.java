package pl.diabetes.calculator.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads entity states from the Home Assistant REST API ({@code home-assistant.url}, long-lived token in env
 * {@code HA_TOKEN}). Used for the phone's Health Connect sensors (steps) of the meal bolus. Without a token every call
 * throws, so callers treat the data as missing.
 */
@Component
public class HomeAssistantReadClient {

    /**
     * One reported state: when HA got it, its value ("unavailable", "unknown" or a number as text) and when the value
     * last changed (a new measurement; reports of an unchanged value keep it).
     */
    public record State(Instant time, String state, Instant changed) {

        public State(Instant time, String state) {
            this(time, state, time);
        }
    }

    private final String baseUrl;
    private final String token;
    private final OkHttpClient client = new OkHttpClient.Builder().callTimeout(Duration.ofSeconds(5))
                                                                   .build();
    /** For the nightly copy of a whole day (no user waits for it). */
    private final OkHttpClient slowClient = client.newBuilder()
                                                  .callTimeout(Duration.ofSeconds(60))
                                                  .build();
    private final ObjectMapper mapper = new ObjectMapper();

    public HomeAssistantReadClient(@Value("${home-assistant.url:}") String baseUrl,
                                   @Value("${home-assistant.token:}") String token) {
        this.baseUrl = baseUrl;
        this.token = token;
    }

    public boolean isConfigured() {
        return !baseUrl.isBlank() && !token.isBlank();
    }

    /** The current state with the time HA last got a report (even an unchanged value). */
    public State state(String entityId) {
        JsonNode node = get(url("api/states/" + entityId).build(), client);
        return new State(Instant.parse(node.path("last_updated")
                                           .asText()), node.path("state")
                                                           .asText());
    }

    /** Every reported state from {@code from} to {@code to}, oldest first; the first is the state at {@code from}. */
    public List<State> history(String entityId, Instant from, Instant to) {
        return history(List.of(entityId), from, to).getOrDefault(entityId, List.of());
    }

    /** {@link #history(String, Instant, Instant)} of several entities in one call, by entity id. */
    public Map<String, List<State>> history(List<String> entityIds, Instant from, Instant to) {
        HttpUrl url = url("api/history/period/" + from).addQueryParameter("end_time", to.toString())
                                                        .addQueryParameter("filter_entity_id",
                                                                           String.join(",", entityIds))
                                                        .addQueryParameter("significant_changes_only", "0")
                                                        .addQueryParameter("no_attributes", "")
                                                        .build();
        Map<String, List<State>> result = new LinkedHashMap<>();
        for (JsonNode series : get(url, entityIds.size() > 1 ? slowClient : client)) {
            List<State> states = new ArrayList<>();
            String entity = null;
            for (JsonNode s : series) {
                if (entity == null && s.hasNonNull("entity_id")) {
                    entity = s.get("entity_id")
                              .asText();
                }
                String changed = s.path("last_changed")
                                  .asText();
                String time = s.hasNonNull("last_updated") ? s.get("last_updated")
                                                              .asText() : changed;
                states.add(new State(Instant.parse(time), s.path("state")
                                                          .asText(),
                                     changed.isEmpty() ? Instant.parse(time) : Instant.parse(changed)));
            }
            if (entity != null) {
                result.put(entity, states);
            }
        }
        return result;
    }

    private HttpUrl.Builder url(String path) {
        if (!isConfigured()) {
            throw new IllegalStateException("Home Assistant: brak home-assistant.url albo HA_TOKEN");
        }
        HttpUrl base = HttpUrl.get(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/");
        return base.newBuilder(path);
    }

    private JsonNode get(HttpUrl url, OkHttpClient http) {
        Request request = new Request.Builder().url(url)
                                               .header("Authorization", "Bearer " + token)
                                               .get()
                                               .build();
        try (Response response = http.newCall(request)
                                       .execute()) {
            if (!response.isSuccessful() || response.body() == null) {
                throw new IllegalStateException("Home Assistant HTTP " + response.code());
            }
            return mapper.readTree(response.body()
                                           .string());
        } catch (IOException e) {
            throw new IllegalStateException("Home Assistant: " + e.getMessage(), e);
        }
    }
}
