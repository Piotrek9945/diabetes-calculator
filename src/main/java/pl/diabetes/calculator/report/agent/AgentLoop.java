package pl.diabetes.calculator.report.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlock;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.WebFetchTool20260318;
import com.anthropic.models.messages.WebSearchTool20260318;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.MessageParam;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolChoiceNone;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUseBlock;
import com.anthropic.models.messages.Usage;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import lombok.extern.slf4j.Slf4j;
import pl.diabetes.calculator.report.ReportProperties;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Manual tool-use loop on the Messages API, shared by the weekly and the monthly report: Claude reads the summary in
 * the first message, calls the report's tools for details and ends with structured output of type {@code T} (the
 * {@link Definition}'s schema). The whole assistant message, thinking blocks included, goes back into the history on
 * every turn. After {@code maxTurns - 1} tool rounds the last call forbids tools. Model, effort, limits and prices come
 * from {@link ReportProperties}.
 */
@Slf4j
public class AgentLoop<T> {

    /** Server-side refusal fallback, as in the meal photo estimator. */
    private static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    /**
     * Sites the server-side web tools may open: the AndroidAPS source code and its documentation, so the agent can
     * check how a setting works in the AAPS version the user runs; also the calculator's own public repository
     * ({@code CalculatorSources}).
     */
    static final List<String> WEB_DOMAINS = List.of("github.com", "raw.githubusercontent.com",
                                                     "androidaps.readthedocs.io");
    /** Per API call; a source file can be long, so one fetch is capped. */
    static final long WEB_SEARCH_MAX_USES = 3;
    static final long WEB_FETCH_MAX_USES = 4;
    static final long WEB_FETCH_MAX_CONTENT_TOKENS = 30_000;
    /** Web search price (USD per search, $10 per 1000); fetches cost only their tokens. */
    static final double WEB_SEARCH_USD = 0.01;

    /**
     * What the agent is: system prompt (cached), final answer schema and type, tools, and an optional follow-up that
     * asks for one more part of the answer in the same conversation.
     */
    public record Definition<T>(String system, Map<String, Object> schema, Class<T> type,
                                List<ReportTools.ToolSpec> tools, FollowUp followUp, boolean web) {

        public Definition(String system, Map<String, Object> schema, Class<T> type,
                          List<ReportTools.ToolSpec> tools) {
            this(system, schema, type, tools, null, false);
        }

        public Definition(String system, Map<String, Object> schema, Class<T> type,
                          List<ReportTools.ToolSpec> tools, FollowUp followUp) {
            this(system, schema, type, tools, followUp, false);
        }
    }

    /**
     * A second structured answer asked for after the first one, in the same conversation (thinking, tool results and
     * cache carry over), with its own schema. It exists because one schema with both parts compiles into a grammar
     * the API rejects ("compiled grammar is too large"). The answer is stored under {@code field} of the first one.
     * <p>
     * The model hands it in by calling the tool {@link #toolName()}, which is defined (not strict) in every request
     * from the first one: tools and the output format stay the same in all requests, so the follow-up reads the whole
     * conversation from the prompt cache. (Switching the output format to this schema invalidated the cache and wrote
     * the whole conversation again, ~40% of the monthly report's cost.) Without a grammar the input is checked by
     * {@link #problems}: required fields, enums, types; a bad input goes back as a tool error to fix.
     */
    public record FollowUp(String field, String message, Map<String, Object> schema) {

        public String toolName() {
            return "submit_" + field;
        }
    }

    /** Runs one tool call; a thrown exception becomes an {@code is_error} tool result. */
    public interface Tools {
        String execute(String name, JsonNode input) throws Exception;
    }

    /** @param partialError why the follow-up part is missing (the main answer is still there); null when complete */
    public record Result<T>(T analysis, String json, double costUsd, int turns, int toolCalls, String partialError) {

        public Result(T analysis, String json, double costUsd, int turns, int toolCalls) {
            this(analysis, json, costUsd, turns, toolCalls, null);
        }
    }

    /** One structured answer: the JSON text and what it took. */
    private record Stage(String json, double cost, int turns, int toolCalls) {
    }

    private final Function<MessageCreateParams, Message> sender;
    private final ReportProperties properties;
    private final Definition<T> definition;
    private final ObjectMapper mapper = new ObjectMapper();

