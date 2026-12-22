package pl.diabetes.calculator.report.agent;

import com.anthropic.core.ObjectMappers;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportFixture;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.metrics.ReportAnalyzer;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReportAgentTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private final ReportProperties properties = new ReportProperties();
    private final List<MessageCreateParams> requests = new ArrayList<>();
    private final Deque<Message> responses = new LinkedList<>();
    private final ReportAgent agent = new ReportAgent(params -> {
        requests.add(params);
        return responses.removeFirst();
    }, properties);

    private static ReportTools tools() {
        ReportFixture f = new ReportFixture(LocalDate.of(2026, 11, 29), 7).glucose(t -> 120);
        ReportData data = f.build();
        return new ReportTools(data, new ReportAnalyzer(new ReportProperties()).analyze(data), List.of());
    }

    private static Message message(String stopReason, List<Map<String, Object>> content) throws Exception {
        Map<String, Object> m = Map.of("id", "msg_1", "type", "message", "role", "assistant", "model",
                                       "claude-opus-5-5", "content", content, "stop_reason", stopReason,
                                       "usage", Map.of("input_tokens", 1_000_000, "output_tokens", 100_000,
                                                       "cache_creation_input_tokens", 0,
                                                       "cache_read_input_tokens", 0));
        return ObjectMappers.jsonMapper()
                            .readValue(JSON.writeValueAsString(m), Message.class);
    }

    private static Message toolUse(String id, String name, Map<String, Object> input) throws Exception {
        return message("tool_use", List.of(Map.of("type", "tool_use", "id", id, "name", name, "input", input)));
    }

    private static Message finalAnswer() throws Exception {
        Map<String, Object> analysis = Map.ofEntries(Map.entry("summary", "Dobry tydzień."),
                                                     Map.entry("observations", List.of("TIR stabilny")),
                                                     Map.entry("settingsRecommendations", List.of()),
                                                     Map.entry("mealFindings", List.of()),
                                                     Map.entry("timingFindings", List.of()),
                                                     Map.entry("factorFindings", List.of()),
                                                     Map.entry("riskAssessment", List.of()),
                                                     Map.entry("dietTips", List.of()),
                                                     Map.entry("lifestyleTips", List.of()),
                                                     Map.entry("dataGaps", List.of()),
                                                     Map.entry("actions", List.of()),
                                                     Map.entry("progress", List.of()),
                                                     Map.entry("questionsForUser", List.of()));
        return message("end_turn", List.of(Map.of("type", "text", "text", JSON.writeValueAsString(analysis))));
    }

    private static List<ToolResultBlockParam> toolResults(MessageParam param) {
        return param.content()
                    .asContentBlockParams()
                    .stream()
                    .flatMap(b -> b.toolResult()
                                   .stream())
                    .toList();
    }

    @Test
    void runsToolThenReturnsStructuredAnswerWithCost() throws Exception {
        responses.add(toolUse("tu_1", "get_notes", Map.of("period", "tydzien")));
        responses.add(finalAnswer());

        ReportAgent.Result result = agent.run("raport", tools());

        assertThat(result.analysis()
                         .summary()).isEqualTo("Dobry tydzień.");
        assertThat(result.turns()).isEqualTo(2);
        assertThat(result.toolCalls()).isEqualTo(1);
        // two calls of 1 MTok in ($4) + 0.1 MTok out ($2)
        assertThat(result.costUsd()).isEqualTo(12.0);
        List<MessageParam> history = requests.get(1)
                                             .messages();
        assertThat(history).hasSize(3);
        ToolResultBlockParam toolResult = toolResults(history.get(2)).get(0);
        assertThat(toolResult.toolUseId()).isEqualTo("tu_1");
        assertThat(toolResult.isError()).isEmpty();
        assertThat(requests.get(0)
                           .tools()
                           .orElseThrow()).hasSize(ReportTools.SPECS.size() + 2); // + web search, web fetch
        assertThat(requests.get(0)
                           .toolChoice()).isEmpty();
        assertThat(requests.get(0)
                           ._additionalBodyProperties()).containsKey("fallbacks");
    }

    @Test
    void failingToolIsReportedAsErrorResult() throws Exception {
        responses.add(toolUse("tu_1", "get_day_details", Map.of("date", "nie-data")));
        responses.add(finalAnswer());

        agent.run("raport", tools());

        ToolResultBlockParam toolResult = toolResults(requests.get(1)
                                                              .messages()
                                                              .get(2)).get(0);
        assertThat(toolResult.isError()).contains(true);
    }

    @Test
    void lastTurnForbidsToolsAndPreviousTurnAsksForAnswer() throws Exception {
        properties.setMaxTurns(3);
        responses.add(toolUse("tu_1", "get_risk_details", Map.of()));
        responses.add(toolUse("tu_2", "get_risk_details", Map.of()));
        responses.add(finalAnswer());

        ReportAgent.Result result = agent.run("raport", tools());

        assertThat(result.turns()).isEqualTo(3);
        assertThat(requests.get(1)
                           .toolChoice()).isEmpty();
        assertThat(requests.get(2)
                           .toolChoice()
                           .orElseThrow()
                           .isNone()).isTrue();
        MessageParam lastUser = requests.get(2)
                                        .messages()
                                        .get(4);
        assertThat(lastUser.content()
                           .asContentBlockParams()).anySatisfy(b -> assertThat(b.text()
                                                                         .map(t -> t.text())
                                                                         .orElse("")).startsWith(
                "Limit narzędzi wyczerpany"));
    }

    @Test
    void refusalRaisesAgentExceptionWithCost() throws Exception {
        responses.add(message("refusal", List.of()));

        assertThatThrownBy(() -> agent.run("raport", tools())).isInstanceOf(ReportAgent.AgentException.class)
                                                               .hasMessageContaining("odmówił")
                                                               .satisfies(e -> assertThat(
                                                                       ((ReportAgent.AgentException) e).costUsd()).isEqualTo(
                                                                       6.0));
    }

    @Test
    void invalidJsonRaisesAgentException() throws Exception {
        responses.add(message("end_turn", List.of(Map.of("type", "text", "text", "to nie JSON"))));

        assertThatThrownBy(() -> agent.run("raport", tools())).isInstanceOf(ReportAgent.AgentException.class)
                                                               .hasMessageContaining("JSON");
    }

    @Test
    void toolsAreNotStrictButListAllPropertiesAsRequired() {
        ReportTools.SPECS.forEach(spec -> {
            var tool = ReportAgent.tool(spec);
            // strict tools plus the output schema exceeded the API's compiled grammar limit
            assertThat(tool.strict()).isEmpty();
            assertThat(tool.inputSchema()
                           .required()
                           .orElse(List.of())).containsExactlyInAnyOrderElementsOf(spec.properties()
                                                                                       .keySet());
        });
    }

    @Test
    void promptNamesOnlyExistingTools() {
        var names = ReportTools.SPECS.stream()
                                     .map(ReportTools.ToolSpec::name)
                                     .toList();
        var mentioned = java.util.regex.Pattern.compile("get_[a-z_]+")
                                               .matcher(ReportPrompt.SYSTEM)
                                               .results()
                                               .map(java.util.regex.MatchResult::group)
                                               .distinct()
                                               .toList();

        assertThat(mentioned).isNotEmpty()
                             .allSatisfy(n -> assertThat(names).contains(n));
    }

    @Test
    void dayDetailsEventsAndMealsShowTheLoopState() throws Exception {
        LocalDate day = LocalDate.of(2026, 11, 29);
        ReportFixture f = new ReportFixture(day, 7);
        long hypo = f.at(day, 15, 0);
        f.glucose(t -> t >= hypo && t < hypo + 30 * ReportFixture.MIN ? 60 : 120);
        long meal = f.at(day, 12, 0);
        f.carbs(meal, 50, "obiad");
        for (long t = f.start.toEpochMilli(); t < f.end.toEpochMilli(); t += 5 * ReportFixture.MIN) {
            double cob = t >= meal && t < meal + 3 * ReportFixture.HOUR ? 30 : 0;
            f.loopStates.add(new pl.diabetes.calculator.report.data.LoopState(t, 1.0, null, null, null, null,
                                                                               t <= hypo && t >= hypo - 2 * ReportFixture.HOUR ? 2.5 : 0.4,
                                                                               0.1, 0.002, cob, 1.0, null, 90.0, 0.0,
                                                                               "Zamknięta pętla"));
        }
        ReportData data = f.build();
        ReportTools tools = new ReportTools(data, new ReportAnalyzer(new ReportProperties()).analyze(data), List.of());

        var dayJson = JSON.readTree(tools.execute("get_day_details", JSON.readTree("{\"date\": \"2026-11-29\"}")));
        var hour12 = dayJson.path("godziny")
                            .get(12);
        assertThat(hour12.path("cobSr")
                         .asDouble()).isEqualTo(30.0);
        assertThat(hour12.path("iobSr")
                         .asDouble()).isEqualTo(0.4);
        assertThat(hour12.path("aktywnoscUh")
                         .asDouble()).isEqualTo(0.12);
        assertThat(hour12.path("devSuma")
                         .asDouble()).isEqualTo(12.0);
        assertThat(hour12.has("statusPetli")).isFalse();
        var mealJson = dayJson.path("posilki")
                              .get(0);
        assertThat(mealJson.path("iobStart")
                           .asDouble()).isEqualTo(0.4);
        assertThat(mealJson.path("cobStart")
                           .asDouble()).isEqualTo(0.0);

        var events = JSON.readTree(tools.execute("get_glucose_events",
                                                 JSON.readTree("{\"type\": \"hipo\", \"period\": \"tydzien\"}")));
        var loop = events.get(0)
                         .path("petla");
        assertThat(loop.path("start")
                       .path("iob")
                       .asDouble()).isEqualTo(2.5);
        assertThat(loop.path("2hPrzed")
                       .path("iob")
                       .asDouble()).isEqualTo(2.5);
        assertThat(loop.path("eventualBG")
                       .asDouble()).isEqualTo(90.0);
    }
}
