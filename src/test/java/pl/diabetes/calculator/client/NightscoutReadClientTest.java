package pl.diabetes.calculator.client;

import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.nightscout.response.DeviceStatus;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.model.nightscout.response.ProfileResponse;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import okhttp3.HttpUrl;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static pl.diabetes.calculator.client.NightscoutJwtProviderTest.jwtResponse;

class NightscoutReadClientTest {

    private static final long FAR_FUTURE = 4_000_000_000L;

    private MockWebServer server;
    private NightscoutReadClient client;

    private static MockResponse ok(String result) {
        return new MockResponse().setBody("{\"status\":200,\"result\":" + result + "}");
    }

    private static String food(int i) {
        // API v3 shape: no _id, identifier instead
        return String.format("{\"identifier\":\"id-%d\",\"type\":\"food\",\"name\":\"food %d\",\"carbs\":10}", i, i);
    }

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
        client = new NightscoutReadClient(NightscoutHttpClientConfig.create(jwtProvider), baseUrl);
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    void sendsBearerJwtAndUnwrapsEnvelope() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", FAR_FUTURE));
        server.enqueue(ok("[{\"device\":\"aaps\",\"pump\":{\"reservoir\":42}}]"));

        List<DeviceStatus> statuses = client.getDeviceStatus();

