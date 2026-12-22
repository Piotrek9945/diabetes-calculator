package pl.diabetes.calculator.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.PropertyPlaceholderHelper;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/** application.yml binds into {@link HypoTempTargetProperties}. */
class HypoTempTargetPropertiesYmlTest {

    @Test
    void bindsQuickWizardButtonAndAapsHypoPreset() throws Exception {
        var sources = new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"));
        PropertyPlaceholderHelper helper = new PropertyPlaceholderHelper("${", "}", ":", true);
        PlaceholdersResolver resolver = value -> value instanceof String text
                ? helper.replacePlaceholders(text, name -> null)
                : value;

        HypoTempTargetProperties p = new Binder(ConfigurationPropertySources.from(sources), resolver)
                .bind("hypo-tt", HypoTempTargetProperties.class)
                .get();

        assertThat(p.isEnabled()).isTrue();
        assertThat(p.getTriggerNotes()).containsExactly("tabletka z glukozą");
        assertThat(p.getTargetMgdl()).isBetween(72, 180).isEqualTo(160);
        assertThat(p.getDurationMinutes()).isEqualTo(120);
        assertThat(p.getReason()).isEqualTo("Hypo");
        assertThat(p.getLookback()).isEqualTo(Duration.ofMinutes(10));
    }
}
