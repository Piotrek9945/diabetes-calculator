package pl.diabetes.calculator.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Clock;

/**
 * Exchanges the Nightscout access token for a JWT ({@code GET /api/v2/authorization/request/<accessToken>})
 * and caches it until shortly before it expires.
 */
@Component
public class NightscoutJwtProvider {

    static final long REFRESH_MARGIN_SECONDS = 5 * 60;

    private final OkHttpClient client;
    private final String baseUrl;
    private final String accessToken;
    private final Clock clock;
    private final ObjectMapper objectMapper = new ObjectMapper();

    private String token;
    private long expiresAtEpochSeconds;

    @Autowired
    public NightscoutJwtProvider(@Value("${nightscout.access-token:}") String accessToken) {
        this(new OkHttpClient(), NightscoutApi.BASE_URL, accessToken, Clock.systemUTC());
    }

    NightscoutJwtProvider(OkHttpClient client, String baseUrl, String accessToken, Clock clock) {
        this.client = client;
        this.baseUrl = baseUrl;
        this.accessToken = accessToken;
        this.clock = clock;
    }

    public synchronized String getToken() {
        if (accessToken == null || accessToken.isBlank()) {
            throw new IllegalStateException("Nightscout nie jest skonfigurowany (nightscout.access-token, NIGHTSCOUT_ACCESS_TOKEN)");
        }
        long now = clock.instant()
                        .getEpochSecond();
        if (token == null || now >= expiresAtEpochSeconds - REFRESH_MARGIN_SECONDS) {
            refresh();
        }
        return token;
    }

    /**
     * Drops the cached JWT if it is the one Nightscout rejected, so the next {@link #getToken()} fetches a new one.
     */
    public synchronized void invalidate(String rejectedToken) {
        if (token != null && token.equals(rejectedToken)) {
            token = null;
        }
    }

    private void refresh() {
        HttpUrl url = HttpUrl.get(baseUrl)
                             .newBuilder()
                             .addPathSegments("api/v2/authorization/request")
                             .addPathSegment(accessToken)
                             .build();
        Request request = new Request.Builder().url(url)
                                               .get()
                                               .build();
        try (Response response = client.newCall(request)
                                       .execute()) {
            if (!response.isSuccessful()) {
                throw new RuntimeException(String.format(
                        "Nightscout JWT request failed with HTTP %d (wrong or unknown access token?)",
                        response.code()));
            }
            String body = response.body() == null ? "" : response.body()
                                                                 .string();
            JsonNode json = objectMapper.readTree(body);
            JsonNode tokenNode = json.get("token");
            JsonNode expNode = json.get("exp");
            if (tokenNode == null || expNode == null) {
                throw new RuntimeException("Nightscout JWT response has no token or exp field");
            }
            token = tokenNode.asText();
            expiresAtEpochSeconds = expNode.asLong();
        } catch (IOException e) {
            throw new RuntimeException("Nightscout JWT request failed", e);
        }
    }
}
