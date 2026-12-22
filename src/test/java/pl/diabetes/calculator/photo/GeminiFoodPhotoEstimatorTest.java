package pl.diabetes.calculator.photo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class GeminiFoodPhotoEstimatorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ANSWER = EstimateParserTest.answer("medium", "",
                                                                   EstimateParserTest.item("makaron", 60, 70, 2, 10, 300, 340));

    private MockWebServer server;
    private GeminiFoodPhotoEstimator estimator;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        AiProperties.Model model = new AiProperties.Model();
        model.setModel("gemini-4-carbon");
        model.setLabel("Gemini");
        model.setEffort("low");
        model.setInputUsdPerMtok(0.75);
        model.setOutputUsdPerMtok(3.75);
        estimator = new GeminiFoodPhotoEstimator(new OkHttpClient(), server.url("/").toString(), "test-key", model);
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    private static String response(String text, String finishReason) throws Exception {
        return """
                {"candidates":[{"content":{"role":"model","parts":[{"text":"thinking...","thought":true},{"text":%s}]},
                 "finishReason":"%s"}],"usageMetadata":{"promptTokenCount":1300,"candidatesTokenCount":200,"thoughtsTokenCount":100}}"""
                .formatted(MAPPER.writeValueAsString(text), finishReason);
    }

    @Test
    void sendsImageAndSchemaAndSkipsThoughtParts() throws Exception {
        server.enqueue(new MockResponse().setBody(response(ANSWER, "STOP")));

        ModelEstimate estimate = estimator.estimate(new byte[]{1, 2, 3}, "  ");

        assertThat(estimate.carbs()).isEqualTo(65);
        assertThat(estimate.energy()).isEqualTo(320);
        assertThat(estimate.confidence()).isEqualTo(ModelEstimate.Confidence.MEDIUM);
        // 1300 * $0.75/M + (200 + 100 thinking) * $3.75/M
        assertThat(estimate.costUsd()).isCloseTo(0.0021, within(1e-9));

        RecordedRequest request = server.takeRequest();
        assertThat(request.getPath()).isEqualTo("/v1beta/models/gemini-4-carbon:generateContent");
        assertThat(request.getHeader("x-goog-api-key")).isEqualTo("test-key");
        JsonNode body = MAPPER.readTree(request.getBody().readUtf8());
        JsonNode parts = body.path("contents").path(0).path("parts");
        assertThat(parts.path(0).path("inlineData").path("mimeType").asText()).isEqualTo("image/jpeg");
        assertThat(parts.path(0).path("inlineData").path("data").asText()).isEqualTo("AQID");
        assertThat(parts.path(1).path("text").asText()).isEqualTo("Oszacuj posiłek ze zdjęcia.");
        JsonNode config = body.path("generationConfig");
        assertThat(config.path("thinkingConfig").path("thinkingLevel").asText()).isEqualTo("low");
        assertThat(config.path("responseFormat").path("text").path("mimeType").asText()).isEqualTo("APPLICATION_JSON");
        assertThat(config.path("responseFormat").path("text").path("schema").path("type").asText()).isEqualTo("object");
        assertThat(body.path("systemInstruction").path("parts").path(0).path("text").asText()).contains("type 1 diabetes");
    }

    @Test
    void sendsBothPhotos() throws Exception {
        server.enqueue(new MockResponse().setBody(response(ANSWER, "STOP")));

        estimator.estimate(new PhotoRequest(List.of(new byte[]{1, 2, 3}, new byte[]{4, 5, 6}), null, true));

        JsonNode parts = MAPPER.readTree(server.takeRequest().getBody().readUtf8())
                               .path("contents").path(0).path("parts");
        assertThat(parts).hasSize(3);
        assertThat(parts.path(1).path("inlineData").path("data").asText()).isEqualTo("BAUG");
        assertThat(parts.path(2).path("text").asText())
                .isEqualTo("Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie z boku.");
    }

    @Test
    void safetyStopIsAnError() throws Exception {
        server.enqueue(new MockResponse().setBody(response("", "SAFETY")));

        assertThatThrownBy(() -> estimator.estimate(new byte[]{1}, null)).isInstanceOf(EstimationException.class)
                                                                       .hasMessage("model odmówił odpowiedzi (SAFETY)");
    }

    @Test
    void rateLimitIsAnError() {
        server.enqueue(new MockResponse().setResponseCode(429).setBody("{}"));

        assertThatThrownBy(() -> estimator.estimate(new byte[]{1}, null)).isInstanceOf(EstimationException.class)
                                                                       .hasMessage("limit zapytań API przekroczony");
    }

    @Test
    void serverErrorIsAnError() {
        server.enqueue(new MockResponse().setResponseCode(503).setBody("{}"));

        assertThatThrownBy(() -> estimator.estimate(new byte[]{1}, null)).isInstanceOf(EstimationException.class)
                                                                       .hasMessage("błąd API (HTTP 503)");
    }
}
