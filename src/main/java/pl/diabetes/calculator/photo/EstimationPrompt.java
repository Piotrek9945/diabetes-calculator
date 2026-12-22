package pl.diabetes.calculator.photo;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.lang3.StringUtils;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The prompt and the JSON schema shared by every model. The schema is sent both in the prompt text and as the API's
 * structured-output schema, so the answer can be parsed without guessing. Kept short on purpose: it is paid for on
 * every photo.
 */
public final class EstimationPrompt {

    private static final List<String> NUTRIENT_FIELDS = List.of("carbsMin", "carbsMax", "fatMin", "fatMax", "proteinMin",
                                                                "proteinMax", "kcalMin", "kcalMax");

    /** JSON schema of the expected answer, as a plain map (serializable by Jackson). */
    public static final Map<String, Object> SCHEMA = buildSchema();

    public static final String SYSTEM = """
            You estimate the nutrition of a meal from a photo for a person with type 1 diabetes, who doses insulin \
            from your numbers. Too many and too few carbs are both harmful (low or high blood sugar): give the most \
            likely values, without a safety margin in either direction.
            - List each distinct food or drink visible (include sauces, dressings, bread, drinks).
            - Estimate each portion's weight in grams from size cues. The size reference is the user's smartwatch \
            (Galaxy Watch Ultra), normally worn on the wrist that rests flat on the table next to the plate, so it is \
            almost in the plane of the food. The whole case is 47 mm wide (the outer edge of the case, always \
            visible, even when the screen is dark), its lit round screen is about 37 mm across, and the case is 12 mm \
            thick. Work in this order: size of each food in cm measured against the watch, then volume and weight in \
            grams, then nutrients. The wrist raises the watch 1-2 cm, so do not assume it is much closer to the lens \
            than the food. If the watch is not visible, do not guess a scale from it: use typical portion sizes, and \
            say in remarks that there was no scale.
            - The first photo is taken from above with the camera parallel to the table: scale food by the watch's \
            width in pixels. A second photo, if given, shows the same meal from the side at about 45 degrees above \
            the table: sizes across the view get their scale from the watch's width, while vertical sizes look \
            shortened to about 0.71 (cos 45 degrees), so real height is about the visible height divided by 0.71. Use \
            it to judge height and depth (rice or potato piles, soup or drink level in a bowl or glass; the watch's \
            12 mm thickness is a height check). Its distance to the lens can differ from the first photo.
            - A food partly covered by another (bread under a spread or topping, rice or potatoes under sauce or meat) \
            counts in full: judge its whole size from its visible edges and the side photo, not only the uncovered \
            part. A spread such as butter is a thin layer of a few grams.
            - Compute nutrients per 100 g times the weight, with the values of products sold in Poland (EU labels, \
            Polish food tables). Carbs = digestible carbohydrates, in grams, as on EU labels: they already exclude \
            fiber, so never subtract fiber from them again. kcal must be consistent with carbs, fat and protein.
            - If unsure about an amount give a realistic range (min < max), otherwise min = max. Integers only.
            - name: short common Polish name, lowercase, 1-3 words, no brands or details (e.g. "chleb biały", \
            "ziemniaki", "surówka z marchwi").
            - The user's description, if given, is authoritative about what the foods are; amounts come from the photo \
            unless the description states them.
            - confidence: how sure you are of the values. "high": the foods are clear and the amounts can be read from \
            the photo. "medium": some foods or amounts have to be guessed. "low": the photo is unclear, amounts are \
            hidden, or food is hard to identify.
            - remarks: one short Polish sentence with an important caveat (e.g. hidden sugar in sauce), else "".
            - Only when the user text says so, the last image is a LABEL photo, taken on purpose; meal photos are \
            never labels. A label is not food: read it, never list it as a food. Tell two kinds apart and never mix \
            them up: (1) the label of a single product or meal (nutrition table, per 100 g or per portion): it \
            describes only that product, so convert it to the amount actually shown in the meal photo; (2) the label \
            of a whole diet (boxed diet catering, a plan with several meals or daily totals): it covers more than \
            this meal, so use only the line of the meal that is in the meal photo, never the daily totals. Values \
            read clearly from a label that matches the food in the meal photo beat visual estimates. If it is \
            unclear which label it is or what it refers to, say so in remarks and use the question.
            - question: at most ONE question, only if its answer would change the carbs by more than about 10 g (e.g. \
            whether a drink or sauce is sweetened, what is hidden under something). Ask about the single most \
            important unknown, in Polish, short, in the plain form "Czy sos jest słodki?" or "Ile ...?" (the same \
            doubt is always worded the same way); else "". Never ask about what is visible in the photo or the \
            description already says, and never ask the same thing twice. Always still give your best estimate.
            - If no food is visible return an empty items list and explain in remarks.
            Answer only with JSON matching this schema:
            """ + toJson(SCHEMA);

    private EstimationPrompt() {
    }

    /** Text sent next to one photo from above, questions allowed. */
    public static String userText(String note) {
        return userText(note, false, true);
    }

    /** Text sent next to the image(s), no label photo. */
    public static String userText(String note, boolean sidePhoto, boolean questionsAllowed) {
        return userText(note, sidePhoto, false, questionsAllowed);
    }

    /**
     * Text sent next to the image(s): which image is which. The label photo, when there is one, is always the last
     * image and is announced here only, so the prompts of requests without a label never talk about labels.
     */
    public static String userText(String note, boolean sidePhoto, boolean labelPhoto, boolean questionsAllowed) {
        String intro;
        if (sidePhoto && labelPhoto) {
            intro = "Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie z boku, trzecie to etykieta (nie jedzenie).";
        } else if (sidePhoto) {
            intro = "Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie z boku.";
        } else if (labelPhoto) {
            intro = "Oszacuj posiłek ze zdjęć: pierwsze z góry, drugie to etykieta (nie jedzenie).";
        } else {
            intro = "Oszacuj posiłek ze zdjęcia.";
        }
        StringBuilder text = new StringBuilder(intro);
        if (StringUtils.isNotBlank(note)) {
            text.append(" Opis użytkownika: ").append(note.strip());
        }
        if (!questionsAllowed) {
            text.append(" Nie zadawaj pytań (question = \"\"). Fragmenty opisu w formie \"Pytanie: ... Odpowiedź: ...\" "
                                + "to już zadane i rozstrzygnięte pytania: uwzględnij odpowiedzi, nie powtarzaj ich i nie "
                                + "zadawaj nowych.");
        }
        return text.toString();
    }

    private static Map<String, Object> buildSchema() {
        Map<String, Object> itemProperties = new LinkedHashMap<>();
        itemProperties.put("name", Map.of("type", "string"));
        itemProperties.put("weightGrams", Map.of("type", "integer"));
        NUTRIENT_FIELDS.forEach(field -> itemProperties.put(field, Map.of("type", "integer")));

        Map<String, Object> item = new LinkedHashMap<>();
        item.put("type", "object");
        item.put("properties", itemProperties);
        item.put("required", List.copyOf(itemProperties.keySet()));
        item.put("additionalProperties", false);

        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("items", Map.of("type", "array", "items", item));
        properties.put("confidence", Map.of("type", "string", "enum", List.of("low", "medium", "high")));
        properties.put("remarks", Map.of("type", "string"));
        properties.put("question", Map.of("type", "string"));

        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", List.of("items", "confidence", "remarks", "question"));
        schema.put("additionalProperties", false);
        return schema;
    }

    private static String toJson(Object value) {
        try {
            return new ObjectMapper().writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }
}
