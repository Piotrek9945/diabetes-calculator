package pl.diabetes.calculator.client;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.json.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static pl.diabetes.calculator.client.NightscoutJwtProviderTest.jwtResponse;

class NightscoutWriteClientV3Test {

    private static final Instant NOW = Instant.parse("2026-07-01T10:00:00Z");

    private MockWebServer server;
    private NightscoutWriteClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
        String baseUrl = server.url("/")
                               .toString();
        NightscoutJwtProvider jwtProvider = new NightscoutJwtProvider(new OkHttpClient(),
                                                                      baseUrl,
                                                                      "test-token",
                                                                      Clock.systemUTC());
        Clock clock = Clock.fixed(NOW, ZoneId.of("Europe/Warsaw"));
        client = new NightscoutWriteClient(NightscoutHttpClientConfig.create(jwtProvider), baseUrl, clock);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    void postsSingleV3TreatmentWithBearerJwt() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(201)
                                         .setBody("{\"status\":201,\"identifier\":\"abc\"}"));

        String identifier = client.addCarb(25, 150, "kanapka");

        assertThat(identifier).isEqualTo("abc");

        server.takeRequest(); // JWT
        RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getPath()).isEqualTo("/api/v3/treatments");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer jwt-1");

        JSONObject body = new JSONObject(request.getBody()
                                                .readUtf8());
        assertThat(body.getString("eventType")).isEqualTo("Meal Bolus");
        assertThat(body.getString("app")).isEqualTo(NightscoutWriteClient.APP);
        assertThat(body.getString("device")).isEqualTo(NightscoutWriteClient.APP);
        assertThat(body.getLong("date")).isEqualTo(NOW.toEpochMilli());
        assertThat(body.getInt("utcOffset")).isEqualTo(120); // CEST
        assertThat(body.getInt("carbs")).isEqualTo(25);
        assertThat(body.getInt("duration")).isEqualTo(150);
        assertThat(body.has("durationInMilliseconds")).isFalse();
        assertThat(body.getString("notes")).isEqualTo("kanapka");
    }

    @Test
    void extendedCarbsCanStartInTheFuture() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(201)
                                         .setBody("{\"status\":201,\"identifier\":\"abc\"}"));
        Instant start = NOW.plusSeconds(30 * 60);

        client.addCarb(20, 360, "• pizza", start);

        server.takeRequest(); // JWT
        JSONObject body = new JSONObject(server.takeRequest()
                                               .getBody()
                                               .readUtf8());
        assertThat(body.getLong("date")).isEqualTo(start.toEpochMilli());
        assertThat(body.getInt("utcOffset")).isEqualTo(120);
        assertThat(body.getInt("carbs")).isEqualTo(20);
        assertThat(body.getInt("duration")).isEqualTo(360);
    }

    @Test
    void doesNotThrowWhenNightscoutRejectsTreatment() {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(400)
                                         .setBody("{\"status\":400,\"message\":\"Bad or missing app field\"}"));

        String identifier = client.addCarb(25, 0, null);

        assertThat(identifier).isNull();
        assertThat(server.getRequestCount()).isEqualTo(2);
    }

    @Test
    void postsNoteTreatment() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(201)
                                         .setBody("{\"status\":201,\"identifier\":\"n1\"}"));

        client.addNote("Założono nowy sensor CGM");

        server.takeRequest(); // JWT
        JSONObject body = new JSONObject(server.takeRequest()
                                               .getBody()
                                               .readUtf8());
        assertThat(body.getString("eventType")).isEqualTo("Note");
        assertThat(body.getString("notes")).isEqualTo("Założono nowy sensor CGM");
        assertThat(body.getLong("date")).isEqualTo(NOW.toEpochMilli());
        assertThat(body.has("carbs")).isFalse();
    }

    @Test
    void postsSiteChangeTherapyEvent() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(201)
                                         .setBody("{\"status\":201,\"identifier\":\"s1\"}"));

        client.addTherapyEvent("Site Change");

        server.takeRequest(); // JWT
        JSONObject body = new JSONObject(server.takeRequest()
                                               .getBody()
                                               .readUtf8());
        assertThat(body.getString("eventType")).isEqualTo("Site Change");
        assertThat(body.getLong("date")).isEqualTo(NOW.toEpochMilli());
        assertThat(body.has("notes")).isFalse();
    }

    @Test
    void postsTemporaryTargetShapedLikeAapsHypoTarget() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(201)
                                         .setBody("{\"status\":201,\"identifier\":\"tt1\"}"));

        client.addTemporaryTarget("Hypo", 160, 120);

        server.takeRequest(); // JWT
        RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getPath()).isEqualTo("/api/v3/treatments");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer jwt-1");
        JSONObject body = new JSONObject(request.getBody()
                                                .readUtf8());
        assertThat(body.getString("eventType")).isEqualTo("Temporary Target");
        assertThat(body.getString("reason")).isEqualTo("Hypo");
        assertThat(body.getString("units")).isEqualTo("mg/dl");
        assertThat(body.getInt("targetTop")).isEqualTo(160);
        assertThat(body.getInt("targetBottom")).isEqualTo(160);
        assertThat(body.getInt("duration")).isEqualTo(120);
        assertThat(body.getLong("durationInMilliseconds")).isEqualTo(7_200_000L);
        assertThat(body.getString("app")).isEqualTo(NightscoutWriteClient.APP);
        assertThat(body.getLong("date")).isEqualTo(NOW.toEpochMilli());
        assertThat(body.has("carbs")).isFalse();
    }

    @Test
    void throwsWhenNightscoutRejectsTemporaryTarget() {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(403)
                                         .setBody("forbidden"));

        assertThatThrownBy(() -> client.addTemporaryTarget("Hypo", 160, 120)).isInstanceOf(IllegalStateException.class)
                                                                              .hasMessageContaining("HTTP 403");
    }

    @Test
    void throwsWhenNightscoutRejectsNote() {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(500)
                                         .setBody("boom"));

        assertThatThrownBy(() -> client.addNote("x")).isInstanceOf(IllegalStateException.class)
                                                      .hasMessageContaining("HTTP 500");
    }

    @Test
    void deleteTreatmentSoftDeletesV3TreatmentSoAapsSeesIt() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(200)
                                         .setBody("{\"status\":200}"));

        client.deleteTreatment("abc-123");

        server.takeRequest(); // JWT
        RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("DELETE");
        assertThat(request.getPath()).isEqualTo("/api/v3/treatments/abc-123");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer jwt-1");
    }

    @Test
    void deleteTreatmentRejectedByNightscoutThrows() {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(500)
                                         .setBody("{\"status\":500}"));

        assertThatThrownBy(() -> client.deleteTreatment("nope"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageStartingWith("Nie udało się usunąć posiłku z Nightscout: HTTP 500");
    }

    @Test
    void deletingAnAlreadyDeletedTreatmentIsFine() {
        server.enqueue(jwtResponse("jwt-1", 4_000_000_000L));
        server.enqueue(new MockResponse().setResponseCode(410)
                                         .setBody("{\"status\":410}"));

        client.deleteTreatment("gone");
    }
}