    public AgentLoop(String apiKey, ReportProperties properties, Definition<T> definition) {
        this(client(apiKey, properties), properties, definition);
    }

    private AgentLoop(AnthropicClient client, ReportProperties properties, Definition<T> definition) {
        this(params -> streamed(client, params), properties, definition);
    }

    /**
     * Streams the call and collects it into one {@link Message}: thinking at high effort plus a long answer needs a
     * max_tokens the SDK accepts only for streaming requests (no HTTP timeout on a long generation).
     */
    static Message streamed(AnthropicClient client, MessageCreateParams params) {
        MessageAccumulator accumulator = MessageAccumulator.create();
        try (StreamResponse<RawMessageStreamEvent> stream = client.messages()
                                                                   .createStreaming(params)) {
            stream.stream()
                  .forEach(accumulator::accumulate);
        }
        return accumulator.message();
    }

    AgentLoop(Function<MessageCreateParams, Message> sender, ReportProperties properties, Definition<T> definition) {
        this.sender = sender;
        this.properties = properties;
        this.definition = definition;
    }

    private static AnthropicClient client(String apiKey, ReportProperties properties) {
        return AnthropicOkHttpClient.builder()
                                    .apiKey(apiKey)
                                    .timeout(Duration.ofSeconds(properties.getTimeoutSeconds()))
                                    .maxRetries(2)
                                    .build();
    }

    public Result<T> run(String firstMessage, Tools tools) {
        return run(firstMessage, null, tools);
    }

    /** {@code png}: an image (the daily glucose profile chart) shown before the text; null = text only. */
    public Result<T> run(String firstMessage, byte[] png, Tools tools) {
        List<MessageParam> messages = new ArrayList<>();
        if (png == null) {
            messages.add(MessageParam.ofUser(firstMessage));
        } else {
            messages.add(MessageParam.ofUserOfContentBlockParams(List.of(
                    ContentBlockParam.ofImage(ImageBlockParam.builder()
                                                             .source(Base64ImageSource.builder()
                                                                                      .data(java.util.Base64.getEncoder()
                                                                                                            .encodeToString(png))
                                                                                      .mediaType(Base64ImageSource.MediaType.IMAGE_PNG)
                                                                                      .build())
                                                             .build()),
                    ContentBlockParam.ofText(TextBlockParam.builder()
                                                           .text(firstMessage)
                                                           .build()))));
        }
        Stage main = stage(messages, tools, 0, null);
        String json = main.json();
        double cost = main.cost();
        int turns = main.turns();
        int toolCalls = main.toolCalls();
        T analysis = read(json, cost);
        String partialError = null;
        FollowUp followUp = definition.followUp();
        if (followUp != null) {
            messages.add(MessageParam.ofUser(followUp.message()));
            try {
                Stage part = stage(messages, tools, cost, followUp);
                cost = part.cost();
                turns += part.turns();
                toolCalls += part.toolCalls();
                String merged = merge(json, followUp.field(), part.json(), cost);
                analysis = read(merged, cost);
                json = merged;
            } catch (ReportAgent.AgentException e) {
                log.warn("Raport AI: część {} nie powiodła się, raport bez niej: {}", followUp.field(),
                         e.getMessage());
                cost = Math.max(cost, e.costUsd());
                partialError = e.getMessage();
            }
        }
        return new Result<>(analysis, json, cost, turns, toolCalls, partialError);
    }

    private T read(String json, double cost) {
        try {
            return mapper.readValue(json, definition.type());
        } catch (Exception e) {
            throw new ReportAgent.AgentException("nieprawidłowy JSON odpowiedzi", cost, e);
        }
    }

    /** The first answer with the follow-up's answer under {@code field}. */
    private String merge(String json, String field, String part, double cost) {
        try {
            ObjectNode root = (ObjectNode) mapper.readTree(json);
            root.set(field, mapper.readTree(part));
            return mapper.writeValueAsString(root);
        } catch (Exception e) {
            throw new ReportAgent.AgentException("nieprawidłowy JSON części " + field, cost, e);
        }
    }

