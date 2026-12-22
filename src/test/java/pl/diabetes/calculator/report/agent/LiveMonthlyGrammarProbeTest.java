package pl.diabetes.calculator.report.agent;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageParam;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import pl.diabetes.calculator.report.MonthlyHealthReportService;
import pl.diabetes.calculator.report.ReportProperties;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Checks that the API accepts the monthly report's request shape (system prompt, tools, structured-output schema)
 * without "compiled grammar is too large". A rejection costs nothing; an accepted request is capped at a few output
 * tokens (about $0.01-0.02 of input). Paid when it passes, so it runs only on demand:
 * LIVE_AI_TEST=1 ANTHROPIC_API_KEY=... ./gradlew test --tests '*LiveMonthlyGrammarProbeTest' -i
 */
@EnabledIfEnvironmentVariable(named = "LIVE_AI_TEST", matches = ".+")
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
class LiveMonthlyGrammarProbeTest {

    @Test
    void apiAcceptsTheMainSchema() {
        probe(MonthlyHealthReportService.DEFINITION.schema(), "main");
    }

    @Test
    void apiAcceptsTheNutritionFollowUpSchema() {
        probe(MonthlyHealthReportService.DEFINITION.followUp()
                                                   .schema(), "nutrition");
    }

    private static void probe(Map<String, Object> schema, String label) {
        ReportProperties properties = new ReportProperties().forMonthly();
        properties.setMaxTokens(16);
        properties.setEffort("low");
        AgentLoop<?> loop = new AgentLoop<>(params -> null, properties, MonthlyHealthReportService.DEFINITION);
        AnthropicClient client = AnthropicOkHttpClient.builder()
                                                      .apiKey(System.getenv("ANTHROPIC_API_KEY"))
                                                      .maxRetries(0)
                                                      .build();

        Message response = client.messages()
                                 .create(loop.params(List.of(MessageParam.ofUser("Test schematu: odpowiedz OK.")),
                                                     false, schema));

        System.out.println("Probe " + label + " accepted: stop " + response.stopReason() + ", usage "
                                   + response.usage());
        assertThat(response.id()).isNotBlank();
    }
}
