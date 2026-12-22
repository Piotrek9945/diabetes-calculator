package pl.diabetes.calculator.client;

import lombok.extern.slf4j.Slf4j;
import okhttp3.*;
import org.json.JSONObject;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Clock;
import java.time.Instant;

/**
 * Writes treatments to Nightscout API v3 (JWT bearer auth, see {@link NightscoutHttpClientConfig}).
 */
@Component
@Profile("prod")
@Slf4j
public class NightscoutWriteClient {

    static final String APP = "diabetes-calculator";
    private static final MediaType JSON = MediaType.parse("application/json; charset=utf-8");

    private final OkHttpClient client;
    private final String baseUrl;
    private final Clock clock;

    @Autowired
    public NightscoutWriteClient(@Qualifier("nightscoutHttpClient") OkHttpClient client) {
        this(client, NightscoutApi.BASE_URL, Clock.systemDefaultZone());
    }

    NightscoutWriteClient(OkHttpClient client, String baseUrl, Clock clock) {
        this.client = client;
        this.baseUrl = baseUrl;
        this.clock = clock;
    }

    /** @return the Nightscout identifier of the new treatment, or null when Nightscout rejected it (logged) */
    public String addCarb(Integer carbs, Integer durationInMinutes, String notes) {
        return addCarb(carbs, durationInMinutes, notes, clock.instant());
    }

    /**
     * Carbs at the given time; a future time is fine (AAPS shows them as future carbs until then).
     *
     * @return the Nightscout identifier of the new treatment, or null when Nightscout rejected it (logged)
     */
    public String addCarb(Integer carbs, Integer durationInMinutes, String notes, Instant at) {
        JSONObject treatment = treatment("Meal Bolus", at);
        treatment.put("carbs", carbs);
        treatment.put("duration", durationInMinutes);
        treatment.put("notes", notes == null ? "" : notes);
        PostResult result = send(treatment);
        if (result.error() != null) {
            log.error("Nie udało się zapisać węglowodanów w Nightscout: {}", result.error());
        }
        return result.identifier();
    }

    /**
     * Soft-deletes a treatment by its API v3 {@code identifier}: Nightscout keeps it with {@code isValid = false} and a
     * new {@code srvModified}, so AndroidAPS (NSClient v3) sees the deletion and invalidates its copy. A permanent
     * delete would leave the carbs in AAPS.
     *
     * @throws IllegalStateException when Nightscout rejects it
     */
    public void deleteTreatment(String identifier) {
        HttpUrl url = HttpUrl.get(baseUrl)
                             .newBuilder()
                             .addPathSegments("api/v3/treatments")
                             .addPathSegment(identifier)
                             .build();
        Request request = new Request.Builder().url(url)
                                               .delete()
                                               .build();
        try (Response response = client.newCall(request)
                                       .execute()) {
            if (response.code() == 404 || response.code() == 410) {
                // Already deleted (410 Gone is a soft-deleted treatment): the wanted state.
                log.info("Treatment {} was already deleted from Nightscout (HTTP {})", identifier, response.code());
                return;
            }
            if (!response.isSuccessful()) {
                String body = response.body() == null ? "" : response.body()
                                                                    .string();
                throw new IllegalStateException("Nie udało się usunąć posiłku z Nightscout: HTTP "
                                                + response.code() + " " + body);
            }
            log.info("Treatment {} deleted from Nightscout", identifier);
        } catch (IOException e) {
            throw new IllegalStateException("Nie udało się usunąć posiłku z Nightscout: brak połączenia", e);
        }
    }

    /**
     * Adds a "Note" treatment (shown on the Nightscout chart).
     *
     * @throws IllegalStateException when Nightscout rejects it, so the caller can tell the user
     */
    public void addNote(String notes) {
        JSONObject treatment = treatment("Note");
        treatment.put("notes", notes);
        String error = post(treatment);
        if (error != null) {
            throw new IllegalStateException("Nie udało się dodać notatki w Nightscout: " + error);
        }
    }

    /**
     * Adds a therapy event without notes, e.g. {@code Site Change} or {@code Insulin Change}: AndroidAPS (NSClient with
     * "receive therapy events") imports it and zeroes the matching age counter.
     *
     * @throws IllegalStateException when Nightscout rejects it
     */
    public void addTherapyEvent(String eventType) {
        String error = post(treatment(eventType));
        if (error != null) {
            throw new IllegalStateException("Nie udało się zapisać zdarzenia " + eventType + " w Nightscout: " + error);
        }
    }

    /**
     * Starts a temporary target now, shaped like the one AndroidAPS 4.0 itself uploads (so AAPS imports it with
     * "accept temp targets from NS" on): {@code targetTop} = {@code targetBottom} in mg/dl, duration in minutes and ms.
     *
     * @param reason AAPS reason text, e.g. {@code Hypo}, {@code Eating Soon}, {@code Activity}
     * @throws IllegalStateException when Nightscout rejects it
     */
    public void addTemporaryTarget(String reason, int targetMgdl, int durationMinutes) {
        JSONObject treatment = treatment("Temporary Target");
        treatment.put("reason", reason);
        treatment.put("units", "mg/dl");
        treatment.put("targetTop", targetMgdl);
        treatment.put("targetBottom", targetMgdl);
        treatment.put("duration", durationMinutes);
        treatment.put("durationInMilliseconds", durationMinutes * 60_000L);
        String error = post(treatment);
        if (error != null) {
            throw new IllegalStateException("Nie udało się ustawić celu tymczasowego w Nightscout: " + error);
        }
    }

    private JSONObject treatment(String eventType) {
        return treatment(eventType, clock.instant());
    }

    private JSONObject treatment(String eventType, Instant at) {
        long date = at.toEpochMilli();
        int utcOffsetInMinutes = clock.getZone()
                                      .getRules()
                                      .getOffset(at)
                                      .getTotalSeconds() / 60;
        JSONObject treatment = new JSONObject();
        treatment.put("eventType", eventType);
        treatment.put("enteredBy", "ha");
        treatment.put("app", APP);
        treatment.put("device", APP);
        treatment.put("date", date);
        treatment.put("utcOffset", utcOffsetInMinutes);
        return treatment;
    }

    /** @return null on success, otherwise the HTTP status and body of the rejection */
    private String post(JSONObject treatment) {
        return send(treatment).error();
    }

    /** Either the identifier of the created treatment (may be null if Nightscout did not return one) or the error. */
    private record PostResult(String identifier, String error) {
    }

    private PostResult send(JSONObject treatment) {
        HttpUrl url = HttpUrl.get(baseUrl)
                             .newBuilder()
                             .addPathSegments("api/v3/treatments")
                             .build();
        Request request = new Request.Builder().url(url)
                                               .post(RequestBody.create(treatment.toString(), JSON))
                                               .build();
        try (Response response = client.newCall(request)
                                       .execute()) {
            String body = response.body() == null ? "" : response.body()
                                                                .string();
            if (response.isSuccessful()) {
                String identifier = body.startsWith("{") ? new JSONObject(body).optString("identifier", null) : null;
                return new PostResult(identifier, null);
            }
            return new PostResult(null, "HTTP " + response.code() + " " + body);
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
