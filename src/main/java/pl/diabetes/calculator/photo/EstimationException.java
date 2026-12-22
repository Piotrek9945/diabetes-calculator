package pl.diabetes.calculator.photo;

/**
 * A model did not give a usable estimate. The message is Polish and is shown to the user.
 * {@code costUsd} is the cost of the call when it was still billed (the provider returned token usage, but the answer
 * was cut off, refused or rejected by the parser); null when unknown or free.
 */
public class EstimationException extends RuntimeException {

    private Double costUsd;
    private String rawAnswer;

    public EstimationException(String userMessage) {
        super(userMessage);
    }

    public EstimationException(String userMessage, Throwable cause) {
        super(userMessage, cause);
    }

    /** Records the cost of the failed but billed call; returns this for {@code throw e.withCostUsd(...)}. */
    public EstimationException withCostUsd(Double cost) {
        this.costUsd = cost;
        return this;
    }

    /** Records the model's raw answer text (for the benchmark data set); returns this. */
    public EstimationException withRawAnswer(String raw) {
        this.rawAnswer = raw;
        return this;
    }

    /** The raw answer of a model whose answer was rejected; null when there was none. */
    public String rawAnswer() {
        return rawAnswer;
    }

    public Double costUsd() {
        return costUsd;
    }
}
