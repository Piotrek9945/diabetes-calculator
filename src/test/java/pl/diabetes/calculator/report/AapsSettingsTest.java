package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AapsSettingsTest {

    @Test
    void describesEveryCatalogKeyWithMeaningDefaultAndValue() {
        Map<String, String> configured = new LinkedHashMap<>();
        configured.put("apsMaxBasal", "6");            // matches ApsMaxBasal regardless of case
        configured.put("ApsUseSmbWithCob", " ");       // blank = not given
        configured.put("own-note", "pompa w kieszeni");

        List<Map<String, String>> described = AapsSettings.describe(configured);

        assertThat(described).hasSize(AapsSettings.CATALOG.size() + 1);
        Map<String, String> maxBasal = described.stream()
                                                .filter(m -> m.get("klucz")
                                                              .equals("ApsMaxBasal"))
                                                .findFirst()
                                                .orElseThrow();
        assertThat(maxBasal).containsEntry("wartosc", "6")
                            .containsEntry("kluczAaps", "openapsma_max_basal")
                            .containsEntry("jednostka", "U/h")
                            .containsKey("znaczenie")
                            .containsKey("domyslnieWAaps");
        assertThat(AapsSettings.missing(configured)).contains("ApsUseSmbWithCob")
                                                    .doesNotContain("ApsMaxBasal");
        assertThat(described.get(described.size() - 1)).containsEntry("klucz", "own-note");
    }

    @Test
    void sourcesPointAtTheConfiguredVersion() {
        Map<String, Object> sources = AapsSettings.sources("4.0.0");

        assertThat(sources.get("wersjaAaps")).isEqualTo("4.0.0");
        assertThat((List<?>) sources.get("pliki")).isNotEmpty()
                                                  .allSatisfy(u -> assertThat(u.toString()).startsWith(
                                                          "https://raw.githubusercontent.com/nightscout/AndroidAPS/4.0.0/"));
    }
}