    /**
     * Turns until a structured answer: the final text (main answer, {@code part} null) or the input of the
     * follow-up's submit tool ({@code part}). The final assistant message stays in {@code messages}, so a follow-up
     * continues the same conversation. {@code cost} is the running total.
     */
    private Stage stage(List<MessageParam> messages, Tools tools, double cost, FollowUp part) {
        int toolCalls = 0;
        for (int turn = 1; turn <= properties.getMaxTurns(); turn++) {
            // the follow-up must stay able to call its submit tool on the last turn
            boolean last = turn == properties.getMaxTurns() && part == null;
            Message response;
            try {
                response = sender.apply(params(messages, last, definition.schema()));
            } catch (RuntimeException e) {
                throw new ReportAgent.AgentException("błąd API: " + e.getMessage(), cost, e);
            }
            cost += cost(response.usage());
            log.info("Raport AI: tura {}, usage {}", turn, response.usage());
            StopReason stop = response.stopReason()
                                      .orElse(null);
            if (StopReason.REFUSAL.equals(stop)) {
                throw new ReportAgent.AgentException("model odmówił odpowiedzi", cost, null);
            }
            if (StopReason.MAX_TOKENS.equals(stop)) {
                throw new ReportAgent.AgentException("odpowiedź została ucięta (max_tokens)", cost, null);
            }
            if (StopReason.PAUSE_TURN.equals(stop)) {
                // a long server-tool turn (web search/fetch) paused: send it back as is and let the model go on
                messages.add(response.toParam());
                continue;
            }
            List<ToolUseBlock> uses = response.content()
                                              .stream()
                                              .flatMap(b -> b.toolUse()
                                                             .stream())
                                              .toList();
            if (StopReason.TOOL_USE.equals(stop) && !uses.isEmpty()) {
                messages.add(response.toParam());
                List<ContentBlockParam> results = new ArrayList<>();
                String submitted = null;
                for (ToolUseBlock use : uses) {
                    toolCalls++;
                    FollowUp submit = definition.followUp();
                    if (submit != null && submit.toolName()
                                                .equals(use.name())) {
                        if (part == null) {
                            results.add(ContentBlockParam.ofToolResult(error(use, "Jeszcze nie: najpierw napisz "
                                    + "odpowiedź główną (JSON). Tego narzędzia użyj dopiero, gdy poproszę o część "
                                    + submit.field() + ".")));
                            continue;
                        }
                        JsonNode input = use._input()
                                            .convert(JsonNode.class);
                        List<String> problems = problems(submit.schema(), input, submit.field());
                        if (problems.isEmpty()) {
                            submitted = input.toString();
                            continue;
                        }
                        log.warn("Raport AI: {} odrzucone: {}", use.name(), problems);
                        results.add(ContentBlockParam.ofToolResult(error(use, "Popraw i wywołaj " + use.name()
                                + " jeszcze raz z całym obiektem. Problemy: " + String.join("; ", problems))));
                        continue;
                    }
                    results.add(ContentBlockParam.ofToolResult(runTool(tools, use)));
                }
                if (submitted != null) {
                    return new Stage(submitted, cost, turn, toolCalls);
                }
                if (turn == properties.getMaxTurns() - 1) {
                    results.add(ContentBlockParam.ofText(TextBlockParam.builder()
                                                                       .text("Limit narzędzi wyczerpany. Napisz teraz odpowiedź końcową (JSON) na podstawie tego, co już wiesz.")
                                                                       .build()));
                }
                messages.add(MessageParam.ofUserOfContentBlockParams(results));
                continue;
            }
            messages.add(response.toParam());
            if (part != null) {
                // answered with text instead of the submit tool: ask again (the text format is the main schema)
                messages.add(MessageParam.ofUser("Przekaż część " + part.field() + " wywołaniem narzędzia "
                                                         + part.toolName() + " (cały obiekt jako jego dane)."));
                continue;
            }
            return new Stage(finalText(response.content()), cost, turn, toolCalls);
        }
        throw new ReportAgent.AgentException("brak odpowiedzi końcowej po " + properties.getMaxTurns() + " turach", cost, null);
    }

    /**
     * The answer: the text blocks after the last non-text block (a web search or fetch result can come before it, and
     * the model may write a short note before calling a server tool).
     */
    static String finalText(List<ContentBlock> content) {
        StringBuilder sb = new StringBuilder();
        for (ContentBlock block : content) {
            if (block.isText()) {
                sb.append(block.asText()
                               .text());
            } else if (!block.isThinking() && !block.isRedactedThinking()) {
                sb.setLength(0);
            }
        }
        return sb.toString()
                 .trim();
    }

