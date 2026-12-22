package pl.diabetes.calculator.photo;

import java.util.List;

/**
 * What every model gets for one estimate.
 *
 * @param images           prepared JPEGs in this order: the meal from above, optionally the same meal from the side,
 *                         optionally (last) a photo of a label
 * @param note             optional user description (may contain the answers to the models' earlier questions)
 * @param questionsAllowed whether a model may ask the user a question ({@code false} once the user has answered)
 * @param labelPhoto       whether the last image is a label (nutrition table of a product or meal, or of a diet), not
 *                         food; only then do the prompts mention labels
 */
public record PhotoRequest(List<byte[]> images, String note, boolean questionsAllowed, boolean labelPhoto) {

    public PhotoRequest {
        if (images.isEmpty() || images.size() > 3 || (labelPhoto && images.size() < 2)) {
            throw new IllegalArgumentException("one to three images expected, got " + images.size()
                                                       + (labelPhoto ? " with a label" : ""));
        }
        images = List.copyOf(images);
    }

    /** A request without a label photo: one or two images (meal from above, optionally from the side). */
    public PhotoRequest(List<byte[]> images, String note, boolean questionsAllowed) {
        this(images, note, questionsAllowed, false);
    }

    public boolean hasSidePhoto() {
        return images.size() - (labelPhoto ? 1 : 0) == 2;
    }

    public boolean hasLabelPhoto() {
        return labelPhoto;
    }
}
