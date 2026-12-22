package pl.diabetes.calculator.report.health;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import pl.diabetes.calculator.model.entity.HealthRecordType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The monthly agent's final answer (structured output, {@link #SCHEMA}). Every text in the mail apart from the numbers
 * comes from here: there is no fixed fallback text, without the AI the mail says the part is missing.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record HealthAnalysis(String summary, List<AreaComment> areaComments, List<Progress> progress,
                             List<Connection> connections, List<Lesson> lessons, List<Action> actions,
                             String weeklyConsistency, List<String> doctorTopics, List<String> questionsForUser,
                             List<DataGap> dataGaps, Nutrition nutrition) {

    /** Without the nutrition part (reports before it existed, tests). */
    public HealthAnalysis(String summary, List<AreaComment> areaComments, List<Progress> progress,
                          List<Connection> connections, List<Lesson> lessons, List<Action> actions,
                          String weeklyConsistency, List<String> doctorTopics, List<String> questionsForUser,
                          List<DataGap> dataGaps) {
        this(summary, areaComments, progress, connections, lessons, actions, weeklyConsistency, doctorTopics,
             questionsForUser, dataGaps, null);
    }

    /** Meals of {@link PlanDay}, in display order. */
    public static final List<String> MEALS = List.of("śniadanie", "drugie śniadanie", "obiad", "podwieczorek",
                                                     "kolacja");
    /** Scorecard areas the agent comments on, in display order. */
    public static final List<String> AREAS = List.of("Cukrzyca", "Sen", "Regeneracja", "Aktywność", "Ciało",
                                                     "Ciśnienie", "Badania", "Samopoczucie");
    public static final List<String> VERDICTS = List.of("lepiej", "bez zmian", "gorzej", "brak danych");
    public static final List<String> CONFIDENCE = List.of("silne", "umiarkowane", "słabe");

    /** @param comment what the numbers say; @param advice recommendations and tips for the scorecard's last column */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AreaComment(String area, String comment, String advice) {
    }

    /** A past action, weekly-report advice or earlier problem, followed up with this period's data. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Progress(String topic, String before, String now, String verdict) {
    }

    /** A pattern across areas (e.g. short nights → higher insulin need), with the data behind it. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Connection(String finding, String evidence, String confidence) {
    }

    /** "Lekcja miesiąca": a topic picked from the data, explained in several paragraphs. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Lesson(String title, String whyNow, List<String> paragraphs, List<String> tips) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Action(String action, String why) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DataGap(String gap, String how) {
    }

    /** What to do with a supplement: a new one, after a lab test, or a verdict on one the user takes. */
    public static final List<String> SUPPLEMENT_STATUS = List.of("zacznij teraz", "po badaniu", "kontynuuj",
                                                                 "zwiększ", "zmniejsz", "odstaw");
    public static final List<String> EVIDENCE_GRADES = List.of("A", "B", "C");
    public static final List<String> AMOUNT_UNITS = List.of("µg", "IU", "mg", "g", "");

    /**
     * "Odżywianie i suplementacja": diet gaps from food-group frequency, food-first advice, tests to confirm, and
     * supplements only when needed. Null for reports made before this part existed.
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Nutrition(String overview, List<DietGap> dietGaps, List<FoodAdvice> foodFirst,
                            List<TestToDo> testsToDo, List<OtherTest> otherTests,
                            List<SupplementAdvice> supplementation, List<String> tips, MealPlan mealPlan) {

        public Nutrition(String overview, List<DietGap> dietGaps, List<FoodAdvice> foodFirst, List<TestToDo> testsToDo,
                         List<OtherTest> otherTests, List<SupplementAdvice> supplementation, List<String> tips) {
            this(overview, dietGaps, foodFirst, testsToDo, otherTests, supplementation, tips, null);
        }
    }

    /** Sample 3-day menu that puts the diet advice into practice (null in reports made before it existed). */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MealPlan(String intro, List<PlanDay> days) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlanDay(String day, List<PlanMeal> meals) {
    }

    /** @param carbsG estimated carbs per portion (g), for the bolus */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record PlanMeal(String meal, String dish, List<String> ingredients, List<String> steps, int minutes,
                           int carbsG, String why) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DietGap(String gap, String nutrients, String evidence, String confidence) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FoodAdvice(String advice, String whyImportant, String howMuch, String coversGap) {
    }

    /** @param type a catalog code ({@link pl.diabetes.calculator.model.entity.HealthRecordType#codes()}) */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TestToDo(String type, String reason, String when) {
    }

    /** A test outside the catalog; the user enters its result as "Inne badanie". */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record OtherTest(String name, String reason) {
    }

    /**
     * One supplement: a new recommendation or a verdict on one the user takes.
     *
     * @param dailyAmount      daily amount of the nutrient in {@code amountUnit}; 0 when not applicable (e.g. stop)
     * @param effectAssessment for a supplement the user takes: what the labs before/after and months taken show
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SupplementAdvice(String name, String nutrient, String status, String form, String productExamples,
                                   double dailyAmount, String amountUnit, String routine, String duration,
                                   String whyImportant, String evidence, String whyThisProduct, String whyThisDosing,
                                   String effectAssessment, String evidenceGrade, String confidence,
                                   String labToConfirm, String retest) {
    }

    /**
     * The first answer: everything except {@code nutrition}, which the agent writes in a follow-up turn
     * ({@link #NUTRITION_SCHEMA}). One schema with both compiled into a grammar the API rejected as too large.
     */
    public static final Map<String, Object> SCHEMA = schema();
    /** The follow-up answer: the {@link Nutrition} object, stored as {@code nutrition} of the first answer. */
    public static final Map<String, Object> NUTRITION_SCHEMA = nutritionSchema();

    private static Map<String, Object> schema() {
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("summary", text("4-7 zdań: ogólny stan zdrowia w tym okresie, co się poprawiło lub pogorszyło"));
        props.put("areaComments", array(object(ordered(
                "area", Map.of("type", "string", "enum", AREAS),
                "comment", text("1-3 zdania: co mówią liczby tego obszaru, na tle historii"),
                "advice", text("2-4 zdania: konkretne zalecenia i wskazówki dla tego obszaru, z liczbami "
                                       + "pacjenta (cel, ile brakuje, jak to zrobić)"))),
                                           "po jednym na każdy obszar"));
        props.put("progress", array(object(ordered(
                "topic", text("działanie, wskazówka lub problem z wcześniejszych raportów"),
                "before", text("jak było / co zalecono, z datą raportu"),
                "now", text("co pokazują dane teraz"),
                "verdict", Map.of("type", "string", "enum", VERDICTS))),
                                        "postępy względem poprzednich raportów miesięcznych i tygodniowych"));
        props.put("connections", array(object(ordered(
                "finding", text("powiązanie między obszarami"),
                "evidence", text("liczby z danych, które to pokazują"),
                "confidence", Map.of("type", "string", "enum", CONFIDENCE))),
                                           "2-5 powiązań między obszarami"));
        props.put("lessons", array(object(ordered(
                "title", text("temat lekcji"),
                "whyNow", text("1-2 zdania: dlaczego ten temat w tym miesiącu, z danymi"),
                "paragraphs", array(Map.of("type", "string"), "3-6 akapitów edukacyjnych"),
                "tips", array(Map.of("type", "string"), "3-6 praktycznych wskazówek"))),
                                       "1-2 lekcje miesiąca, inne niż w poprzednich raportach"));
        props.put("actions", array(object(ordered("action", text("działanie"), "why", text("uzasadnienie z danych"))),
                                   "najwyżej 3 najważniejsze działania na następny miesiąc"));
        props.put("weeklyConsistency", text("jak miesiąc ma się do raportów tygodniowych: wspólne wątki, czy ich "
                                                    + "wskazówki działają"));
        props.put("doctorTopics", array(Map.of("type", "string"), null));
        props.put("questionsForUser", array(Map.of("type", "string"), null));
        props.put("dataGaps", array(object(ordered("gap", text("czego brakuje"), "how", text("jak uzupełnić"))),
                                    null));
        return object(props);
    }

    /**
     * The lab-code fields are plain strings with the codes in the description, not enums, to keep the grammar small:
     * they only feed labels, and an unknown code is shown as is. The safety-relevant enums (nutrient, status, unit)
     * stay.
     */
    private static Map<String, Object> nutritionSchema() {
        String codes = String.join(", ", HealthRecordType.codes());
        return object(ordered(
                "overview", text("2-4 zdania: czy dieta pokrywa potrzeby, czy suplementy są potrzebne (wolno "
                                         + "napisać, że nie są), co zmienić najpierw"),
                "dietGaps", array(object(ordered(
                        "gap", text("możliwa luka, np. mało ryb"),
                        "nutrients", text("składniki, których może brakować"),
                        "evidence", text("liczby z nutrition.foodPatterns: dni/tydzień, pokrycie danych"),
                        "confidence", Map.of("type", "string", "enum", CONFIDENCE))),
                                  "0-4 możliwe luki; tylko z danych foodPatterns"),
                "foodFirst", array(object(ordered(
                        "advice", text("konkretna zmiana w jedzeniu, z produktami, które użytkownik już je"),
                        "whyImportant", text("dlaczego to ważne"),
                        "howMuch", text("ile i jak często, np. 2 porcje ryby tygodniowo"),
                        "coversGap", text("którą lukę pokrywa i czy zastępuje suplement"))),
                                   "0-4 porady żywieniowe; najpierw jedzenie, potem tabletki"),
                "testsToDo", array(object(ordered(
                        "type", text("kod badania z katalogu, jeden z: " + codes),
                        "reason", text("po co, np. potwierdzenie luki albo kontrola suplementu"),
                        "when", text("przy której wizycie w laboratorium (data z labVisit)"))),
                                   "badania z katalogu tylko gdy naprawdę potrzebne; pusta lista, gdy nic"),
                "otherTests", array(object(ordered("name", text("badanie spoza katalogu"),
                                                   "reason", text("po co"))),
                                    "0-2 badania spoza katalogu, tylko gdy uzasadnione"),
                "supplementation", array(object(ordered(
                        "name", text("nazwa, np. witamina D3"),
                        "nutrient", Map.of("type", "string", "enum", SupplementSafety.NUTRIENTS),
                        "status", Map.of("type", "string", "enum", SUPPLEMENT_STATUS),
                        "form", text("forma, np. cholekalcyferol w oleju, kapsułka 2000 IU"),
                        "productExamples", text("kryteria wyboru i 1-2 przykłady produktów dostępnych w Polsce"),
                        "dailyAmount", Map.of("type", "number",
                                              "description", "dawka dzienna składnika; 0 gdy nie dotyczy"),
                        "amountUnit", Map.of("type", "string", "enum", AMOUNT_UNITS),
                        "routine", text("kiedy i jak: pora, z jakim posiłkiem, odstęp od leków"),
                        "duration", text("jak długo, do kiedy, co potem"),
                        "whyImportant", text("dlaczego to ważne dla tego użytkownika"),
                        "evidence", text("jak doszedłeś do wniosku: liczby z diety, badań, sezonu, historii"),
                        "whyThisProduct", text("dlaczego ta forma / ten produkt"),
                        "whyThisDosing", text("dlaczego ta dawka i ta pora, odniesienie do UL i wyników"),
                        "effectAssessment", text("dla brane: co pokazują badania przed/po i ile miesięcy brane; "
                                                         + "pusty tekst dla nowych"),
                        "evidenceGrade", Map.of("type", "string", "enum", EVIDENCE_GRADES),
                        "confidence", Map.of("type", "string", "enum", CONFIDENCE),
                        "labToConfirm", text("kod badania potwierdzającego z katalogu (" + codes
                                                     + ") albo pusty tekst, gdy żadne"),
                        "retest", text("co i kiedy sprawdzić; pusty tekst gdy nic"))),
                                         "najwyżej 3 'zacznij teraz'; ocena każdego obecnie branego suplementu; "
                                                 + "pusta lista, gdy suplementy nie są potrzebne"),
                "tips", array(Map.of("type", "string"),
                              "0-3 krótkie praktyczne wskazówki, inne niż w poprzednim raporcie"),
                "mealPlan", object(ordered(
                        "intro", text("1-2 zdania: jakie zalecenia i luki realizuje jadłospis, jakie produkty "
                                              + "sezonowe wykorzystuje"),
                        "days", array(object(ordered(
                                "day", text("Dzień 1, Dzień 2 albo Dzień 3"),
                                "meals", array(object(ordered(
                                        "meal", Map.of("type", "string", "enum", MEALS),
                                        "dish", text("nazwa potrawy"),
                                        "ingredients", array(Map.of("type", "string"),
                                                             "składniki z ilością na 1 porcję, np. 2 jajka"),
                                        "steps", array(Map.of("type", "string"), "3-6 krótkich kroków"),
                                        "minutes", Map.of("type", "integer",
                                                          "description", "łączny czas przygotowania w minutach"),
                                        "carbsG", Map.of("type", "integer", "description",
                                                         "szacunkowe węglowodany na porcję w g, co 5 g"),
                                        "why", text("1 zdanie: której luce lub zaleceniu służy"))),
                                               "śniadanie, obiad, kolacja; przekąska opcjonalnie"))),
                                      "dokładnie 3 dni")))));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> ordered(Object... keyValues) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            m.put((String) keyValues[i], keyValues[i + 1]);
        }
        return m;
    }

    private static Map<String, Object> text(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static Map<String, Object> array(Map<String, Object> items, String description) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("type", "array");
        a.put("items", items);
        if (description != null) {
            a.put("description", description);
        }
        return a;
    }

    /** Object with every property required and no others; keeps the given order for {@link LinkedHashMap}. */
    private static Map<String, Object> object(Map<String, Object> properties) {
        Map<String, Object> props = new LinkedHashMap<>(properties);
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("type", "object");
        o.put("properties", props);
        o.put("required", List.copyOf(props.keySet()));
        o.put("additionalProperties", false);
        return o;
    }
}
