package pl.diabetes.calculator.report.agent;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import pl.diabetes.calculator.model.entity.HealthRecordType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The agent's final answer (structured output, {@link #SCHEMA}).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AiAnalysis(String summary, WeeklyChange weeklyChange, List<Action> actions, List<Progress> progress, List<String> observations,
                         List<SettingsRecommendation> settingsRecommendations, List<MealFinding> mealFindings,
                         List<String> timingFindings, List<String> factorFindings, List<RiskItem> riskAssessment,
                         List<String> dietTips, List<String> lifestyleTips, List<DataGap> dataGaps,
                         List<String> questionsForUser,
                         List<CheckToRecord> checksToRecord, String aapsUpdate) {

    /** Progress verdicts, the same as the monthly report's. */
    public static final List<String> VERDICTS = List.of("lepiej", "bez zmian", "gorzej", "brak danych");

    /**
     * The one settings change chosen for this week, shown first in the e-mail. {@code setting} "brak zmiany" when no
     * change is warranted (then {@code change} says why).
     *
     * @param area       e.g. "baza", "IC", "ISF", "cel", "WBT (eCarbs)", "profil %"
     * @param setting    where to change it: AAPS profile hours or the application.yml key
     * @param change     current → new value
     * @param why        the numbers behind it
     * @param howToCheck what the next report will look at to judge it
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WeeklyChange(String area, String setting, String change, String why, String howToCheck) {

        public boolean isChange() {
            return setting != null && !setting.isBlank() && !setting.trim()
                                                                     .equalsIgnoreCase("brak zmiany");
        }
    }

    /** One of the at most 3 most important things to do this week. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Action(String action, String why) {
    }

    /** An earlier suggestion or problem, followed up with this week's data. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Progress(String topic, String before, String now, String verdict) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SettingsRecommendation(String area, String period, String suggestion, String rationale,
                                         String confidence) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record MealFinding(String subject, String problem, String suggestion) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RiskItem(String area, String level, String rationale, String recommendedChecks) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record DataGap(String gap, String why, String how) {
    }

    /** A check the web form should offer: {@code type} is a code from {@link HealthRecordType#codes()}. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record CheckToRecord(String type, String reason) {
    }

    public static final Map<String, Object> SCHEMA = schema();

    private static Map<String, Object> schema() {
        Map<String, Object> string = Map.of("type", "string");
        Map<String, Object> strings = Map.of("type", "array", "items", string);
        Map<String, Object> props = new LinkedHashMap<>();
        props.put("summary", Map.of("type", "string", "description",
                                    "3-6 zdań: co poszło dobrze, największe ryzyko, jedna rzecz do skupienia"));
        props.put("weeklyChange", Map.of("type", "object", "properties", object("area", "setting", "change", "why",
                                                                                "howToCheck").get("properties"),
                                         "required", List.of("area", "setting", "change", "why", "howToCheck"),
                                         "additionalProperties", false, "description",
                                         "jedna najważniejsza zmiana ustawień na ten tydzień (setting \"brak zmiany\", "
                                                 + "gdy żadna nie jest uzasadniona)"));
        props.put("actions", Map.of("type", "array", "items", object("action", "why"), "description",
                                    "najwyżej 3 najważniejsze działania na ten tydzień, mierzalne, w formie "
                                            + "jeśli/kiedy X, to Y, z uzasadnieniem z danych"));
        Map<String, Object> progress = object("topic", "before", "now", "verdict");
        @SuppressWarnings("unchecked")
        Map<String, Object> progressProps = (Map<String, Object>) progress.get("properties");
        progressProps.put("verdict", Map.of("type", "string", "enum", VERDICTS));
        props.put("progress", Map.of("type", "array", "items", progress, "description",
                                     "działania i sugestie z poprzednich raportów sprawdzone na danych tego "
                                             + "tygodnia"));
        props.put("observations", strings);
        props.put("settingsRecommendations", array(object("area", "period", "suggestion", "rationale",
                                                          "confidence")));
        props.put("mealFindings", array(object("subject", "problem", "suggestion")));
        props.put("timingFindings", strings);
        props.put("factorFindings", strings);
        props.put("riskAssessment", array(object("area", "level", "rationale", "recommendedChecks")));
        props.put("dietTips", strings);
        props.put("lifestyleTips", strings);
        props.put("dataGaps", array(object("gap", "why", "how")));
        props.put("questionsForUser", strings);
        Map<String, Object> check = object("type", "reason");
        @SuppressWarnings("unchecked")
        Map<String, Object> checkProps = (Map<String, Object>) check.get("properties");
        checkProps.put("type", Map.of("type", "string", "enum", HealthRecordType.codes()));
        props.put("checksToRecord", Map.of("type", "array", "items", check, "description",
                                           "pełna aktualna lista badań do kontrolowania i wpisywania w aplikacji"));
        props.put("aapsUpdate", Map.of("type", "string", "description",
                                       "gdy <aaps> ma pole nowaWersja: wniosek z notatek wydań, czy użytkownik musi coś "
                                               + "zmienić po aktualizacji AAPS (które ustawienia, profil, automatyzacje) "
                                               + "albo że nic; pusty string, gdy nowej wersji nie ma"));
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("type", "object");
        root.put("properties", props);
        root.put("required", List.copyOf(props.keySet()));
        root.put("additionalProperties", false);
        return root;
    }

    private static Map<String, Object> array(Map<String, Object> items) {
        return Map.of("type", "array", "items", items);
    }

    private static Map<String, Object> object(String... fields) {
        Map<String, Object> props = new LinkedHashMap<>();
        for (String f : fields) {
            props.put(f, Map.of("type", "string"));
        }
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("type", "object");
        o.put("properties", props);
        o.put("required", List.of(fields));
        o.put("additionalProperties", false);
        return o;
    }
}
