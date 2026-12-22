package pl.diabetes.calculator.photo;

import java.util.List;

/**
 * One model's estimate of the meal. Ranges given by the model are already reduced to their rounded mean.
 * {@code question} is a short Polish question to the user whose answer would change the carbs ("" when none).
 * {@code costUsd} is the cost of the call from its token usage and the model's list price, null when unknown.
 * {@code rawAnswer} is the model's answer text as received (null in tests).
 */
public record ModelEstimate(String modelLabel, List<Item> items, Confidence confidence, String remarks, String question,
                            Double costUsd, String rawAnswer) {

    public ModelEstimate(String modelLabel, List<Item> items, Confidence confidence, String remarks, String question,
                         Double costUsd) {
        this(modelLabel, items, confidence, remarks, question, costUsd, null);
    }

    public ModelEstimate(String modelLabel, List<Item> items, Confidence confidence, String remarks) {
        this(modelLabel, items, confidence, remarks, "", null);
    }

    public ModelEstimate withCostUsd(Double cost) {
        return new ModelEstimate(modelLabel, items, confidence, remarks, question, cost, rawAnswer);
    }

    public ModelEstimate withQuestion(String text) {
        return new ModelEstimate(modelLabel, items, confidence, remarks, text == null ? "" : text, costUsd, rawAnswer);
    }

    /** The model's raw JSON answer, kept only for the benchmark data set ({@code photo.capture}). */
    public ModelEstimate withRawAnswer(String raw) {
        return new ModelEstimate(modelLabel, items, confidence, remarks, question, costUsd, raw);
    }

    public enum Confidence {LOW, MEDIUM, HIGH}

    public record Item(String name, int weightGrams, int carbs, int fat, int protein, int energy) {
    }

    public int carbs() {
        return items.stream().mapToInt(Item::carbs).sum();
    }

    public int fat() {
        return items.stream().mapToInt(Item::fat).sum();
    }

    public int protein() {
        return items.stream().mapToInt(Item::protein).sum();
    }

    public int energy() {
        return items.stream().mapToInt(Item::energy).sum();
    }
}
