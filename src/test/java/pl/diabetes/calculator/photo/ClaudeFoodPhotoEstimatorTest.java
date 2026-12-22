package pl.diabetes.calculator.photo;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

class ClaudeFoodPhotoEstimatorTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String ANSWER = EstimateParserTest.answer("high", "",
                                                                   EstimateParserTest.item("ryż", 40, 44, 1, 4, 180, 200));

    private MockWebServer server;
    private ClaudeFoodPhotoEstimator estimator;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        AiProperties.Model model = new AiProperties.Model();
        model.setModel("claude-opus-5-5");
        model.setLabel("Claude");
        model.setEffort("low");
        model.setInputUsdPerMtok(4);
        model.setOutputUsdPerMtok(20);
        estimator = new ClaudeFoodPhotoEstimator(AnthropicOkHttpClient.builder()
                                                                       .apiKey("test-key")
                                                                       .baseUrl(server.url("/").toString())
                                                                       .maxRetries(0)
                                                                       .build(), model);
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    private static String message(String text, String stopReason) throws Exception {
        return """
                {"id":"msg_1","type":"message","role":"assistant","model":"claude-opus-5-5",
                 "content":[{"type":"thinking","thinking":"","signature":"sig"},{"type":"text","text":%s}],
                 "stop_reason":"%s","stop_sequence":null,"usage":{"input_tokens":1500,"output_tokens":300}}"""
                .formatted(MAPPER.writeValueAsString(text), stopReason);
    }

    @Test
    void sendsImageSchemaEffortAndFallbackAndParsesTheAnswer() throws Exception {
        server.enqueue(new MockResponse().setBody(message(ANSWER, "end_turn")).setHeader("Content-Type", "application/json"));

        ModelEstimate estimate = estimator.estimate(new byte[]{1, 2, 3}, "ryż z kurczakiem");

        assertThat(estimate.carbs()).isEqualTo(42);
        assertThat(estimate.energy()).isEqualTo(190);
        assertThat(estimate.modelLabel()).isEqualTo("Claude");
        assertThat(estimate.costUsd()).isCloseTo(0.012, within(1e-9)); // 1500 * $4/M + 300 * $20/M

        RecordedRequest request = server.takeRequest();
        assertThat(request.getPath()).isEqualTo("/v1/messages");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer test-key");
        assertThat(request.getHeader("anthropic-beta")).contains("server-side-fallback-2026-07-01");
        JsonNode body = MAPPER.readTree(request.getBody().readUtf8());
        assertThat(body.path("model").asText()).isEqualTo("claude-opus-5-5");
        assertThat(body.path("fallbacks").asText()).isEqualTo("default");
        assertThat(body.path("output_config").path("effort").asText()).isEqualTo("low");
        assertThat(body.path("output_config").path("format").path("schema").path("required").toString())
                .isEqualTo("[\"items\",\"confidence\",\"remarks\",\"question\"]");
        assertThat(body.path("system").toString()).contains("Answer only with JSON matching this schema");
        JsonNode content = body.path("messages").path(0).path("content");
        assertThat(content.path(0).path("type").asText()).isEqualTo("image");
        assertThat(content.path(0).path("source").path("media_type").asText()).isEqualTo("image/jpeg");
        assertThat(content.path(0).path("source").path("data").asText()).isEqualTo("AQID");
        assertThat(content.path(1).path("text").asText()).isEqualTo("Oszacuj posiłek ze zdjęcia. Opis użytkownika: ryż z kurczakiem");
    }

    @Test
    void sendsBothPhotosAndForbidsQuestionsWhenAsked() throws Exception {
        server.enqueue(new MockResponse().setBody(message(ANSWER, "end_turn")).setHeader("Content-Type", "application/json"));

        estimator.estimate(new PhotoRequest(List.of(new byte[]{1, 2, 3}, new byte[]{4, 5, 6}), "zupa", false));

        JsonNode content = MAPPER.readTree(server.takeRequest().getBody().readUtf8())
                                 .path("messages").path(0).path("content");
        assertThat(content).hasSize(3);
        assertThat(content.path(0).path("source").path("data").asText()).isEqualTo("AQID");
        assertThat(content.path(1).path("type").asText()).isEqualTo("image");
        assertThat(content.path(1).path("source").path("data").asText()).isEqualTo("BAUG");
        assertThat(content.path(2).path("text").asText())
                .startsWith("Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie z boku. Opis użytkownika: zupa"
                            + " Nie zadawaj pytań (question = \"\").");
    }

    @Test
    void sendsTheLabelPhotoAsTheLastImageAndAnnouncesItInTheText() throws Exception {
        server.enqueue(new MockResponse().setBody(message(ANSWER, "end_turn")).setHeader("Content-Type", "application/json"));

        estimator.estimate(new PhotoRequest(List.of(new byte[]{1, 2, 3}, new byte[]{4, 5, 6}), "jogurt", true, true));

        JsonNode content = MAPPER.readTree(server.takeRequest().getBody().readUtf8())
                                 .path("messages").path(0).path("content");
        assertThat(content).hasSize(3);
        assertThat(content.path(1).path("source").path("data").asText()).isEqualTo("BAUG");
        assertThat(content.path(2).path("text").asText())
                .isEqualTo("Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie to etykieta (nie jedzenie)."
                           + " Opis użytkownika: jogurt");
    }

    @Test
    void refusalIsAnErrorButStillBilled() throws Exception {
        server.enqueue(new MockResponse().setBody(message("", "refusal")).setHeader("Content-Type", "application/json"));

        assertThatThrownBy(() -> estimator.estimate(new byte[]{1}, null))
                .isInstanceOfSatisfying(EstimationException.class, e -> {
                    assertThat(e).hasMessage("model odmówił odpowiedzi");
                    assertThat(e.costUsd()).isCloseTo(0.012, within(1e-9));
                });
    }

    @Test
    void unusableAnswerIsAnErrorButStillBilled() throws Exception {
        server.enqueue(new MockResponse().setBody(message("to nie jest JSON", "end_turn"))
                                         .setHeader("Content-Type", "application/json"));

        assertThatThrownBy(() -> estimator.estimate(new byte[]{1}, null))
                .isInstanceOfSatisfying(EstimationException.class,
                                        e -> assertThat(e.costUsd()).isCloseTo(0.012, within(1e-9)));
    }

    @Test
    void httpErrorIsAnError() {
        server.enqueue(new MockResponse().setResponseCode(500)
                                         .setHeader("Content-Type", "application/json")
                                         .setBody("{\"type\":\"error\",\"error\":{\"type\":\"api_error\",\"message\":\"boom\"}}"));

        assertThatThrownBy(() -> estimator.estimate(new byte[]{1}, null)).isInstanceOf(EstimationException.class)
                                                                       .hasMessage("błąd API (HTTP 500)");
    }
}
