package pl.diabetes.calculator.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HomeAssistantTodoistClientTest {

    private final MockWebServer server = new MockWebServer();
    private HomeAssistantTodoistClient client;

    @BeforeEach
    void setUp() throws IOException {
        server.start();
        client = new HomeAssistantTodoistClient(server.url("/").toString(), "secret");
    }

    @AfterEach
    void tearDown() throws IOException {
        server.shutdown();
    }

    @Test
    void postsTheTaskToTheTodoistAction() throws Exception {
        server.enqueue(new MockResponse().setBody("[]"));

        client.createTask(TodoistTask.builder()
                                     .content("Wymień sensor")
                                     .description("1. a\n2. b")
                                     .project("Zadania")
                                     .labels(List.of("zdrowie"))
                                     .priority(4)
                                     .dueDateString("in 7 days at 10:00")
                                     .build());

        RecordedRequest request = server.takeRequest();
        assertThat(request.getMethod()).isEqualTo("POST");
        assertThat(request.getPath()).isEqualTo("/api/services/todoist/new_task");
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer secret");
        JsonNode body = new ObjectMapper().readTree(request.getBody()
                                                           .readUtf8());
        assertThat(body.get("content").asText()).isEqualTo("Wymień sensor");
        assertThat(body.get("description").asText()).isEqualTo("1. a\n2. b");
        assertThat(body.get("project").asText()).isEqualTo("Zadania");
        assertThat(body.get("labels").get(0).asText()).isEqualTo("zdrowie");
        assertThat(body.get("priority").asInt()).isEqualTo(4);
        assertThat(body.get("due_date_string").asText()).isEqualTo("in 7 days at 10:00");
        assertThat(body.has("section")).isFalse();
        assertThat(body.has("reminder_date_string")).isFalse();
    }

    @Test
    void anErrorAnswerThrowsWithTheReason() {
        server.enqueue(new MockResponse().setResponseCode(400)
                                         .setBody("{\"message\":\"Project Zadania not found\"}"));

        assertThatThrownBy(() -> client.createTask(TodoistTask.builder()
                                                              .content("x")
                                                              .build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HTTP 400")
                .hasMessageContaining("Project Zadania not found");
    }

    @Test
    void withoutATokenNothingIsSent() {
        HomeAssistantTodoistClient unconfigured = new HomeAssistantTodoistClient(server.url("/").toString(), "");

        assertThatThrownBy(() -> unconfigured.createTask(TodoistTask.builder()
                                                                    .content("x")
                                                                    .build()))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HA_TOKEN");
        assertThat(server.getRequestCount()).isZero();
    }

    @Test
    void aTaskNeedsATitleAndAValidPriority() {
        assertThatThrownBy(() -> TodoistTask.builder()
                                            .content(" ")
                                            .build()).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> TodoistTask.builder()
                                            .content("x")
                                            .priority(5)
                                            .build()).isInstanceOf(IllegalArgumentException.class);
    }
}
