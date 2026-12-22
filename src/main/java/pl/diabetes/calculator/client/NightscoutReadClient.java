package pl.diabetes.calculator.client;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.model.nightscout.response.DeviceStatus;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.model.nightscout.response.ProfileResponse;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.model.nightscout.response.V3Response;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Reads from Nightscout API v3 (JWT bearer auth, see {@link NightscoutHttpClientConfig}).
 */
@Component
public class NightscoutReadClient {

    static final int PAGE_SIZE = 1000; // Nightscout API3_MAX_LIMIT
    static final int DEVICE_STATUS_COUNT = 10;
    private static final String ENTRY_TYPE = "food";

    private final OkHttpClient client;
    private final String baseUrl;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Autowired
    public NightscoutReadClient(@Qualifier("nightscoutHttpClient") OkHttpClient client) {
        this(client, NightscoutApi.BASE_URL);
    }

    NightscoutReadClient(OkHttpClient client, String baseUrl) {
        this.client = client;
        this.baseUrl = baseUrl;
    }

    /**
     * A client for another Nightscout address with the access token from env
     * {@code NIGHTSCOUT_ACCESS_TOKEN}, for manual checks against live data
     * (e.g. the public URL from a machine outside the home network). The application itself uses the Spring bean.
     */
    public static NightscoutReadClient forBaseUrl(String baseUrl) {
        NightscoutJwtProvider jwtProvider = new NightscoutJwtProvider(new OkHttpClient(), baseUrl,
                                                                      System.getenv("NIGHTSCOUT_ACCESS_TOKEN"),
                                                                      java.time.Clock.systemUTC());
        return new NightscoutReadClient(NightscoutHttpClientConfig.create(jwtProvider), baseUrl);
    }

    /** The frozen Nightscout food DB; read only by {@code FoodImporter} for the one-time copy into table food (AD-21). */
    public List<FoodItem> getFoodItems() {
        return getAllPages("api/v3/food", Map.of("type$eq", ENTRY_TYPE), new TypeReference<V3Response<List<FoodItem>>>() {
        }).stream()
          .filter(el -> ENTRY_TYPE.equals(el.getType()))
          .collect(Collectors.toList());
    }

    /**
     * @return CGM readings (type {@code sgv}) with {@code from <= date < to}, oldest first
     */
    public List<GlucoseEntry> getEntries(Instant from, Instant to) {
        return getAllPages("api/v3/entries", dateRange(from, to, Map.of("type$eq", "sgv", "fields", "date,sgv,type")),
                           new TypeReference<V3Response<List<GlucoseEntry>>>() {
                           });
    }

    /**
     * @return treatments with {@code from <= date < to}, oldest first
     */
    public List<Treatment> getTreatments(Instant from, Instant to) {
        return getAllPages("api/v3/treatments", dateRange(from, to, Map.of()),
                           new TypeReference<V3Response<List<Treatment>>>() {
                           });
    }

    /**
     * @return treatments of one event type (e.g. {@code Profile Switch}) with {@code from <= date < to}, oldest first
     */
    public List<Treatment> getTreatments(Instant from, Instant to, String eventType) {
        return getAllPages("api/v3/treatments", dateRange(from, to, Map.of("eventType$eq", eventType)),
                           new TypeReference<V3Response<List<Treatment>>>() {
                           });
    }

    /**
     * Raw {@code devicestatus} documents with {@code from <= date < to}, oldest first, cut to {@code fields} (dotted
     * paths, e.g. {@code openaps.suggested.reason}) so the loop's prediction arrays are not downloaded.
     */
    public List<JsonNode> getDeviceStatuses(Instant from, Instant to, String fields) {
        return getAllPages("api/v3/devicestatus", dateRange(from, to, Map.of("fields", fields)),
                           new TypeReference<V3Response<List<JsonNode>>>() {
                           });
    }

    private static Map<String, String> dateRange(Instant from, Instant to, Map<String, String> other) {
        Map<String, String> params = new LinkedHashMap<>(other);
        params.put("date$gte", String.valueOf(from.toEpochMilli()));
        params.put("date$lt", String.valueOf(to.toEpochMilli()));
        params.put("sort", "date"); // stable order, needed for skip-based paging
        return params;
    }

    /**
     * Reads every page of a v3 collection ({@link #PAGE_SIZE} documents per request).
     */
    private <T> List<T> getAllPages(String path, Map<String, String> params, TypeReference<V3Response<List<T>>> type) {
        List<T> all = new ArrayList<>();
        int skip = 0;
        while (true) {
            HttpUrl.Builder url = url(path);
            params.forEach(url::addQueryParameter);
            url.addQueryParameter("limit", String.valueOf(PAGE_SIZE))
               .addQueryParameter("skip", String.valueOf(skip));
            List<T> page = getList(url.build(), type);
            all.addAll(page);
            if (page.size() < PAGE_SIZE) {
                return all;
            }
            skip += PAGE_SIZE;
        }
    }

    /**
     * @return the newest profile document as a one-element list, or an empty list
     */
    public List<ProfileResponse> getProfiles() {
        HttpUrl url = url("api/v3/profile").addQueryParameter("sort$desc", "date")
                                           .addQueryParameter("limit", "1")
                                           .build();
        return getList(url, new TypeReference<V3Response<List<ProfileResponse>>>() {
        });
    }

    /**
     * @return true when Nightscout answers {@code /api/v3/status}; throws otherwise
     */
    public boolean getNightscoutStatus() {
        get(url("api/v3/status").build(), new TypeReference<V3Response<JsonNode>>() {
        });
        return true;
    }

    /**
     * @return the newest device statuses, newest first
     */
    public List<DeviceStatus> getDeviceStatus() {
        HttpUrl url = url("api/v3/devicestatus").addQueryParameter("sort$desc", "date")
                                                .addQueryParameter("limit", String.valueOf(DEVICE_STATUS_COUNT))
                                                .build();
        return getList(url, new TypeReference<V3Response<List<DeviceStatus>>>() {
        });
    }

    private HttpUrl.Builder url(String path) {
        return HttpUrl.get(baseUrl)
                      .newBuilder()
                      .addPathSegments(path);
    }

    private <T> List<T> getList(HttpUrl url, TypeReference<V3Response<List<T>>> type) {
        List<T> result = get(url, type);
        return result == null ? new ArrayList<>() : result;
    }

    private <T> T get(HttpUrl url, TypeReference<V3Response<T>> type) {
        Request request = new Request.Builder().url(url)
                                               .get()
                                               .build();
        try (Response response = client.newCall(request)
                                       .execute()) {
            String body = response.body() == null ? "" : response.body()
                                                                 .string();
            if (!response.isSuccessful()) {
                throw new RuntimeException(String.format("Nightscout %s failed with HTTP %d: %s",
                                                         url.encodedPath(),
                                                         response.code(),
                                                         body));
            }
            return objectMapper.readValue(body, type)
                               .getResult();
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
