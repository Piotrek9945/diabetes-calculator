package pl.diabetes.calculator.ai;

import pl.diabetes.calculator.photo.AgreementFlag;

/**
 * What one asked AI model contributed, in the terms the shared rules need ({@link EstimateAssessor}).
 *
 * @param answered   false for a silent model: it failed, timed out, gave an unusable answer or does not know the food
 * @param carbs      carbohydrates in grams (of the meal or of the portion); 0 for a silent model
 * @param energy     kcal; 0 for a silent model
 * @param confidence how sure the model is of its values; null for a silent model
 */
public record ModelVerdict(String label, boolean answered, double carbs, double energy, AgreementFlag confidence) {

    public static ModelVerdict answer(String label, double carbs, double energy, AgreementFlag confidence) {
        return new ModelVerdict(label, true, carbs, energy, confidence);
    }

    public static ModelVerdict silent(String label) {
        return new ModelVerdict(label, false, 0, 0, null);
    }
}
