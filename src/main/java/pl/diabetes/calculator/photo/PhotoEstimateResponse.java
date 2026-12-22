package pl.diabetes.calculator.photo;

import java.util.List;

/**
 * Answer of {@code POST /meal/photo/estimate}. Nothing is saved yet: on confirmation the client adds the meal with
 * {@code POST /meal/custom?name=&carbs=&energy=}.
 *
 * @param flag                      agreement of the models; {@code null} when fewer than one model answered
 * @param confirmable               {@code false} when there is nothing to add (no model answered, bad photo)
 * @param requiresExtraConfirmation the client must ask "are you sure?" before adding (models disagree, only one model,
 *                                  safety limit exceeded, low confidence)
 * @param extraConfirmationReason   Polish reasons for the extra confirmation, one per line
 * @param message                   Polish message with emojis, ready to show
 * @param mealName                  short list of the foods, used as the meal name
 * @param questions                 the models' questions to the user (Polish, at most 3, may be empty); the client may
 *                                  ask them and estimate again with the answers in the note and questions not allowed
 * @param costUsd                   summed cost of all model calls of this request in USD, failed but billed calls
 *                                  included; {@code null} when no call has a known price. The client adds up the
 *                                  requests of one meal (a follow-up with answers is a separate request).
 * @param costPln                   the same in złoty at the fixed rate {@link AiProperties#USD_TO_PLN}
 */
public record PhotoEstimateResponse(AgreementFlag flag, boolean confirmable, boolean requiresExtraConfirmation,
                                    String extraConfirmationReason, String message, String mealName, Integer carbs,
                                    Integer energy, Integer fat, Integer protein, List<String> questions,
                                    Double costUsd, Double costPln) {

    public static PhotoEstimateResponse rejected(String message) {
        return new PhotoEstimateResponse(null, false, false, null, message, null, null, null, null, null, List.of(),
                                         null, null);
    }

    public PhotoEstimateResponse withoutQuestions() {
        return new PhotoEstimateResponse(flag, confirmable, requiresExtraConfirmation, extraConfirmationReason, message,
                                         mealName, carbs, energy, fat, protein, List.of(), costUsd, costPln);
    }

    /** Same response with the request's total cost; null for an unknown cost. */
    public PhotoEstimateResponse withCostUsd(Double cost) {
        return new PhotoEstimateResponse(flag, confirmable, requiresExtraConfirmation, extraConfirmationReason, message,
                                         mealName, carbs, energy, fat, protein, questions, cost,
                                         cost == null ? null : cost * AiProperties.USD_TO_PLN);
    }
}
