package pl.diabetes.calculator.client;

import lombok.extern.slf4j.Slf4j;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

@Slf4j
@Component
public class HomeAssistantClient {

    static final String LINE_SEPARATOR = " | ";
    private static final String PROTOCOL = "https";
    private static final String HOST = "ha-webhook.piotrek9945.uk";
    private final OkHttpClient client = new OkHttpClient();
    /** The id of the notification webhook is its only protection, so it is configuration, not code. */
    private final String webhookId;

    public HomeAssistantClient(@Value("${home-assistant.notify-webhook-id:}") String webhookId) {
        this.webhookId = webhookId;
    }

    /** Tag of the meal notifications (the meal added and the missing-bolus reminder replace each other). */
    public static final String MEAL_TAG = "meal_list";
    /** The meal notifications disappear on their own after 30 minutes. */
    public static final int MEAL_TIMEOUT_SECONDS = 30 * 60;
    /** Tag of the "time to change the infusion set" notification. */
    public static final String INFUSION_SET_TAG = "infusion_set";

    public void sendNotification(String message) {
        call(notificationUrl(message));
    }

    /**
     * A notification with a {@code tag} (a new one with the same tag replaces the old one, also on the watch) and, when
     * {@code timeoutSeconds} is above 0, a time after which it disappears. The tag and the timeout are passed to the
     * Home Assistant automation behind the webhook as the query parameters {@code tag} and {@code timeout}.
     */
    public void sendNotification(String message, String tag, int timeoutSeconds) {
        call(notificationUrl(message, tag, timeoutSeconds));
    }

    /** Removes the notification with this tag from the phone and the watch ({@code clear=true} for the webhook). */
    public void clearNotification(String tag) {
        call(baseUrl() + "?clear=true&tag=" + URLEncoder.encode(tag, StandardCharsets.UTF_8));
    }

    /**
     * The webhook answers HTTP 400 to a message with a line break (checked 2026-12-10 with CR, LF and CRLF), so each run
     * of line breaks becomes {@value #LINE_SEPARATOR}. The text is encoded as UTF-8 explicitly: the server's default
     * charset is a Windows code page.
     */
    String notificationUrl(String message) {
        String singleLine = message.strip().replaceAll("\\s*[\\r\\n]+\\s*", LINE_SEPARATOR);
        return baseUrl() + "?message=" + URLEncoder.encode(singleLine, StandardCharsets.UTF_8);
    }

    String notificationUrl(String message, String tag, int timeoutSeconds) {
        String url = notificationUrl(message) + "&tag=" + URLEncoder.encode(tag, StandardCharsets.UTF_8);
        return timeoutSeconds > 0 ? url + "&timeout=" + timeoutSeconds : url;
    }

    private String baseUrl() {
        return String.format("%s://%s/api/webhook/%s", PROTOCOL, HOST, webhookId);
    }

    private void call(String url) {
        if (webhookId.isBlank()) {
            log.warn("Home Assistant: no notification webhook (home-assistant.notify-webhook-id, HA_NOTIFY_WEBHOOK_ID)");
            return;
        }
        Request request = new Request.Builder().url(url)
                                               .get()
                                               .build();
        try (Response response = client.newCall(request)
                                       .execute()) {
            if (response.isSuccessful()) {
                log.info("Home Assistant webhook called, HTTP {}", response.code());
            } else {
                String body = response.body() == null ? "" : response.body().string();
                log.warn("Home Assistant webhook answered HTTP {}: {}", response.code(), body);
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }
}