        assertThat(statuses).hasSize(1);
        assertThat(statuses.get(0)
                           .getPump()
                           .getReservoir()).isEqualTo(42);
        server.takeRequest(); // JWT
        RecordedRequest request = server.takeRequest();
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer jwt-1");
        assertThat(request.getRequestUrl()
                          .encodedPath()).isEqualTo("/api/v3/devicestatus");
        assertThat(request.getRequestUrl()
                          .queryParameter("sort$desc")).isEqualTo("date");
        assertThat(request.getRequestUrl()
                          .queryParameter("limit")).isEqualTo(String.valueOf(NightscoutReadClient.DEVICE_STATUS_COUNT));
    }

    @Test
    void pagesThroughFoodAndKeepsOnlyFoodType() throws Exception {
        String fullPage = IntStream.range(0, NightscoutReadClient.PAGE_SIZE)
                                   .mapToObj(NightscoutReadClientTest::food)
                                   .collect(Collectors.joining(",", "[", "]"));
        server.enqueue(jwtResponse("jwt-1", FAR_FUTURE));
        server.enqueue(ok(fullPage));
        server.enqueue(ok("[" + food(5000) + ",{\"identifier\":\"q\",\"type\":\"quickpick\"}]"));

        List<FoodItem> items = client.getFoodItems();

        assertThat(items).hasSize(NightscoutReadClient.PAGE_SIZE + 1);
        assertThat(items.get(0)
                        .get_id()).isEqualTo("id-0");
        assertThat(items.get(NightscoutReadClient.PAGE_SIZE)
                        .get_id()).isEqualTo("id-5000");
        // the web UI reads food._id
        assertThat(new ObjectMapper().writeValueAsString(items.get(0))).contains("\"_id\":\"id-0\"")
                                                                       .doesNotContain("identifier");
        server.takeRequest(); // JWT
        RecordedRequest first = server.takeRequest();
        RecordedRequest second = server.takeRequest();
        assertThat(first.getRequestUrl()
                        .queryParameter("type$eq")).isEqualTo("food");
        assertThat(first.getRequestUrl()
                        .queryParameter("skip")).isEqualTo("0");
        assertThat(second.getRequestUrl()
                         .queryParameter("skip")).isEqualTo(String.valueOf(NightscoutReadClient.PAGE_SIZE));
    }

    @Test
    void readsGlucoseEntriesInDateRangeAcrossPages() throws Exception {
        String fullPage = IntStream.range(0, NightscoutReadClient.PAGE_SIZE)
                                   .mapToObj(i -> "{\"date\":" + (1_000_000L + i) + ",\"sgv\":120,\"type\":\"sgv\"}")
                                   .collect(Collectors.joining(",", "[", "]"));
        server.enqueue(jwtResponse("jwt-1", FAR_FUTURE));
        server.enqueue(ok(fullPage));
        server.enqueue(ok("[{\"date\":2000000,\"sgv\":95,\"type\":\"sgv\",\"direction\":\"Flat\"}]"));

        List<GlucoseEntry> entries = client.getEntries(Instant.ofEpochMilli(1_000_000L),
                                                       Instant.ofEpochMilli(3_000_000L));

        assertThat(entries).hasSize(NightscoutReadClient.PAGE_SIZE + 1);
        assertThat(entries.get(NightscoutReadClient.PAGE_SIZE)
                          .getSgv()).isEqualTo(95);
        server.takeRequest(); // JWT
        HttpUrl first = server.takeRequest()
                              .getRequestUrl();
        assertThat(first.encodedPath()).isEqualTo("/api/v3/entries");
        assertThat(first.queryParameter("type$eq")).isEqualTo("sgv");
        assertThat(first.queryParameter("date$gte")).isEqualTo("1000000");
        assertThat(first.queryParameter("date$lt")).isEqualTo("3000000");
        assertThat(first.queryParameter("sort")).isEqualTo("date");
        assertThat(server.takeRequest()
                         .getRequestUrl()
                         .queryParameter("skip")).isEqualTo(String.valueOf(NightscoutReadClient.PAGE_SIZE));
    }

    @Test
    void readsAapsTreatments() throws Exception {
        server.enqueue(jwtResponse("jwt-1", FAR_FUTURE));
        server.enqueue(ok("[{\"eventType\":\"Temp Basal\",\"date\":1000,\"rate\":1.6,\"percent\":60,"
                                  + "\"durationInMilliseconds\":1800000,\"type\":\"NORMAL\"},"
                                  + "{\"eventType\":\"Correction Bolus\",\"date\":2000,\"insulin\":0.3,\"type\":\"SMB\"},"
                                  + "{\"eventType\":\"Meal Bolus\",\"date\":3000,\"carbs\":20,\"notes\":\"1 sztuka banan\","
                                  + "\"unknownField\":true}]"));

        List<Treatment> treatments = client.getTreatments(Instant.ofEpochMilli(0), Instant.ofEpochMilli(5000));

        assertThat(treatments).hasSize(3);
        assertThat(treatments.get(0)
                             .durationMillis()).isEqualTo(1_800_000L);
        assertThat(treatments.get(1)
                             .isSmb()).isTrue();
        assertThat(treatments.get(2)
                             .getNotes()).isEqualTo("1 sztuka banan");
        server.takeRequest(); // JWT
        assertThat(server.takeRequest()
                         .getRequestUrl()
                         .encodedPath()).isEqualTo("/api/v3/treatments");
    }

    @Test
    void readsNewestProfileWithEpochMillisDate() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", FAR_FUTURE));
        server.enqueue(ok("[{\"_id\":\"p\",\"defaultProfile\":\"Default\",\"date\":1764460800000," + "\"store\":{\"Default\":{\"dia\":5}}}]"));

        List<ProfileResponse> profiles = client.getProfiles();

        assertThat(profiles).hasSize(1);
        assertThat(profiles.get(0)
                           .getDate()
                           .getTime()).isEqualTo(1764460800000L);
        server.takeRequest(); // JWT
        RecordedRequest request = server.takeRequest();
        assertThat(request.getRequestUrl()
                          .queryParameter("sort$desc")).isEqualTo("date");
        assertThat(request.getRequestUrl()
                          .queryParameter("limit")).isEqualTo("1");
    }

    @Test
    void retriesOnceWithFreshJwtAfter401() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-old", FAR_FUTURE));
        server.enqueue(new MockResponse().setResponseCode(401)
                                         .setBody("{\"status\":401,\"message\":\"Bad access token or JWT\"}"));
        server.enqueue(jwtResponse("jwt-new", FAR_FUTURE));
        server.enqueue(ok("{\"version\":\"15.0.9\"}"));

        assertThat(client.getNightscoutStatus()).isTrue();

        server.takeRequest(); // JWT
        assertThat(server.takeRequest()
                         .getHeader("Authorization")).isEqualTo("Bearer jwt-old");
        server.takeRequest(); // JWT refresh
        assertThat(server.takeRequest()
                         .getHeader("Authorization")).isEqualTo("Bearer jwt-new");
    }

    @Test
    void statusThrowsWhenNightscoutKeepsRejecting() {
        server.enqueue(jwtResponse("jwt-1", FAR_FUTURE));
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(jwtResponse("jwt-2", FAR_FUTURE));
        server.enqueue(new MockResponse().setResponseCode(401));

        assertThatThrownBy(client::getNightscoutStatus).isInstanceOf(RuntimeException.class)
                                                       .hasMessageContaining("HTTP 401");
        assertThat(server.getRequestCount()).isEqualTo(4);
    }

    @Test
    void deviceStatusesAskOnlyForTheGivenFieldsInTheDateRange() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", FAR_FUTURE));
        server.enqueue(ok("[{\"date\":1000,\"openaps\":{\"suggested\":{\"sensitivityRatio\":1.1}}}]"));

        List<com.fasterxml.jackson.databind.JsonNode> docs = client.getDeviceStatuses(Instant.ofEpochMilli(500),
                                                                                       Instant.ofEpochMilli(2000),
                                                                                       "openaps.suggested.sensitivityRatio");

        assertThat(docs).hasSize(1);
        assertThat(docs.get(0)
                       .at("/openaps/suggested/sensitivityRatio")
                       .asDouble()).isEqualTo(1.1);
        server.takeRequest(); // JWT
        HttpUrl url = server.takeRequest()
                            .getRequestUrl();
        assertThat(url.encodedPath()).isEqualTo("/api/v3/devicestatus");
        assertThat(url.queryParameter("fields")).isEqualTo("openaps.suggested.sensitivityRatio");
        assertThat(url.queryParameter("date$gte")).isEqualTo("500");
        assertThat(url.queryParameter("date$lt")).isEqualTo("2000");
    }
}
