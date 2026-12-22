package pl.diabetes.calculator.report.agent;

import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.Tool;
import pl.diabetes.calculator.report.ReportProperties;

import java.util.function.Function;

/**
 * The weekly report's agent: {@link AgentLoop} with {@link ReportPrompt}, {@link ReportTools} and the
 * {@link AiAnalysis} answer.
 */
public class ReportAgent {

    /** With the web tools: the agent may read the AndroidAPS source code and docs. */
    public static final AgentLoop.Definition<AiAnalysis> DEFINITION = new AgentLoop.Definition<>(
            ReportPrompt.SYSTEM, AiAnalysis.SCHEMA, AiAnalysis.class, ReportTools.SPECS, null, true);

    public record Result(AiAnalysis analysis, String json, double costUsd, int turns, int toolCalls) {
    }

    public static class AgentException extends RuntimeException {
        private final double costUsd;

        AgentException(String message, double costUsd, Throwable cause) {
            super(message, cause);
            this.costUsd = costUsd;
        }

        public double costUsd() {
            return costUsd;
        }
    }

    private final AgentLoop<AiAnalysis> loop;

    public ReportAgent(String apiKey, ReportProperties properties) {
        this.loop = new AgentLoop<>(apiKey, properties, DEFINITION);
    }

    ReportAgent(Function<MessageCreateParams, Message> sender, ReportProperties properties) {
        this.loop = new AgentLoop<>(sender, properties, DEFINITION);
    }

    public Result run(String firstMessage, ReportTools tools) {
        return run(firstMessage, null, tools);
    }

    /** {@code chart}: the daily profile PNG shown to the agent with the first message; null = none. */
    public Result run(String firstMessage, byte[] chart, ReportTools tools) {
        AgentLoop.Result<AiAnalysis> r = loop.run(firstMessage, chart, tools::execute);
        return new Result(r.analysis(), r.json(), r.costUsd(), r.turns(), r.toolCalls());
    }

    static Tool tool(ReportTools.ToolSpec spec) {
        return AgentLoop.tool(spec);
    }
}
