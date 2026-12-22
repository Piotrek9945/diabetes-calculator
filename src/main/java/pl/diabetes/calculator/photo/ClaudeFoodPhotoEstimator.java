package pl.diabetes.calculator.photo;

import com.anthropic.client.AnthropicClient;
import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.errors.AnthropicException;
import com.anthropic.errors.AnthropicIoException;
import com.anthropic.errors.AnthropicServiceException;
import com.anthropic.errors.RateLimitException;
import com.anthropic.models.messages.Base64ImageSource;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.ImageBlockParam;
import com.anthropic.models.messages.JsonOutputFormat;
import com.anthropic.models.messages.Message;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.OutputConfig;
import com.anthropic.models.messages.StopReason;
import com.anthropic.models.messages.TextBlockParam;
import lombok.extern.slf4j.Slf4j;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Estimates the meal with a Claude model through the official Anthropic Java SDK, using structured output so the
 * answer always matches {@link EstimationPrompt#SCHEMA}.
 */
@Slf4j
public class ClaudeFoodPhotoEstimator implements FoodPhotoEstimator {

    /** Server-side refusal fallback: a refused request is retried on a suitable model instead of failing. */
    private static final String FALLBACK_BETA = "server-side-fallback-2026-07-01";
    private static final long MAX_TOKENS = 16000L;

    private final AnthropicClient client;
    private final AiProperties.Model model;

    public ClaudeFoodPhotoEstimator(String apiKey, AiProperties.Model model, int timeoutSeconds) {
        this(AnthropicOkHttpClient.builder()
                                  .apiKey(apiKey)
                                  .timeout(Duration.ofSeconds(timeoutSeconds))
                                  // a 5xx or a timeout drops the model from this estimate instead of retrying
                                  .maxRetries(0)
                                  .build(), model);
    }

    ClaudeFoodPhotoEstimator(AnthropicClient client, AiProperties.Model model) {
        this.client = client;
        this.model = model;
    }

    @Override
    public String label() {
        return model.getLabel();
    }

    @Override
    public String model() {
        return model.getModel();
    }

    @Override
    public boolean escalation() {
        return model.isEscalation();
    }

    @Override
    public ModelEstimate estimate(byte[] image, String note) {
        return estimate(new PhotoRequest(List.of(image), note, true));
    }

    @Override
    public ModelEstimate estimate(PhotoRequest request) {
        Message response;
        try {
            response = client.messages().create(buildParams(request));
        } catch (RateLimitException e) {
            throw new EstimationException("limit zapytań API przekroczony", e);
        } catch (AnthropicServiceException e) {
            throw new EstimationException("błąd API (HTTP " + e.statusCode() + ")", e);
        } catch (AnthropicIoException e) {
            throw new EstimationException("brak połączenia z API", e);
        } catch (AnthropicException e) {
            throw new EstimationException("błąd klienta API", e);
        }
        log.info("Claude {} usage: {}", model.getModel(), response.usage());

        // the call is billed whatever the answer looks like, so the cost is known before the answer is checked
        Double cost = model.costUsd(response.usage().inputTokens(), response.usage().outputTokens());
        StopReason stopReason = response.stopReason().orElse(null);
        if (StopReason.REFUSAL.equals(stopReason)) {
            throw new EstimationException("model odmówił odpowiedzi").withCostUsd(cost);
        }
        if (stopReason != null && "schema_enforcement_failed".equals(stopReason.asString())) {
            throw new EstimationException("odpowiedź niezgodna ze schematem").withCostUsd(cost);
        }
        if (StopReason.MAX_TOKENS.equals(stopReason)) {
            throw new EstimationException("odpowiedź została ucięta").withCostUsd(cost);
        }
        String text = response.content()
                              .stream()
                              .flatMap(block -> block.text().stream())
                              .map(textBlock -> textBlock.text())
                              .collect(Collectors.joining());
        try {
            return EstimateParser.parse(label(), text).withCostUsd(cost).withRawAnswer(text);
        } catch (EstimationException e) {
            throw e.withCostUsd(cost).withRawAnswer(text);
        }
    }

    MessageCreateParams buildParams(PhotoRequest request) {
        JsonOutputFormat.Schema.Builder schema = JsonOutputFormat.Schema.builder();
        EstimationPrompt.SCHEMA.forEach((key, value) -> schema.putAdditionalProperty(key, JsonValue.from(value)));

        List<ContentBlockParam> content = new ArrayList<>();
        for (byte[] image : request.images()) {
            content.add(ContentBlockParam.ofImage(
                    ImageBlockParam.builder()
                                   .source(Base64ImageSource.builder()
                                                            .data(Base64.getEncoder().encodeToString(image))
                                                            .mediaType(Base64ImageSource.MediaType.IMAGE_JPEG)
                                                            .build())
                                   .build()));
        }
        content.add(ContentBlockParam.ofText(
                TextBlockParam.builder()
                              .text(EstimationPrompt.userText(request.note(), request.hasSidePhoto(),
                                                              request.hasLabelPhoto(), request.questionsAllowed()))
                              .build()));
        return MessageCreateParams.builder()
                                  .model(model.getModel())
                                  .maxTokens(MAX_TOKENS)
                                  .system(EstimationPrompt.SYSTEM)
                                  .addUserMessageOfContentBlockParams(content)
                                  .outputConfig(OutputConfig.builder()
                                                            .effort(OutputConfig.Effort.of(model.getEffort()))
                                                            .format(JsonOutputFormat.builder().schema(schema.build()).build())
                                                            .build())
                                  .putAdditionalHeader("anthropic-beta", FALLBACK_BETA)
                                  .putAdditionalBodyProperty("fallbacks", JsonValue.from("default"))
                                  .build();
    }

}
