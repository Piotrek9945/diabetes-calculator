package pl.diabetes.calculator.report.health;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class HealthAnalysisSchemaTest {

    @SuppressWarnings("unchecked")
    private static void checkObjects(Object node, String path) {
        if (node instanceof Map<?, ?> m) {
            if ("object".equals(m.get("type"))) {
                Map<String, Object> props = (Map<String, Object>) m.get("properties");
                assertThat((List<String>) m.get("required")).as(path)
                                                            .containsExactlyElementsOf(props.keySet());
                assertThat(m.get("additionalProperties")).as(path)
                                                         .isEqualTo(false);
            }
            m.forEach((k, v) -> checkObjects(v, path + "." + k));
        } else if (node instanceof List<?> l) {
            l.forEach(v -> checkObjects(v, path));
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void everyObjectRequiresAllItsPropertiesAndNutritionHasItsOwnSchema() {
        checkObjects(HealthAnalysis.SCHEMA, "$");
        checkObjects(HealthAnalysis.NUTRITION_SCHEMA, "$nutrition");
        // nutrition comes in a follow-up turn: one schema with both is too large for the API
        assertThat((Map<String, Object>) HealthAnalysis.SCHEMA.get("properties")).doesNotContainKey("nutrition");
        Map<String, Object> nutrition = (Map<String, Object>) HealthAnalysis.NUTRITION_SCHEMA.get("properties");
        assertThat(nutrition).containsKeys("overview", "dietGaps", "foodFirst", "testsToDo", "otherTests",
                                           "supplementation", "tips");
        Map<String, Object> test = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) nutrition.get(
                "testsToDo")).get("items")).get("properties");
        // lab codes are listed in the description, not an enum: the enum made the grammar too large for the API
        Map<String, Object> type = (Map<String, Object>) test.get("type");
        assertThat(type).doesNotContainKey("enum");
        assertThat((String) type.get("description")).contains("FERRITIN")
                                                    .doesNotContain("CUSTOM");
    }

    @Test
    @SuppressWarnings("unchecked")
    void safetyFieldsOfSupplementsKeepTheirEnums() {
        Map<String, Object> nutrition = (Map<String, Object>) HealthAnalysis.NUTRITION_SCHEMA.get("properties");
        Map<String, Object> supplement = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) nutrition.get(
                "supplementation")).get("items")).get("properties");
        assertThat(((Map<String, Object>) supplement.get("labToConfirm"))).doesNotContainKey("enum");
        for (String field : List.of("nutrient", "status", "amountUnit")) {
            assertThat(((Map<String, Object>) supplement.get(field))).as(field)
                                                                     .containsKey("enum");
        }
    }

    @Test
    void oldAnswerWithoutNutritionStillReads() throws Exception {
        HealthAnalysis a = new ObjectMapper().readValue("{\"summary\":\"x\",\"unknown\":1}", HealthAnalysis.class);

        assertThat(a.summary()).isEqualTo("x");
        assertThat(a.nutrition()).isNull();
    }
}
