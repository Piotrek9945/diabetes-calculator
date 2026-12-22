package pl.diabetes.calculator.photo;

/**
 * Asks one cloud AI model to estimate the nutrition of the meal in a photo.
 */
public interface FoodPhotoEstimator {

    /** Name shown to the user, e.g. "Opus". */
    String label();

    /** API model id, e.g. "claude-opus-5-5"; shown while the app waits for this model. */
    default String model() {
        return label();
    }

    /** True when this model is asked only if the first-stage models disagree ({@link AiProperties.Model#isEscalation()}). */
    default boolean escalation() {
        return false;
    }

    /**
     * One photo from above; questions allowed.
     *
     * @param image prepared JPEG image
     * @param note  optional user description of the meal, may be blank
     * @throws EstimationException with a Polish message when the model gives no usable answer
     */
    ModelEstimate estimate(byte[] image, String note);

    /**
     * The full request: the photo from above, optionally one from the side, the note, and whether the model may ask
     * a question. Estimators that only handle one photo use the first.
     *
     * @throws EstimationException with a Polish message when the model gives no usable answer
     */
    default ModelEstimate estimate(PhotoRequest request) {
        return estimate(request.images().get(0), request.note());
    }
}
