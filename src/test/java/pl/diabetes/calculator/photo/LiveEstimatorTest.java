package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Calls the real AI APIs (costs a few cents per run; one call per Claude model). Skipped unless
 * {@code LIVE_AI_TEST} is set:
 * <pre>
 * LIVE_AI_TEST=1 MEAL_PHOTO=c:/path/meal.jpg ./gradlew test --tests '*LiveEstimatorTest' -i
 * </pre>
 * Optional {@code GEMINI_MODEL} overrides the Gemini model (e.g. {@code gemini-4-hydrogen} on the free tier).
 * Needs {@code ANTHROPIC_API_KEY} and/or {@code GEMINI_API_KEY}. Without {@code MEAL_PHOTO} a plain grey image is sent,
 * which only checks that the API accepts the request.
 */
@EnabledIfEnvironmentVariable(named = "LIVE_AI_TEST", matches = ".+")
class LiveEstimatorTest {

    private static byte[] photo() throws Exception {
        String path = System.getenv("MEAL_PHOTO");
        byte[] raw = path == null ? PhotoEstimationServiceTest.jpeg(1024, 768) : Files.readAllBytes(Path.of(path));
        return new ImagePreparer(768, 1568).prepare(raw);
    }

    private static void run(FoodPhotoEstimator estimator) throws Exception {
        try {
            ModelEstimate estimate = estimator.estimate(photo(), System.getenv("MEAL_NOTE"));
            System.out.println(estimate);
            assertThat(estimate.items()).isNotEmpty();
        } catch (EstimationException e) {
            System.out.println(estimator.label() + ": " + e.getMessage());
            // a grey test image has no food: the request was accepted, the model just found nothing
            assertThat(e.getMessage()).startsWith("nie rozpoznano jedzenia");
        }
    }

    private static AiProperties.Model model(String id, String label) {
        AiProperties.Model model = new AiProperties.Model();
        model.setModel(id);
        model.setLabel(label);
        model.setEffort("low");
        return model;
    }

    @ParameterizedTest
    @ValueSource(strings = {"claude-opus-5-5", "claude-sonnet-5-5", "claude-haiku-5-5"})
    @EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
    void claude(String modelId) throws Exception {
        run(new ClaudeFoodPhotoEstimator(System.getenv("ANTHROPIC_API_KEY"), model(modelId, modelId), 90));
    }

    @Test
    @EnabledIfEnvironmentVariable(named = "GEMINI_API_KEY", matches = ".+")
    void gemini() throws Exception {
        run(new GeminiFoodPhotoEstimator("https://generativelanguage.googleapis.com", System.getenv("GEMINI_API_KEY"),
                                         model(System.getenv().getOrDefault("GEMINI_MODEL", "gemini-4-carbon"), "Gemini"), 90));
    }
}
