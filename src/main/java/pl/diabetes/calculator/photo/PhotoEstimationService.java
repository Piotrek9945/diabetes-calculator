package pl.diabetes.calculator.photo;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.helpers.Emoji;
import pl.diabetes.calculator.photo.capture.CaptureRequest;
import pl.diabetes.calculator.photo.capture.PhotoCaptureRecorder;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.time.Instant;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Sends the meal photo to the first-stage models at the same time and, when they disagree, did not all answer or one
 * reports low confidence, also to the escalation
 * models ({@link AiProperties.Model#isEscalation()}), then combines all answers.
 */
@Slf4j
@Service
public class PhotoEstimationService {

    private final List<FoodPhotoEstimator> estimators;
    private final EstimateAggregator aggregator;
    private final ImagePreparer imagePreparer;
    private final int timeoutSeconds;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final EstimateProgressTracker progress = new EstimateProgressTracker();
    private final PhotoCaptureRecorder recorder;

    @Autowired
    public PhotoEstimationService(AiProperties properties, PhotoCaptureRecorder recorder) {
        this(createEstimators(properties), properties, recorder);
    }

    PhotoEstimationService(List<FoodPhotoEstimator> estimators, AiProperties properties) {
        this(estimators, properties, new PhotoCaptureRecorder(properties));
    }

    PhotoEstimationService(List<FoodPhotoEstimator> estimators, AiProperties properties,
                           PhotoCaptureRecorder recorder) {
        this.recorder = recorder;
        this.estimators = estimators;
        this.aggregator = new EstimateAggregator(properties);
        this.imagePreparer = new ImagePreparer(properties.getMinImageShortSide(), properties.getMaxImageLongSide());
        // a hard limit per model: an answer after it is not used even if the HTTP client is still waiting
        this.timeoutSeconds = properties.getTimeoutSeconds();
    }

    public PhotoEstimateResponse estimate(byte[] photo, String note) {
        return estimate(photo, note, null);
    }

    /**
     * @param requestId optional id chosen by the client (letters, digits, '-', up to 64); while the models work,
     *                  {@link #progress(String)} tells which of them have answered
     */
    public PhotoEstimateResponse estimate(byte[] photo, String note, String requestId) {
        return estimate(photo, null, note, requestId, true);
    }

    public PhotoEstimateResponse estimate(byte[] photo, byte[] sidePhoto, String note, String requestId,
                                          boolean questionsAllowed) {
        return estimate(photo, sidePhoto, null, note, requestId, questionsAllowed);
    }

    /**
     * @param sidePhoto        optional photo of the same meal from the side (height and depth), may be null
     * @param labelPhoto       optional photo of a label (product or meal nutrition table, or a diet's), may be null;
     *                         the user takes it on purpose, so only then do the prompts mention labels
     * @param requestId        optional id chosen by the client (letters, digits, '-', up to 64); while the models
     *                         work, {@link #progress(String)} tells which of them have answered
     * @param questionsAllowed false when the user already answered the models' questions: none are returned then
     */
    public PhotoEstimateResponse estimate(byte[] photo, byte[] sidePhoto, byte[] labelPhoto, String note,
                                          String requestId, boolean questionsAllowed) {
        return estimate(photo, sidePhoto, labelPhoto, note, requestId, questionsAllowed, null, null);
    }

    /**
     * @param refCarbs the user's own carbs of the meal in grams, entered for the benchmark data set only: it is never
     *                 sent to the models, nor used in the answer; may be null
     * @param refKcal  the same for kcal
     */
    public PhotoEstimateResponse estimate(byte[] photo, byte[] sidePhoto, byte[] labelPhoto, String note,
                                          String requestId, boolean questionsAllowed, Integer refCarbs,
                                          Integer refKcal) {
        List<byte[]> images = new ArrayList<>();
        List<byte[]> originals = new ArrayList<>();
        originals.add(photo);
        try {
            images.add(imagePreparer.prepare(photo));
        } catch (EstimationException e) {
            return PhotoEstimateResponse.rejected(Emoji.ERROR.getUnicode() + " " + e.getMessage());
        }
        if (sidePhoto != null && sidePhoto.length > 0) {
            originals.add(sidePhoto);
            try {
                images.add(imagePreparer.prepare(sidePhoto));
            } catch (EstimationException e) {
                return PhotoEstimateResponse.rejected(Emoji.ERROR.getUnicode() + " Zdjęcie z boku: " + e.getMessage());
            }
        }
        boolean hasLabel = labelPhoto != null && labelPhoto.length > 0;
        if (hasLabel) {
            originals.add(labelPhoto);
            try {
                images.add(imagePreparer.prepare(labelPhoto));
            } catch (EstimationException e) {
                return PhotoEstimateResponse.rejected(Emoji.ERROR.getUnicode() + " Zdjęcie etykiety: " + e.getMessage());
            }
        }
        PhotoRequest request = new PhotoRequest(images, note, questionsAllowed, hasLabel);
        if (estimators.isEmpty()) {
            return PhotoEstimateResponse.rejected(Emoji.ERROR.getUnicode() + " Brak skonfigurowanych modeli AI.");
        }
        List<FoodPhotoEstimator> first = estimators.stream().filter(e -> !e.escalation()).toList();
        List<FoodPhotoEstimator> second = estimators.stream().filter(FoodPhotoEstimator::escalation).toList();
        if (first.isEmpty()) {
            // only escalation models are enabled: nothing to escalate from, ask them all at once
            first = estimators;
            second = List.of();
        }
        log.info("Estimating meal photo ({} bytes{}{}, note: '{}', questions {}) with {}", images.get(0).length,
                 request.hasSidePhoto() ? " + side photo " + images.get(1).length + " bytes" : "",
                 hasLabel ? " + label photo " + images.get(images.size() - 1).length + " bytes" : "", note,
                 questionsAllowed ? "allowed" : "not allowed", first.stream().map(FoodPhotoEstimator::label).toList());

        boolean tracked = progress.start(requestId, first.stream().map(FoodPhotoEstimator::model).toList());
        List<CaptureRequest.Model> asked = new ArrayList<>();
        List<EstimateAggregator.Outcome> outcomes = new ArrayList<>(runStage(first, 0, request, requestId, tracked, 1,
                                                                             asked));
        List<String> escalated = List.of();
        // no first-stage model answered: the second stage is not asked either
        boolean stageTwoSkipped = !second.isEmpty() && EstimateAggregator.allSilent(outcomes);
        String escalationReason = second.isEmpty() || stageTwoSkipped
                ? null : aggregator.escalationReason(outcomes).orElse(null);
        if (escalationReason != null) {
            escalated = second.stream().map(FoodPhotoEstimator::label).toList();
            log.info("Stage 2 ({}), asking also {}", escalationReason, escalated);
            if (tracked) {
                progress.extend(requestId, second.stream().map(FoodPhotoEstimator::model).toList());
            }
            outcomes.addAll(runStage(second, first.size(), request, requestId, tracked, 2, asked));
        }
        if (tracked) {
            progress.finish(requestId);
        }
        PhotoEstimateResponse response = aggregator.aggregate(outcomes, escalationReason, escalated, stageTwoSkipped);
        if (!questionsAllowed) {
            response = response.withoutQuestions();
        }
        log.info("Meal photo estimate: flag={}, carbs={}, energy={}, questions={}, outcomes={}", response.flag(),
                 response.carbs(), response.energy(), response.questions(), outcomes);
        recorder.record(new CaptureRequest(Instant.now(), requestId, questionsAllowed, note, originals, images,
                                           request.hasSidePhoto(), hasLabel,
                                           EstimationPrompt.userText(note, request.hasSidePhoto(), hasLabel,
                                                                     questionsAllowed),
                                           refCarbs, refKcal, asked, escalationReason, response));
        return response;
    }

    /**
     * Asks these models in parallel and waits for them, at most the model timeout.
     *
     * @param firstIndex position of the first of them in the progress list
     * @param stageNumber 1 or 2, saved with the answers for the benchmark data set
     * @param asked      receives one entry per model with its stage, latency and outcome
     */
    private List<EstimateAggregator.Outcome> runStage(List<FoodPhotoEstimator> stage, int firstIndex,
                                                      PhotoRequest request, String requestId, boolean tracked,
                                                      int stageNumber, List<CaptureRequest.Model> asked) {
        List<CompletableFuture<ModelEstimate>> futures = new ArrayList<>();
        long[] startedNanos = new long[stage.size()];
        long[] finishedNanos = new long[stage.size()];
        for (int i = 0; i < stage.size(); i++) {
            FoodPhotoEstimator estimator = stage.get(i);
            int position = i;
            CompletableFuture<ModelEstimate> future = CompletableFuture.supplyAsync(() -> {
                startedNanos[position] = System.nanoTime();
                try {
                    return estimator.estimate(request);
                } finally {
                    finishedNanos[position] = System.nanoTime();
                }
            }, executor);
            if (tracked) {
                int index = firstIndex + i;
                // also fires when the future is cancelled after the timeout
                future.whenComplete((estimate, error) -> progress.answered(requestId, index));
            }
            futures.add(future);
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        List<EstimateAggregator.Outcome> outcomes = new ArrayList<>();
        for (int i = 0; i < stage.size(); i++) {
            EstimateAggregator.Outcome outcome = await(stage.get(i), futures.get(i), deadline);
            outcomes.add(outcome);
            // a model that timed out has no finish time: its latency is the time it was waited for
            long end = finishedNanos[i] != 0 ? finishedNanos[i] : System.nanoTime();
            long latencyMs = startedNanos[i] == 0 ? 0 : TimeUnit.NANOSECONDS.toMillis(end - startedNanos[i]);
            asked.add(new CaptureRequest.Model(stage.get(i).model(), stageNumber, latencyMs, outcome));
        }
        return outcomes;
    }

    /** Progress of the estimate started with this request id; empty when unknown or older than 10 minutes. */
    public Optional<EstimateProgress> progress(String requestId) {
        return progress.get(requestId);
    }

    private EstimateAggregator.Outcome await(FoodPhotoEstimator estimator, CompletableFuture<ModelEstimate> future,
                                             long deadline) {
        try {
            long remaining = Math.max(0, deadline - System.nanoTime());
            return EstimateAggregator.Outcome.success(future.get(remaining, TimeUnit.NANOSECONDS));
        } catch (TimeoutException e) {
            future.cancel(true);
            return EstimateAggregator.Outcome.failure(estimator.label(), "brak odpowiedzi (przekroczono czas)");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof EstimationException failure) {
                log.warn("{} failed: {}", estimator.label(), failure.getMessage(), failure.getCause());
                return EstimateAggregator.Outcome.failure(estimator.label(), failure.getMessage(), failure.costUsd(),
                                                          failure.rawAnswer());
            }
            log.error("{} failed", estimator.label(), cause);
            return EstimateAggregator.Outcome.failure(estimator.label(), "nieoczekiwany błąd");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return EstimateAggregator.Outcome.failure(estimator.label(), "przerwano");
        }
    }

    static List<FoodPhotoEstimator> createEstimators(AiProperties properties) {
        List<FoodPhotoEstimator> estimators = new ArrayList<>();
        for (AiProperties.Model model : properties.getModels()) {
            if (!model.isEnabled()) {
                continue;
            }
            if (StringUtils.isBlank(model.getLabel())) {
                model.setLabel(model.getModel());
            }
            switch (StringUtils.defaultString(model.getProvider()).toLowerCase()) {
                case "claude" -> estimators.add(StringUtils.isBlank(properties.getAnthropicApiKey())
                                                        ? new MissingKeyEstimator(model.getLabel(), "ANTHROPIC_API_KEY")
                                                        : new ClaudeFoodPhotoEstimator(properties.getAnthropicApiKey(),
                                                                                       model,
                                                                                       properties.getTimeoutSeconds()));
                case "gemini" -> estimators.add(StringUtils.isBlank(properties.getGeminiApiKey())
                                                        ? new MissingKeyEstimator(model.getLabel(), "GEMINI_API_KEY")
                                                        : new GeminiFoodPhotoEstimator(properties.getGeminiBaseUrl(),
                                                                                       properties.getGeminiApiKey(),
                                                                                       model,
                                                                                       properties.getTimeoutSeconds()));
                default -> throw new IllegalStateException("Unknown ai.models provider: " + model.getProvider());
            }
        }
        return estimators;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }

    /** Stands in for a model whose API key is not configured, so the user sees why it did not answer. */
    private record MissingKeyEstimator(String label, String variable) implements FoodPhotoEstimator {

        @Override
        public ModelEstimate estimate(byte[] image, String note) {
            throw new EstimationException("brak klucza API (zmienna " + variable + ")");
        }
    }
}
