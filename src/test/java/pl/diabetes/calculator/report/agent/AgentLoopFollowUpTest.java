package pl.diabetes.calculator.report.agent;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportProperties;

import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentLoopFollowUpTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Map<String, Object> MAIN_SCHEMA = Map.of("type", "object", "properties",
                                                                  Map.of("summary", Map.of("type", "string")));
    private static final Map<String, Object> PART_SCHEMA = Map.of("type", "object", "properties",
                                                                  Map.of("overview", Map.of("type", "string"),
                                                                         "level", Map.of("type", "string", "enum",
                                                                                         List.of("niska", "wysoka"))),
                                                                  "required", List.of("overview"));

    public record Part(String overview, String level) {
    }

    public record Answer(String summary, Part nutrition) {
    }

    private final List<MessageCreateParams> requests = new ArrayList<>();
    private final Deque<Object> responses = new LinkedList<>();
    private final AgentLoop<Answer> loop = new AgentLoop<>(params -> {
        requests.add(params);
        Object next = responses.removeFirst();
        if (next instanceof RuntimeException e) {
            throw e;
        }
        return (Message) next;
    }, new ReportProperties(), new AgentLoop.Definition<>("system", MAIN_SCHEMA, Answer.class, List.of(),
                                                        new AgentLoop.FollowUp("nutrition", "Teraz nutrition.",
                                                                               PART_SCHEMA)));

    private static Message answer(String text) throws Exception {
        return message(List.of(Map.of("type", "text", "text", text)), "end_turn");
    }

    private static Message submit(String inputJson) throws Exception {
        return message(List.of(Map.of("type", "tool_use", "id", "toolu_1", "name", "submit_nutrition", "input",
                                      JSON.readValue(inputJson, Map.class))), "tool_use");
    }

    private static Message message(List<Map<String, Object>> content, String stop) throws Exception {
        Map<String, Object> m = Map.of("id", "msg_1", "type", "message", "role", "assistant", "model",
                                       "claude-opus-5-5", "content", content,
                                       "stop_reason", stop,
                                       "usage", Map.of("input_tokens", 1_000_000, "output_tokens", 100_000,
                                                       "cache_creation_input_tokens", 0,
                                                       "cache_read_input_tokens", 0));
        return ObjectMappers.jsonMapper()
                            .readValue(JSON.writeValueAsString(m), Message.class);
    }

    private static String body(MessageCreateParams params) throws Exception {
        return ObjectMappers.jsonMapper()
                            .writeValueAsString(params._body());
    }

    @Test
    void followUpComesThroughTheSubmitToolWithUnchangedRequestShapeAndIsMergedUnderItsField() throws Exception {
        responses.add(answer("{\"summary\":\"Dobry miesiąc.\"}"));
        responses.add(submit("{\"overview\":\"Dieta ok.\"}"));

        AgentLoop.Result<Answer> result = loop.run("Dane", (name, input) -> "{}");

        assertThat(result.analysis()
                         .summary()).isEqualTo("Dobry miesiąc.");
        assertThat(result.analysis()
                         .nutrition()
                         .overview()).isEqualTo("Dieta ok.");
        assertThat(JSON.readTree(result.json())
                       .get("nutrition")
                       .get("overview")
                       .asText()).isEqualTo("Dieta ok.");
        assertThat(result.partialError()).isNull();
        assertThat(result.turns()).isEqualTo(2);
        assertThat(result.costUsd()).isEqualTo(2 * (4.0 + 2.0));
        // same tools and output format in both requests, so the follow-up reads the conversation from the cache
        assertThat(JSON.readTree(body(requests.get(0)))
                       .get("tools")).isEqualTo(JSON.readTree(body(requests.get(1)))
                                                    .get("tools"));
        assertThat(JSON.readTree(body(requests.get(0)))
                       .get("output_config")).isEqualTo(JSON.readTree(body(requests.get(1)))
                                                            .get("output_config"));
        assertThat(body(requests.get(0))).contains("submit_nutrition")
                                         .contains("\"overview\"");
        List<MessageParam> history = requests.get(1)
                                             .messages();
        assertThat(history).hasSize(3);
        assertThat(history.get(1)
                          .role()).isEqualTo(MessageParam.Role.ASSISTANT);
        assertThat(history.get(2)
                          .content()
                          .asString()).isEqualTo("Teraz nutrition.");
    }

    @Test
    void failedFollowUpKeepsTheMainAnswerAndSaysWhy() throws Exception {
        responses.add(answer("{\"summary\":\"Dobry miesiąc.\"}"));
        responses.add(new RuntimeException("400 grammar"));

        AgentLoop.Result<Answer> result = loop.run("Dane", (name, input) -> "{}");

        assertThat(result.analysis()
                         .summary()).isEqualTo("Dobry miesiąc.");
        assertThat(result.analysis()
                         .nutrition()).isNull();
        assertThat(result.partialError()).isEqualTo("błąd API: 400 grammar");
        assertThat(result.costUsd()).isEqualTo(4.0 + 2.0);
    }

    @Test
    void brokenMainAnswerFailsWithoutAskingForTheFollowUp() throws Exception {
        responses.add(answer("to nie JSON"));

        assertThatThrownBy(() -> loop.run("Dane", (name, input) -> "{}"))
                .isInstanceOf(ReportAgent.AgentException.class)
                .hasMessage("nieprawidłowy JSON odpowiedzi");
        assertThat(requests).hasSize(1);
    }

    @Test
    void badSubmitGoesBackAsToolErrorAndTextInsteadOfTheToolIsAskedAgain() throws Exception {
        responses.add(answer("{\"summary\":\"Dobry miesiąc.\"}"));
        responses.add(answer("{\"summary\":\"to nie ta część\"}"));
        responses.add(submit("{\"level\":\"średnia\"}"));
        responses.add(submit("{\"overview\":\"Dieta ok.\",\"level\":\"niska\"}"));

        AgentLoop.Result<Answer> result = loop.run("Dane", (name, input) -> "{}");

        assertThat(result.analysis()
                         .nutrition()
                         .overview()).isEqualTo("Dieta ok.");
        assertThat(result.partialError()).isNull();
        assertThat(body(requests.get(2))).contains("wywołaniem narzędzia submit_nutrition");
        assertThat(body(requests.get(3))).contains("nutrition.overview: brak")
                                         .contains("\"is_error\":true");
    }

    @Test
    void submitBeforeTheMainAnswerIsRefused() throws Exception {
        responses.add(submit("{\"overview\":\"za wcześnie\"}"));
        responses.add(answer("{\"summary\":\"Dobry miesiąc.\"}"));
        responses.add(submit("{\"overview\":\"Dieta ok.\"}"));

        AgentLoop.Result<Answer> result = loop.run("Dane", (name, input) -> "{}");

        assertThat(result.analysis()
                         .summary()).isEqualTo("Dobry miesiąc.");
        assertThat(result.analysis()
                         .nutrition()
                         .overview()).isEqualTo("Dieta ok.");
        assertThat(body(requests.get(1))).contains("Jeszcze nie");
    }

    @Test
    void problemsFindMissingFieldsEnumsAndTypes() throws Exception {
        Map<String, Object> schema = Map.of("type", "object", "required", List.of("a", "b"), "properties",
                                            Map.of("a", Map.of("type", "array", "items",
                                                               Map.of("type", "integer")),
                                                   "b", Map.of("type", "string", "enum", List.of("x"))));

        assertThat(AgentLoop.problems(schema, JSON.readTree("{\"a\":[1,\"2\"],\"b\":\"y\"}"), "n"))
                .containsExactlyInAnyOrder("n.a[1]: oczekiwana liczba całkowita", "n.b: \"y\" spoza [x]");
        assertThat(AgentLoop.problems(schema, JSON.readTree("{\"a\":[]}"), "n")).containsExactly("n.b: brak");
        assertThat(AgentLoop.problems(schema, JSON.readTree("{\"a\":[3],\"b\":\"x\"}"), "n")).isEmpty();
    }
}
