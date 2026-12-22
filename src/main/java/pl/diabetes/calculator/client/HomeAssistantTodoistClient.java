package pl.diabetes.calculator.client;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.extern.slf4j.Slf4j;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.Duration;

/**
 * Creates Todoist tasks through Home Assistant's REST API: {@code POST /api/services/todoist/new_task} with the
 * long-lived token {@code HA_TOKEN} ({@code home-assistant.url}). Home Assistant holds the Todoist account, so the
 * backend needs no Todoist token. Unlike a webhook, the call answers an error when Todoist rejects the task (HA waits
 * for the action), so the caller knows whether the task exists.
 */
@Slf4j
@Component
public class HomeAssistantTodoistClient {

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");

    private final String baseUrl;
    private final String token;
    /** HA calls Todoist's cloud API before it answers. */
    private final OkHttpClient client = new OkHttpClient.Builder().callTimeout(Duration.ofSeconds(15))
                                                                   .build();
    private final ObjectMapper mapper = new ObjectMapper();

    public HomeAssistantTodoistClient(@Value("${home-assistant.url:}") String baseUrl,
                                      @Value("${home-assistant.token:}") String token) {
        this.baseUrl = baseUrl;
        this.token = token;
    }

    /** Throws {@link IllegalStateException} with a Polish message when the task was not created. */
    public void createTask(TodoistTask task) {
        if (baseUrl.isBlank() || token.isBlank()) {
            throw new IllegalStateException("Home Assistant nie jest skonfigurowany (home-assistant.url, HA_TOKEN)");
        }
        HttpUrl url = HttpUrl.get(baseUrl.endsWith("/") ? baseUrl : baseUrl + "/")
                             .newBuilder("api/services/todoist/new_task")
                             .build();
        Request request = new Request.Builder().url(url)
                                               .header("Authorization", "Bearer " + token)
                                               .post(RequestBody.create(json(task), JSON))
                                               .build();
        try (Response response = client.newCall(request)
                                       .execute()) {
            if (!response.isSuccessful()) {
                String body = response.body() == null ? "" : response.body().string();
                log.warn("Todoist task '{}': Home Assistant answered HTTP {}: {}", task.content(), response.code(), body);
                throw new IllegalStateException("Home Assistant HTTP " + response.code()
                                                + (body.isBlank() ? "" : ": " + abbreviate(body)));
            }
            log.info("Todoist task '{}' created through Home Assistant", task.content());
        } catch (IOException e) {
            throw new IllegalStateException("Home Assistant: " + e.getMessage(), e);
        }
    }

    private String json(TodoistTask task) {
        try {
            return mapper.writeValueAsString(task.serviceData());
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String abbreviate(String text) {
        String single = text.strip().replaceAll("\\s+", " ");
        return single.length() <= 200 ? single : single.substring(0, 200) + "…";
    }
}
