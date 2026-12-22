package pl.diabetes.calculator.photo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Parses and checks a model's JSON answer (see {@link EstimationPrompt#SCHEMA}). Ranges become their rounded mean.
 * Anything implausible is rejected, so a broken answer never reaches the meal.
 */
public final class EstimateParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_ITEM_GRAMS = 3000;
    private static final int MAX_ITEM_KCAL = 5000;
    private static final int MAX_NAME_LENGTH = 40;
    private static final int MAX_QUESTION_LENGTH = 200;
    /** Energy from macros (4/9/4 kcal per g) may exceed the stated kcal by at most this factor. */
    private static final double MAX_MACRO_TO_KCAL_RATIO = 1.5;

    private EstimateParser() {
    }

    public static ModelEstimate parse(String label, String json) {
        JsonNode root;
        try {
            root = MAPPER.readTree(json);
        } catch (Exception e) {
            throw new EstimationException("nieprawidłowa odpowiedź (to nie jest JSON)", e);
        }
        if (root == null || !root.path("items").isArray()) {
            throw new EstimationException("nieprawidłowa odpowiedź (brak listy składników)");
        }
        String remarks = root.path("remarks").asText("").strip();
        List<ModelEstimate.Item> items = new ArrayList<>();
        for (JsonNode node : root.path("items")) {
            items.add(parseItem(node));
        }
        if (items.isEmpty()) {
            throw new EstimationException("nie rozpoznano jedzenia na zdjęciu" + (remarks.isEmpty() ? "" : " (" + remarks + ")"));
        }
        String question = StringUtils.abbreviate(root.path("question").asText("").strip(), MAX_QUESTION_LENGTH);
        ModelEstimate estimate = new ModelEstimate(label, List.copyOf(items), parseConfidence(root), remarks, question,
                                                   null);
        checkEnergyConsistency(estimate);
        return estimate;
    }

    private static ModelEstimate.Item parseItem(JsonNode node) {
        String name = node.path("name").asText("").strip().toLowerCase(Locale.forLanguageTag("pl"));
        if (name.isEmpty()) {
            throw new EstimationException("nieprawidłowa odpowiedź (składnik bez nazwy)");
        }
        name = StringUtils.abbreviate(name, MAX_NAME_LENGTH);
        int weight = nonNegative(node, "weightGrams", name);
        int carbs = mean(node, "carbs", name);
        int fat = mean(node, "fat", name);
        int protein = mean(node, "protein", name);
        int energy = mean(node, "kcal", name);
        if (weight > MAX_ITEM_GRAMS || carbs > MAX_ITEM_GRAMS || fat > MAX_ITEM_GRAMS || protein > MAX_ITEM_GRAMS
                || energy > MAX_ITEM_KCAL) {
            throw new EstimationException("nieprawdopodobne wartości dla: " + name);
        }
        return new ModelEstimate.Item(name, weight, carbs, fat, protein, energy);
    }

    /** Rounded arithmetic mean of {@code <prefix>Min} and {@code <prefix>Max}. */
    private static int mean(JsonNode node, String prefix, String name) {
        int min = nonNegative(node, prefix + "Min", name);
        int max = nonNegative(node, prefix + "Max", name);
        return (int) Math.round((min + max) / 2.0);
    }

    private static int nonNegative(JsonNode node, String field, String name) {
        JsonNode value = node.get(field);
        if (value == null || !value.isNumber()) {
            throw new EstimationException("nieprawidłowa odpowiedź (brak pola " + field + " dla: " + name + ")");
        }
        double number = value.asDouble();
        if (number < 0) {
            throw new EstimationException("nieprawidłowa odpowiedź (ujemna wartość " + field + " dla: " + name + ")");
        }
        return (int) Math.round(number);
    }

    private static ModelEstimate.Confidence parseConfidence(JsonNode root) {
        return switch (root.path("confidence").asText("").toLowerCase(Locale.ROOT)) {
            case "high" -> ModelEstimate.Confidence.HIGH;
            case "medium" -> ModelEstimate.Confidence.MEDIUM;
            default -> ModelEstimate.Confidence.LOW;
        };
    }

    /**
     * Rejects answers whose carbs, fat and protein give clearly more energy than the stated kcal: a sign of a mistake
     * in carbs. Less energy from macros is allowed (alcohol has kcal that are not in the macros).
     */
    private static void checkEnergyConsistency(ModelEstimate estimate) {
        int fromMacros = 4 * estimate.carbs() + 9 * estimate.fat() + 4 * estimate.protein();
        if (fromMacros > 100 && fromMacros > MAX_MACRO_TO_KCAL_RATIO * estimate.energy()) {
            throw new EstimationException("niespójna odpowiedź (makroskładniki dają " + fromMacros + " kcal, a podano "
                                                  + estimate.energy() + " kcal)");
        }
    }
}
