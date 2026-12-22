package pl.diabetes.calculator.foodlookup;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import lombok.extern.slf4j.Slf4j;
import pl.diabetes.calculator.photo.AiProperties;

import java.time.Duration;
import java.util.stream.Collectors;

/** Food lookup with a Claude model (structured JSON output), used when a Claude model is in the first stage. */
@Slf4j
class ClaudeFoodLookup implements FoodLookupModel {

    private static final long MAX_TOKENS = 4000L;

    private final AnthropicClient client;
    private final AiProperties.Model model;

    ClaudeFoodLookup(String apiKey, AiProperties.Model model, int timeoutSeconds) {
        this(AnthropicOkHttpClient.builder()
                                  .apiKey(apiKey)
                                  .timeout(Duration.ofSeconds(timeoutSeconds))
                                  .maxRetries(0)
                                  .build(), model);
    }

    ClaudeFoodLookup(AnthropicClient client, AiProperties.Model model) {
        this.client = client;
        this.model = model;
    }

    @Override
    public String label() {
        return model.getLabel();
    }

    @Override
    public FoodLookupAnswer lookup(FoodLookupRequest lookupRequest) {
        Message response;
        try {
            response = client.messages().create(buildParams(lookupRequest));
        } catch (AnthropicServiceException e) {
            throw new FoodLookupException("błąd API (HTTP " + e.statusCode() + ")", e);
        } catch (AnthropicException e) {
            throw new FoodLookupException("błąd połączenia z API", e);
        }
        log.info("Claude {} food lookup usage: {}", model.getModel(), response.usage());
        StopReason stopReason = response.stopReason().orElse(null);
        if (StopReason.REFUSAL.equals(stopReason) || StopReason.MAX_TOKENS.equals(stopReason)
                || stopReason != null && "schema_enforcement_failed".equals(stopReason.asString())) {
            throw new FoodLookupException("model nie dokończył odpowiedzi (" + stopReason + ")");
        }
        String text = response.content()
                              .stream()
                              .flatMap(block -> block.text().stream())
                              .map(textBlock -> textBlock.text())
                              .collect(Collectors.joining());
        try {
            return FoodLookupParser.parse(label(), text, lookupRequest);
        } catch (FoodLookupException e) {
            log.warn("Claude {} food lookup '{}' rejected ({}): {}", model.getModel(), lookupRequest.name(),
                     e.getMessage(), text);
            throw e;
        }
    }

    MessageCreateParams buildParams(FoodLookupRequest lookupRequest) {
        JsonOutputFormat.Schema.Builder schema = JsonOutputFormat.Schema.builder();
        FoodLookupPrompt.SCHEMA.forEach((key, value) -> schema.putAdditionalProperty(key, JsonValue.from(value)));
        return MessageCreateParams.builder()
                                  .model(model.getModel())
                                  .maxTokens(MAX_TOKENS)
                                  .system(FoodLookupPrompt.SYSTEM)
                                  .addUserMessage(FoodLookupPrompt.userText(lookupRequest))
                                  .outputConfig(OutputConfig.builder()
                                                            .effort(OutputConfig.Effort.of(model.getEffort()))
                                                            .format(JsonOutputFormat.builder().schema(schema.build()).build())
                                                            .build())
                                  .build();
    }
}
