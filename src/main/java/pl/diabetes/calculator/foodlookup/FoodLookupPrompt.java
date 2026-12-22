package pl.diabetes.calculator.foodlookup;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Prompt and JSON schema of the text food lookup (a food that is not in the food DB). */
public final class FoodLookupPrompt {

    public static final Map<String, Object> SCHEMA = buildSchema();

    public static final String SYSTEM = """
            You give the typical nutrition values of one food or drink for a person with type 1 diabetes, who doses \
            insulin from your numbers. Be careful and realistic: use standard nutrition tables (e.g. Polish IŻŻ \
            tables, USDA) and typical Polish products and recipes.
            - The food name is Polish, typed or dictated by the user, possibly inflected or with transcription errors.
            - unit: the unit of the portion. If the request gives the unit ("Jednostka: ..." other than "wybierz"), return it unchanged. \
            Otherwise choose the unit this food is usually counted in from "Jednostki w bazie" (the query may name \
            it, inflected or misheard); "g" only for a food that is weighed or poured, and never "g" when the query \
            gives a count without a unit ("dwa kiwi"). If no unit of the list fits and the query names another \
            measure (e.g. "dwa kubki kakao"), propose it: newUnit true, unit in the nominative singular, one \
            lowercase Polish word ("kubek"), unitPlural the form used after 2-4 ("kubki"), unitForms other forms a \
            user may say ("kubków", "kubka", "kubkiem", "kubeczek"). Otherwise newUnit false, unitPlural "" and \
            unitForms [].
            - Always give the four nutrition values per 100 g of the food, even when the unit is a count (sztuka, \
            kromka, łyżka, ...). Small items (a single biscuit, a stick, a candy) are weighed by the standard for \
            the 100 g values: the numbers must not be per piece.
            - portionGrams: the weight in grams of one unit of the food (for unit g: 100). Use a realistic weight of \
            one typical, medium-sized unit (a piece of candy is a few grams, a slice of bread about 25-40 g, a tablespoon \
            about 10-20 g), or the weight of the portion in the request when it gives one.
            - carbsPer100g = digestible carbohydrates (without fiber) in grams; proteinPer100g, fatPer100g in grams; \
            energyPer100g in kcal; all four per 100 g. kcal \
            must be consistent with carbs, fat and protein. Numbers may have one decimal place.
            - name: the correct Polish name of the food in the nominative singular (plural only if the food is \
            normally named so, e.g. "płatki owsiane"), lowercase except proper names, 1-5 words, keep a brand if the \
            user gave one (e.g. "chleb orkiszowy", "pierogi z mięsem", "jogurt naturalny Piątnica"); without the \
            count and the unit ("kakao", not "kubek kakao").
            - confidence: how sure you are of the numbers. "green": a standard, well documented food or product, \
            you know its values well. "yellow": a rough estimate, the values vary with the recipe, brand or size. \
            "red": a guess, you do not know this food well or cannot tell what exactly it is.
            - known: false if the text is not a food or drink, or you cannot tell what it is; then the numbers are 0.
            Answer only with JSON matching this schema:
            """ + toJson(SCHEMA);

    private FoodLookupPrompt() {
    }

    /**
     * The query, the food, the portion (when the user gave the unit) and the units of the food DB, e.g.
     * <pre>
     * Zapytanie: "dwa kubki kakao"
     * Jedzenie: "kubki kakao"
     * Jednostka: wybierz (zapytanie podaje liczbę, więc nie g)
     * Jednostki w bazie: g, garść, kromka, ...
     * </pre>
     */
    public static String userText(FoodLookupRequest request) {
        List<String> lines = new ArrayList<>();
        if (request.query() != null && !request.query()
                                               .trim()
                                               .equalsIgnoreCase(request.name()
                                                                        .trim())) {
            lines.add("Zapytanie: \"" + request.query()
                                               .trim() + "\"");
        }
        lines.add("Jedzenie: \"" + request.name() + "\"");
        if (request.unitGiven()) {
            lines.add("Jednostka: " + request.unit() + ("g".equals(request.unit()) ? ""
                    : " (portionGrams = waga jednej takiej jednostki; wartości nadal na 100 g)"));
        } else {
            lines.add("Jednostka: wybierz" + (request.countGiven() ? " (zapytanie podaje liczbę, więc nie g)" : ""));
        }
        if (!request.units()
                    .isEmpty()) {
            lines.add("Jednostki w bazie: " + String.join(", ", request.units()));
        }
        return String.join(System.lineSeparator(), lines);
    }

    private static Map<String, Object> buildSchema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("known", Map.of("type", "boolean"));
        properties.put("name", Map.of("type", "string"));
        properties.put("carbsPer100g", Map.of("type", "number"));
        properties.put("proteinPer100g", Map.of("type", "number"));
        properties.put("fatPer100g", Map.of("type", "number"));
        properties.put("energyPer100g", Map.of("type", "number"));
        properties.put("portionGrams", Map.of("type", "number"));
        properties.put("confidence", Map.of("type", "string", "enum", List.of("green", "yellow", "red")));
        properties.put("unit", Map.of("type", "string"));
        properties.put("newUnit", Map.of("type", "boolean"));
        properties.put("unitPlural", Map.of("type", "string"));
        properties.put("unitForms", Map.of("type", "array", "items", Map.of("type", "string")));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.copyOf(properties.keySet()));
        schema.put("additionalProperties", false);
        return schema;
    }

    private static String toJson(Map<String, Object> value) {
        try {
            return new ObjectMapper().writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
