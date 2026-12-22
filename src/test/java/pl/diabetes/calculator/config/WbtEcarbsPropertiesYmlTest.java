package pl.diabetes.calculator.config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.PlaceholdersResolver;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.io.ClassPathResource;
import org.springframework.util.PropertyPlaceholderHelper;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/** application.yml binds into {@link WbtEcarbsProperties}. */
class WbtEcarbsPropertiesYmlTest {

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");

    @Test
    void bindsTheMealDependentPartOfTheWbtAnHourAfterTheMeal() throws Exception {
        var sources = new YamlPropertySourceLoader().load("application.yml", new ClassPathResource("application.yml"));
        PropertyPlaceholderHelper helper = new PropertyPlaceholderHelper("${", "}", ":", true);
        PlaceholdersResolver resolver = value -> value instanceof String text
                ? helper.replacePlaceholders(text, name -> null)
                : value;

        WbtEcarbsProperties p = new Binder(ConfigurationPropertySources.from(sources), resolver)
                .bind("wbt-ecarbs", WbtEcarbsProperties.class)
                .get();

        // the factors are tuned in application.yml: the test checks that they bind, not their current values
        assertThat(p.getFactor()).isEqualTo(yml(sources, "wbt-ecarbs.factor"));
        assertThat(p.getPerWbt()).isEqualTo(0.05);
        assertThat(p.getLowCarb()).isEqualTo(0.1);
        assertThat(p.getCarbRef()).isEqualTo(30);
        assertThat(p.getMinFactor()).isEqualTo(0.3);
        assertThat(p.getMaxFactor()).isEqualTo(yml(sources, "wbt-ecarbs.max-factor"));
        assertThat(p.getStartDelay()).isEqualTo(Duration.ofMinutes(60));
        assertThat(p.getMinWbt()).isEqualTo(1.0);
        assertThat(p.getBaseMinutes()).isEqualTo(120);
        assertThat(p.getMinutesPerWbt()).isEqualTo(60);
        assertThat(p.getMaxMinutes()).isEqualTo(360);
        assertThat(p.getSince()).isEqualTo(LocalDate.of(2026, 12, 11));
    }

    private static double yml(java.util.List<org.springframework.core.env.PropertySource<?>> sources, String key) {
        return Double.parseDouble(String.valueOf(sources.get(0).getProperty(key)));
    }

    @Test
    void gramsBeforeTheChangeStandForTenKcalAfterItForTenDividedByTheFactor() {
        WbtEcarbsProperties p = new WbtEcarbsProperties();

        assertThat(p.kcalPerGram(Instant.parse("2026-12-10T22:59:00Z"), ZONE)).isEqualTo(10);
        assertThat(p.kcalPerGram(Instant.parse("2026-12-10T23:01:00Z"), ZONE)).isEqualTo(20);
        p.setFactor(0);
        assertThat(p.kcalPerGram(Instant.parse("2026-12-12T12:00:00Z"), ZONE)).isEqualTo(10);
    }
}
