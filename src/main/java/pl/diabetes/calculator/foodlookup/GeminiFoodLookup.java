package pl.diabetes.calculator.foodlookup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okhttp3.ResponseBody;
import pl.diabetes.calculator.photo.AiProperties;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Food lookup with a Gemini model (REST {@code generateContent}, structured output), like the photo estimator. */
@Slf4j
class GeminiFoodLookup implements FoodLookupModel {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_OUTPUT_TOKENS = 4000;

    private final OkHttpClient client;
    private final String baseUrl;
    private final String apiKey;
    private final AiProperties.Model model;

    GeminiFoodLookup(String baseUrl, String apiKey, AiProperties.Model model, int timeoutSeconds) {
        this(new OkHttpClient.Builder().connectTimeout(Duration.ofSeconds(5))
                                       .readTimeout(Duration.ofSeconds(timeoutSeconds))
                                       .callTimeout(Duration.ofSeconds(timeoutSeconds))
                                       .build(), baseUrl, apiKey, model);
    }

    GeminiFoodLookup(OkHttpClient client, String baseUrl, String apiKey, AiProperties.Model model) {
        this.client = client;
        this.baseUrl = baseUrl;
        this.apiKey = apiKey;
        this.model = model;
    }

    @Override
    public String label() {
        return model.getLabel();
    }

    @Override
    public FoodLookupAnswer lookup(FoodLookupRequest lookupRequest) {
        HttpUrl url = HttpUrl.get(baseUrl)
                             .newBuilder()
                             .addPathSegments("v1beta/models")
                             .addPathSegment(model.getModel() + ":generateContent")
                             .build();
        Request request = new Request.Builder().url(url)
                                               .header("x-goog-api-key", apiKey)
                                               .post(RequestBody.create(requestBody(lookupRequest), JSON))
                                               .build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            String text = body == null ? "" : body.string();
            if (!response.isSuccessful()) {
                log.warn("Gemini {} food lookup HTTP {}: {}", model.getModel(), response.code(), text);
                throw new FoodLookupException("błąd API (HTTP " + response.code() + ")");
            }
            String answer = answerText(text);
            try {
                return FoodLookupParser.parse(label(), answer, lookupRequest);
            } catch (FoodLookupException e) {
                log.warn("Gemini {} food lookup '{}' rejected ({}): {}", model.getModel(), lookupRequest.name(),
                         e.getMessage(), answer);
                throw e;
            }
        } catch (InterruptedIOException e) {
            throw new FoodLookupException("brak odpowiedzi (przekroczono czas)", e);
        } catch (IOException e) {
            throw new FoodLookupException("brak połączenia z API", e);
        }
    }

    String requestBody(FoodLookupRequest lookupRequest) {
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("maxOutputTokens", MAX_OUTPUT_TOKENS);
        generationConfig.put("thinkingConfig", Map.of("thinkingLevel", model.getEffort()));
        generationConfig.put("responseFormat", Map.of("text", Map.of("mimeType", "APPLICATION_JSON", "schema",
                                                                     FoodLookupPrompt.SCHEMA)));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", FoodLookupPrompt.SYSTEM))));
        body.put("contents", List.of(Map.of("role", "user", "parts",
                                            List.of(Map.of("text", FoodLookupPrompt.userText(lookupRequest))))));
        body.put("generationConfig", generationConfig);
        try {
            return MAPPER.writeValueAsString(body);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private String answerText(String json) throws IOException {
        JsonNode root = MAPPER.readTree(json);
        log.info("Gemini {} food lookup usage: {}", model.getModel(), root.path("usageMetadata"));
        JsonNode candidate = root.path("candidates").path(0);
        String finishReason = candidate.path("finishReason").asText("");
        if (!finishReason.isEmpty() && !"STOP".equals(finishReason)) {
            throw new FoodLookupException("model nie dokończył odpowiedzi (" + finishReason + ")");
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false)) {
                text.append(part.path("text").asText(""));
            }
        }
        return text.toString();
    }
}
