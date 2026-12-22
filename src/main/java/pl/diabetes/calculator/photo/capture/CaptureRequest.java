package pl.diabetes.calculator.photo.capture;

import pl.diabetes.calculator.photo.EstimateAggregator;
import pl.diabetes.calculator.photo.PhotoEstimateResponse;

import java.time.Instant;
import java.util.List;

/**
 * Everything of one photo estimate that is worth keeping for benchmarks.
 *
 * @param originals   the uploaded files as received: meal from above, optionally from the side, optionally a label
 * @param sent        the same photos after scaling, as the models got them (same order)
 * @param userText    the text sent next to the images
 * @param refCarbs    carbs entered by the user in the app for the benchmark only (never sent to the models), or null
 * @param refKcal     the same for kcal
 * @param models      every model that was asked, in order, first stage first
 */
public record CaptureRequest(Instant time, String requestId, boolean questionsAllowed, String note,
                             List<byte[]> originals, List<byte[]> sent, boolean hasSide, boolean hasLabel,
                             String userText, Integer refCarbs, Integer refKcal, List<Model> models,
                             String escalationReason, PhotoEstimateResponse response) {

    /** One asked model: {@code stage} 1 or 2, {@code latencyMs} until its answer (or failure) arrived. */
    public record Model(String modelId, int stage, long latencyMs, EstimateAggregator.Outcome outcome) {
    }
}
