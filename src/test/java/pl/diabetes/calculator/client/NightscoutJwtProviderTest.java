package pl.diabetes.calculator.client;

import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class NightscoutJwtProviderTest {

    private static final long NOW = 1_800_000_000L;

    private MockWebServer server;

    static MockResponse jwtResponse(String token, long exp) {
        return new MockResponse().setBody(String.format(
                "{\"token\":\"%s\",\"sub\":\"calc\",\"permissionGroups\":[],\"iat\":%d,\"exp\":%d}",
                token,
                exp - 28800,
                exp));
    }

    @BeforeEach
    void setUp() throws IOException {
        server = new MockWebServer();
        server.start();
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    private NightscoutJwtProvider provider(long nowEpochSeconds) {
        Clock clock = Clock.fixed(Instant.ofEpochSecond(nowEpochSeconds), ZoneOffset.UTC);
        return new NightscoutJwtProvider(new OkHttpClient(),
                                         server.url("/")
                                               .toString(),
                                         "test-token",
                                         clock);
    }

    @Test
    void fetchesJwtOnceAndCachesIt() throws InterruptedException {
        server.enqueue(jwtResponse("jwt-1", NOW + 3600));
        NightscoutJwtProvider provider = provider(NOW);

        assertThat(provider.getToken()).isEqualTo("jwt-1");
        assertThat(provider.getToken()).isEqualTo("jwt-1");

        assertThat(server.getRequestCount()).isEqualTo(1);
        assertThat(server.takeRequest()
                         .getPath()).isEqualTo("/api/v2/authorization/request/test-token");
    }

    @Test
    void refreshesJwtShortlyBeforeExpiry() {
        server.enqueue(jwtResponse("jwt-1", NOW + NightscoutJwtProvider.REFRESH_MARGIN_SECONDS - 1));
        server.enqueue(jwtResponse("jwt-2", NOW + 3600));
        NightscoutJwtProvider provider = provider(NOW);

        assertThat(provider.getToken()).isEqualTo("jwt-1");
        assertThat(provider.getToken()).isEqualTo("jwt-2");
    }

    @Test
    void invalidateDropsOnlyTheRejectedToken() {
        server.enqueue(jwtResponse("jwt-1", NOW + 3600));
        server.enqueue(jwtResponse("jwt-2", NOW + 3600));
        NightscoutJwtProvider provider = provider(NOW);

        provider.getToken();
        provider.invalidate("some-older-jwt");
        assertThat(provider.getToken()).isEqualTo("jwt-1");

        provider.invalidate("jwt-1");
        assertThat(provider.getToken()).isEqualTo("jwt-2");
    }

    @Test
    void throwsWhenAccessTokenIsRejected() {
        server.enqueue(new MockResponse().setResponseCode(401));
        NightscoutJwtProvider provider = provider(NOW);

        assertThatThrownBy(provider::getToken).isInstanceOf(RuntimeException.class)
                                              .hasMessageContaining("HTTP 401");
    }
}