    MessageCreateParams params(List<MessageParam> messages, boolean last, Map<String, Object> answerSchema) {
        JsonOutputFormat.Schema.Builder schema = JsonOutputFormat.Schema.builder();
        answerSchema.forEach((key, value) -> schema.putAdditionalProperty(key, JsonValue.from(value)));
        MessageCreateParams.Builder builder = MessageCreateParams.builder()
                                                                 .model(properties.getModel())
                                                                 .maxTokens(properties.getMaxTokens())
                                                                 .systemOfTextBlockParams(List.of(
                                                                         TextBlockParam.builder()
                                                                                       .text(definition.system())
                                                                                       .cacheControl(
                                                                                               CacheControlEphemeral.builder()
                                                                                                                    .build())
                                                                                       .build()))
                                                                 .messages(messages)
                                                                 // caches the growing conversation between turns
                                                                 .cacheControl(CacheControlEphemeral.builder()
                                                                                                    .build())
                                                                 .outputConfig(OutputConfig.builder()
                                                                                           .effort(OutputConfig.Effort.of(
                                                                                                   properties.getEffort()))
                                                                                           .format(JsonOutputFormat.builder()
                                                                                                                   .schema(schema.build())
                                                                                                                   .build())
                                                                                           .build())
                                                                 .putAdditionalHeader("anthropic-beta", FALLBACK_BETA)
                                                                 .putAdditionalBodyProperty("fallbacks",
                                                                                            JsonValue.from("default"));
        for (ReportTools.ToolSpec spec : definition.tools()) {
            builder.addTool(tool(spec));
        }
        if (definition.followUp() != null) {
            builder.addTool(submitTool(definition.followUp()));
        }
        if (definition.web()) {
            builder.addTool(WebSearchTool20260318.builder()
                                                 .allowedDomains(WEB_DOMAINS)
                                                 .maxUses(WEB_SEARCH_MAX_USES)
                                                 .build());
            builder.addTool(WebFetchTool20260318.builder()
                                                .allowedDomains(WEB_DOMAINS)
                                                .maxUses(WEB_FETCH_MAX_USES)
                                                .maxContentTokens(WEB_FETCH_MAX_CONTENT_TOKENS)
                                                .build());
        }
        if (last) {
            builder.toolChoice(ToolChoiceNone.builder()
                                             .build());
        }
        return builder.build();
    }

    /**
     * Not strict: with 13 strict tools next to the weekly {@link AiAnalysis} output schema the API rejected the request
     * ("compiled grammar is too large"). The inputs are trivial and {@link ReportTools} falls back to defaults or
     * returns a tool error, so only the final answer keeps grammar-constrained output.
     */
    static Tool tool(ReportTools.ToolSpec spec) {
        Tool.InputSchema.Properties.Builder props = Tool.InputSchema.Properties.builder();
        spec.properties()
            .forEach((k, v) -> props.putAdditionalProperty(k, JsonValue.from(v)));
        return Tool.builder()
                   .name(spec.name())
                   .description(spec.description())
                   .inputSchema(Tool.InputSchema.builder()
                                                .properties(props.build())
                                                .required(List.copyOf(spec.properties()
                                                                          .keySet()))
                                                .putAdditionalProperty("additionalProperties",
                                                                       JsonValue.from(false))
                                                .build())
                   .build();
    }

    /** The follow-up's submit tool: its input is the follow-up schema (not strict, see {@link FollowUp}). */
    @SuppressWarnings("unchecked")
    static Tool submitTool(FollowUp followUp) {
        Map<String, Object> schema = followUp.schema();
        Tool.InputSchema.Properties.Builder props = Tool.InputSchema.Properties.builder();
        ((Map<String, Object>) schema.getOrDefault("properties", Map.of()))
                .forEach((k, v) -> props.putAdditionalProperty(k, JsonValue.from(v)));
        Tool.InputSchema.Builder input = Tool.InputSchema.builder()
                                                         .properties(props.build());
        if (schema.get("required") instanceof List<?> required) {
            input.required((List<String>) required);
        }
        if (schema.containsKey("additionalProperties")) {
            input.putAdditionalProperty("additionalProperties", JsonValue.from(schema.get("additionalProperties")));
        }
        return Tool.builder()
                   .name(followUp.toolName())
                   .description("Przekazuje część " + followUp.field() + " odpowiedzi. Używaj tylko wtedy, gdy o nią "
                                        + "poproszę, po odpowiedzi głównej; dane narzędzia to cały obiekt "
                                        + followUp.field() + ".")
                   .inputSchema(input.build())
                   .build();
    }

