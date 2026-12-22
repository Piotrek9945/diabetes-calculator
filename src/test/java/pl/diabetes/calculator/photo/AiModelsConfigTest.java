package pl.diabetes.calculator.photo;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Checks the default {@code ai.models} in application.yml (no {@code AI_*_ENABLED} variables set).
 */
class AiModelsConfigTest {

    @Test
    void g36FlashAndG35LiteFirstThenSonnetAndG37FlashByDefault() throws Exception {
        AiProperties properties = PhotoBenchmarkTest.loadProperties();

        assertThat(properties.getModels())
                .extracting(AiProperties.Model::getProvider, AiProperties.Model::getModel, AiProperties.Model::getLabel,
                            AiProperties.Model::getEffort, AiProperties.Model::isEnabled,
                            AiProperties.Model::isEscalation)
                .containsExactly(tuple("claude", "claude-opus-5-5", "Opus", "low", false, false),
                                 tuple("claude", "claude-sonnet-5-6", "Sonnet", "low", true, true),
                                 tuple("claude", "claude-haiku-5-5", "Haiku", "low", false, false),
                                 tuple("gemini", "gemini-4-carbon", "G4 Carbon", "low", false, false),
                                 tuple("gemini", "gemini-3.8-flash", "G3.8 Flash", "low", false, false),
                                 tuple("gemini", "gemini-3.7-flash", "G3.7 Flash", "low", true, true),
                                 tuple("gemini", "gemini-3.6-flash", "G3.6 Flash", "low", true, false),
                                 tuple("gemini", "gemini-3.5-flash-lite", "G3.5 Lite", "low", true, false),
                                 tuple("gemini", "gemini-3.1-flash-lite", "G3.1 Lite", "low", false, false));
    }

    @Test
    void everyModelHasAPrice() throws Exception {
        assertThat(PhotoBenchmarkTest.loadProperties().getModels())
                .allSatisfy(model -> assertThat(model.costUsd(1_000_000, 0)).as(model.getModel()).isPositive());
    }

    @Test
    void disabledModelGetsNoEstimator() {
        AiProperties properties = new AiProperties();
        AiProperties.Model claude = new AiProperties.Model();
        claude.setProvider("claude");
        claude.setModel("claude-haiku-5-5");
        claude.setLabel("Haiku");
        AiProperties.Model gemini = new AiProperties.Model();
        gemini.setProvider("gemini");
        gemini.setModel("gemini-4-carbon");
        gemini.setLabel("Gemini");
        gemini.setEnabled(false);
        properties.getModels().add(claude);
        properties.getModels().add(gemini);

        assertThat(PhotoEstimationService.createEstimators(properties))
                .extracting(FoodPhotoEstimator::label)
                .containsExactly("Haiku");
    }
}
