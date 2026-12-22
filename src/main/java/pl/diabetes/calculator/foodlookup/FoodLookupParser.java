package pl.diabetes.calculator.foodlookup;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;
import pl.diabetes.calculator.photo.AgreementFlag;

import pl.diabetes.calculator.helpers.UnitParser;

import java.io.IOException;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Turns a model's JSON text into a checked {@link FoodLookupAnswer}. */
final class FoodLookupParser {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final int MAX_NAME_LENGTH = 80;
    /** Pure fat is 900 kcal per 100 g; a little more allowed for rounding. */
    private static final double MAX_KCAL_PER_100G = 1000;
    /** Rounding of the models' macros may push their sum a little over 100 g per 100 g. */
    private static final double MACRO_TOLERANCE = 0.01;
    private static final double MAX_PORTION_GRAMS = 3000;
    private static final double MAX_KCAL = 5000;
    private static final int MAX_UNIT_LENGTH = 30;

    private FoodLookupParser() {
    }

    /** A lookup for a unit the user gave (the models keep it). */
    static FoodLookupAnswer parse(String label, String json, int portion, String unit) {
        return parse(label, json, FoodLookupRequest.fixed("", unit));
    }

    static FoodLookupAnswer parse(String label, String json, FoodLookupRequest request) {
        JsonNode root;
        try {
            root = MAPPER.readTree(StringUtils.defaultString(json));
        } catch (IOException e) {
            throw new FoodLookupException("odpowiedź nie jest poprawnym JSON-em", e);
        }
        if (root == null || !root.isObject()) {
            throw new FoodLookupException("odpowiedź nie jest obiektem JSON");
        }
        if (!root.path("known").asBoolean(false)) {
            return new FoodLookupAnswer(label, false, null, 0, 0, 0, 0, 0);
        }
        String name = StringUtils.normalizeSpace(root.path("name").asText(""));
        if (name.isEmpty() || name.length() > MAX_NAME_LENGTH) {
            throw new FoodLookupException("niepoprawna nazwa: '" + name + "'");
        }
        UnitChoice choice = unit(root, request);
        String unit = choice.unit();
        // the models give the values per 100 g; grams are known exactly, otherwise the model's weight of one unit
        double per100Carbs = number(root, "carbsPer100g");
        double per100Protein = number(root, "proteinPer100g");
        double per100Fat = number(root, "fatPer100g");
        double per100Energy = number(root, "energyPer100g");
        if (per100Energy > MAX_KCAL_PER_100G) {
            throw new FoodLookupException("nierealna energia: " + per100Energy + " kcal na 100 g");
        }
        if (per100Carbs + per100Protein + per100Fat > 100 * (1 + MACRO_TOLERANCE)) {
            throw new FoodLookupException("makroskładniki większe niż 100 g");
        }
        double portionGrams = "g".equals(unit) ? FoodLookupRequest.GRAM_PORTION : number(root, "portionGrams");
        if (portionGrams <= 0 || portionGrams > MAX_PORTION_GRAMS) {
            throw new FoodLookupException("nierealna waga porcji: " + portionGrams + " g");
        }
        double factor = portionGrams / 100;
        if (per100Energy * factor > MAX_KCAL) {
            throw new FoodLookupException("nierealna energia porcji: " + Math.round(per100Energy * factor) + " kcal");
        }
        return new FoodLookupAnswer(label, true, name, per100Carbs * factor, per100Protein * factor, per100Fat * factor,
                                    per100Energy * factor, portionGrams, flag(root))
                .withUnit(unit, choice.isNew(), choice.plural(), choice.forms());
    }

    private record UnitChoice(String unit, boolean isNew, String plural, List<String> forms) {
    }

    /**
     * The unit of the answer: the one the user gave; else the model's choice, read like a unit of a query (so
     * "łyżki" is "łyżka"); else a new unit the model proposes, with its plural and spoken forms.
     */
    private static UnitChoice unit(JsonNode root, FoodLookupRequest request) {
        String answered = StringUtils.normalizeSpace(root.path("unit")
                                                         .asText(""))
                                     .toLowerCase(Locale.ROOT);
        if (request.unitGiven()) {
            String given = request.unit();
            if (!answered.isEmpty() && !answered.equals(given) && !UnitParser.parseUnit(answered)
                                                                             .map(given::equals)
                                                                             .orElse(false)) {
                throw new FoodLookupException("inna jednostka niż podana: '" + answered + "'");
            }
            if (isKnown(given)) {
                return new UnitChoice(given, false, null, List.of());
            }
            // stage 2 keeps a new unit of stage 1
            return newUnit(given, root);
        }
        if (answered.isEmpty()) {
            throw new FoodLookupException("brak jednostki");
        }
        String unit = UnitParser.parseUnit(answered)
                                .orElse(null);
        if (unit == null) {
            if (answered.contains(" ") || answered.length() > MAX_UNIT_LENGTH || !answered.chars()
                                                                                          .allMatch(Character::isLetter)) {
                throw new FoodLookupException("niepoprawna nowa jednostka: '" + answered + "'");
            }
            if (request.countGiven() && "g".equals(answered)) {
                throw new FoodLookupException("gramy przy liczbie sztuk");
            }
            return newUnit(answered, root);
        }
        if (request.countGiven() && "g".equals(unit)) {
            throw new FoodLookupException("gramy przy liczbie sztuk");
        }
        return new UnitChoice(unit, false, null, List.of());
    }

    private static UnitChoice newUnit(String unit, JsonNode root) {
        String plural = StringUtils.normalizeSpace(root.path("unitPlural")
                                                       .asText(""))
                                   .toLowerCase(Locale.ROOT);
        if (plural.isEmpty() || plural.contains(" ") || plural.length() > MAX_UNIT_LENGTH) {
            plural = unit;
        }
        Set<String> forms = new LinkedHashSet<>();
        for (JsonNode form : root.path("unitForms")) {
            String text = StringUtils.normalizeSpace(form.asText(""))
                                     .toLowerCase(Locale.ROOT);
            if (!text.isEmpty() && !text.contains(" ") && text.length() <= MAX_UNIT_LENGTH && !UnitParser.isUnit(text)) {
                forms.add(text);
            }
        }
        forms.remove(unit);
        forms.remove(plural);
        return new UnitChoice(unit, true, plural, List.copyOf(forms));
    }

    private static boolean isKnown(String unit) {
        return UnitParser.getUnits()
                         .stream()
                         .anyMatch(known -> known.getName()
                                                 .equals(unit));
    }

    /** The model's confidence; anything but green, yellow or red counts as red (not sure). */
    private static AgreementFlag flag(JsonNode root) {
        return switch (root.path("confidence").asText("").toLowerCase(Locale.ROOT)) {
            case "green" -> AgreementFlag.GREEN;
            case "yellow" -> AgreementFlag.YELLOW;
            default -> AgreementFlag.RED;
        };
    }

    private static double number(JsonNode root, String field) {
        JsonNode node = root.path(field);
        if (!node.isNumber() || node.asDouble() < 0) {
            throw new FoodLookupException("niepoprawne pole " + field + ": " + node);
        }
        return node.asDouble();
    }
}