    /**
     * What breaks {@code schema} in {@code node} (empty = fine): missing required fields, values outside an enum,
     * wrong JSON types. Covers what the schemas here use (object, array, string, number, integer, boolean, enum).
     */
    @SuppressWarnings("unchecked")
    static List<String> problems(Map<String, Object> schema, JsonNode node, String path) {
        List<String> out = new ArrayList<>();
        if (node == null || node.isNull() || node.isMissingNode()) {
            out.add(path + ": brak");
            return out;
        }
        Object type = schema.get("type");
        if (schema.get("enum") instanceof List<?> values && !values.contains(node.asText())) {
            out.add(path + ": \"" + node.asText() + "\" spoza " + values);
            return out;
        }
        if ("object".equals(type)) {
            if (!node.isObject()) {
                out.add(path + ": oczekiwany obiekt");
                return out;
            }
            Map<String, Object> props = (Map<String, Object>) schema.getOrDefault("properties", Map.of());
            for (Object key : (List<Object>) schema.getOrDefault("required", List.of())) {
                if (!node.has((String) key)) {
                    out.add(path + "." + key + ": brak");
                }
            }
            props.forEach((key, sub) -> {
                if (node.has(key)) {
                    out.addAll(problems((Map<String, Object>) sub, node.get(key), path + "." + key));
                }
            });
        } else if ("array".equals(type)) {
            if (!node.isArray()) {
                out.add(path + ": oczekiwana lista");
                return out;
            }
            Map<String, Object> items = (Map<String, Object>) schema.getOrDefault("items", Map.of());
            for (int i = 0; i < node.size(); i++) {
                out.addAll(problems(items, node.get(i), path + "[" + i + "]"));
            }
        } else if ("string".equals(type) && !node.isTextual()) {
            out.add(path + ": oczekiwany tekst");
        } else if ("number".equals(type) && !node.isNumber()) {
            out.add(path + ": oczekiwana liczba");
        } else if ("integer".equals(type) && !node.canConvertToExactIntegral()) {
            out.add(path + ": oczekiwana liczba całkowita");
        } else if ("boolean".equals(type) && !node.isBoolean()) {
            out.add(path + ": oczekiwane true/false");
        }
        return out;
    }

    private static ToolResultBlockParam error(ToolUseBlock use, String message) {
        return ToolResultBlockParam.builder()
                                   .toolUseId(use.id())
                                   .content(message)
                                   .isError(true)
                                   .build();
    }

    private ToolResultBlockParam runTool(Tools tools, ToolUseBlock use) {
        try {
            JsonNode input = use._input()
                                .convert(JsonNode.class);
            String result = tools.execute(use.name(), input == null ? mapper.createObjectNode() : input);
            log.info("Raport AI: narzędzie {} {} -> {} znaków", use.name(), input, result.length());
            return ToolResultBlockParam.builder()
                                       .toolUseId(use.id())
                                       .content(result)
                                       .build();
        } catch (Exception e) {
            log.warn("Raport AI: narzędzie {} zwróciło błąd: {}", use.name(), e.toString());
            return ToolResultBlockParam.builder()
                                       .toolUseId(use.id())
                                       .content("Błąd narzędzia: " + e.getMessage())
                                       .isError(true)
                                       .build();
        }
    }

    double cost(Usage usage) {
        double input = usage.inputTokens();
        double cacheWrite = usage.cacheCreationInputTokens()
                                 .orElse(0L);
        double cacheRead = usage.cacheReadInputTokens()
                                .orElse(0L);
        double output = usage.outputTokens();
        double searches = usage.serverToolUse()
                               .map(s -> (double) s.webSearchRequests())
                               .orElse(0.0);
        return (input * properties.getInputUsdPerMtok() + cacheWrite * properties.getCacheWriteUsdPerMtok()
                + cacheRead * properties.getCacheReadUsdPerMtok() + output * properties.getOutputUsdPerMtok())
                / 1_000_000 + searches * WEB_SEARCH_USD;
    }
}
