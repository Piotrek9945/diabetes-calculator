package pl.diabetes.calculator.foodlookup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.photo.AiProperties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GeminiFoodLookupTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private MockWebServer server;
    private GeminiFoodLookup lookup;

    @BeforeEach
    void setUp() throws Exception {
        server = new MockWebServer();
        server.start();
        AiProperties.Model model = new AiProperties.Model();
        model.setModel("gemini-3.6-flash");
        model.setLabel("G3.6 Flash");
        model.setEffort("low");
        lookup = new GeminiFoodLookup(new OkHttpClient(), server.url("/").toString(), "test-key", model);
    }

    @AfterEach
    void tearDown() throws Exception {
        server.shutdown();
    }

    private static String response(String text, String finishReason) throws Exception {
        return """
                {"candidates":[{"content":{"role":"model","parts":[{"text":"hmm","thought":true},{"text":%s}]},
                 "finishReason":"%s"}],"usageMetadata":{"promptTokenCount":300,"candidatesTokenCount":40}}"""
                .formatted(MAPPER.writeValueAsString(text), finishReason);
    }

    @Test
    void sendsFoodPortionAndSchemaAndSkipsThoughts() throws Exception {
        server.enqueue(new MockResponse().setBody(response("""
                {"known":true,"name":"chleb orkiszowy","carbsPer100g":30,"proteinPer100g":6,"fatPer100g":2,"energyPer100g":170,"portionGrams":50,"confidence":"green"}""", "STOP")));

        FoodLookupAnswer answer = lookup.lookup(FoodLookupRequest.fixed("chleba orkiszowy", "kromka"));

        assertThat(answer).isEqualTo(new FoodLookupAnswer("G3.6 Flash", true, "chleb orkiszowy", 15, 3, 1, 85, 50).withUnit("kromka"));
        RecordedRequest request = server.takeRequest();
        assertThat(request.getPath()).isEqualTo("/v1beta/models/gemini-3.6-flash:generateContent");
        assertThat(request.getHeader("x-goog-api-key")).isEqualTo("test-key");
        JsonNode body = MAPPER.readTree(request.getBody().readUtf8());
        assertThat(body.at("/contents/0/parts/0/text").asText()).contains("\"chleba orkiszowy\"")
                                                                 .contains("Jednostka: kromka");
        assertThat(body.at("/generationConfig/thinkingConfig/thinkingLevel").asText()).isEqualTo("low");
        assertThat(body.at("/generationConfig/responseFormat/text/schema/required").toString()).contains("carbs");
    }

    @Test
    void httpErrorAndCutAnswerFail() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503).setBody("{}"));
        server.enqueue(new MockResponse().setBody(response("{\"known\":", "MAX_TOKENS")));

        assertThatThrownBy(() -> lookup.lookup(FoodLookupRequest.fixed("hummus", "sztuka"))).isInstanceOf(FoodLookupException.class)
                                                                      .hasMessageContaining("503");
        assertThatThrownBy(() -> lookup.lookup(FoodLookupRequest.fixed("hummus", "sztuka"))).isInstanceOf(FoodLookupException.class)
                                                                      .hasMessageContaining("MAX_TOKENS");
    }
}
