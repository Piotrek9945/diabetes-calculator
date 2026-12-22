package pl.diabetes.calculator.photo;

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

import java.io.IOException;
import java.io.InterruptedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Estimates the meal with a Gemini model through the REST {@code generateContent} API, using structured output so the
 * answer always matches {@link EstimationPrompt#SCHEMA}.
 */
@Slf4j
public class GeminiFoodPhotoEstimator implements FoodPhotoEstimator {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_OUTPUT_TOKENS = 16000;

    private final OkHttpClient client;
    private final String baseUrl;
    private final String apiKey;
    private final AiProperties.Model model;

    public GeminiFoodPhotoEstimator(String baseUrl, String apiKey, AiProperties.Model model, int timeoutSeconds) {
        this(new OkHttpClient.Builder().connectTimeout(Duration.ofSeconds(10))
                                       .readTimeout(Duration.ofSeconds(timeoutSeconds))
                                       .callTimeout(Duration.ofSeconds(timeoutSeconds))
                                       .build(), baseUrl, apiKey, model);
    }

    GeminiFoodPhotoEstimator(OkHttpClient client, String baseUrl, String apiKey, AiProperties.Model model) {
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
    public String model() {
        return model.getModel();
    }

    @Override
    public boolean escalation() {
        return model.isEscalation();
    }

    @Override
    public ModelEstimate estimate(byte[] image, String note) {
        return estimate(new PhotoRequest(List.of(image), note, true));
    }

    @Override
    public ModelEstimate estimate(PhotoRequest photoRequest) {
        HttpUrl url = HttpUrl.get(baseUrl)
                             .newBuilder()
                             .addPathSegments("v1beta/models")
                             .addPathSegment(model.getModel() + ":generateContent")
                             .build();
        Request request = new Request.Builder().url(url)
                                               .header("x-goog-api-key", apiKey)
                                               .post(RequestBody.create(requestBody(photoRequest), JSON))
                                               .build();
        try (Response response = client.newCall(request).execute()) {
            ResponseBody body = response.body();
            String text = body == null ? "" : body.string();
            if (response.code() == 429) {
                throw new EstimationException("limit zapytań API przekroczony");
            }
            if (!response.isSuccessful()) {
                log.warn("Gemini {} HTTP {}: {}", model.getModel(), response.code(), text);
                throw new EstimationException("błąd API (HTTP " + response.code() + ")");
            }
            return parseResponse(text);
        } catch (InterruptedIOException e) {
            throw new EstimationException("brak odpowiedzi (przekroczono czas)", e);
        } catch (IOException e) {
            throw new EstimationException("brak połączenia z API", e);
        }
    }

    String requestBody(PhotoRequest photoRequest) {
        List<Map<String, Object>> parts = new ArrayList<>();
        for (byte[] image : photoRequest.images()) {
            parts.add(Map.of("inlineData", Map.of("mimeType", "image/jpeg", "data",
                                                  Base64.getEncoder().encodeToString(image))));
        }
        parts.add(Map.of("text", EstimationPrompt.userText(photoRequest.note(), photoRequest.hasSidePhoto(),
                                                           photoRequest.hasLabelPhoto(), photoRequest.questionsAllowed())));

        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("maxOutputTokens", MAX_OUTPUT_TOKENS);
        generationConfig.put("thinkingConfig", Map.of("thinkingLevel", model.getEffort()));
        generationConfig.put("responseFormat", Map.of("text", Map.of("mimeType", "APPLICATION_JSON", "schema",
                                                                     EstimationPrompt.SCHEMA)));

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", EstimationPrompt.SYSTEM))));
        body.put("contents", List.of(Map.of("role", "user", "parts", parts)));
        body.put("generationConfig", generationConfig);
        try {
            return MAPPER.writeValueAsString(body);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    ModelEstimate parseResponse(String json) throws IOException {
        JsonNode root = MAPPER.readTree(json);
        log.info("Gemini {} usage: {}", model.getModel(), root.path("usageMetadata"));
        JsonNode usage = root.path("usageMetadata");
        // thinking tokens are billed as output; the call is billed whatever the answer looks like
        long output = usage.path("candidatesTokenCount").asLong(0) + usage.path("thoughtsTokenCount").asLong(0);
        Double cost = usage.isMissingNode() ? null : model.costUsd(usage.path("promptTokenCount").asLong(0), output);
        String blockReason = root.path("promptFeedback").path("blockReason").asText("");
        if (!blockReason.isEmpty()) {
            throw new EstimationException("model odmówił odpowiedzi (" + blockReason + ")").withCostUsd(cost);
        }
        JsonNode candidate = root.path("candidates").path(0);
        String finishReason = candidate.path("finishReason").asText("");
        if ("MAX_TOKENS".equals(finishReason)) {
            throw new EstimationException("odpowiedź została ucięta").withCostUsd(cost);
        }
        if (!finishReason.isEmpty() && !"STOP".equals(finishReason)) {
            throw new EstimationException("model odmówił odpowiedzi (" + finishReason + ")").withCostUsd(cost);
        }
        StringBuilder text = new StringBuilder();
        for (JsonNode part : candidate.path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false)) {
                text.append(part.path("text").asText(""));
            }
        }
        try {
            return EstimateParser.parse(label(), text.toString()).withCostUsd(cost).withRawAnswer(text.toString());
        } catch (EstimationException e) {
            throw e.withCostUsd(cost).withRawAnswer(text.toString());
        }
    }
}
