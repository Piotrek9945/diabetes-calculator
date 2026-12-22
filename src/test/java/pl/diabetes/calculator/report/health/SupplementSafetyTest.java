package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;

class SupplementSafetyTest {

    private static SupplementSafety.Nutrient n(String code) {
        return SupplementSafety.byCode(code)
                               .orElseThrow();
    }

    @Test
    void findsTheNutrientInSupplementNames() {
        assertThat(SupplementSafety.forName("Vigantoletten D3 1000")).map(SupplementSafety.Nutrient::code)
                                                                    .contains("witamina D");
        assertThat(SupplementSafety.forName("Magnez cytrynian")).map(SupplementSafety.Nutrient::code)
                                                               .contains("magnez");
        assertThat(SupplementSafety.forName("Tran norweski")).map(SupplementSafety.Nutrient::code)
                                                            .contains("omega-3");
        assertThat(SupplementSafety.forName("Tardyferon")).map(SupplementSafety.Nutrient::code)
                                                         .contains("żelazo");
        assertThat(SupplementSafety.forName("Metformina")).isEmpty();
    }

    @Test
    void convertsUnits() {
        assertThat(SupplementSafety.toNutrientUnit(n("witamina D"), 4000.0, "IU")).isEqualTo(100.0);
        assertThat(SupplementSafety.toNutrientUnit(n("witamina D"), 2000.0, "j.m.")).isEqualTo(50.0);
        assertThat(SupplementSafety.toNutrientUnit(n("magnez"), 0.4, "g")).isEqualTo(400.0);
        assertThat(SupplementSafety.toNutrientUnit(n("kwas foliowy"), 0.4, "mg")).isEqualTo(400.0);
        assertThat(SupplementSafety.toNutrientUnit(n("magnez"), 2.0, "kaps.")).isNull();
        assertThat(SupplementSafety.toNutrientUnit(n("magnez"), 100.0, "IU")).isNull();
    }

    @Test
    void lowSunSeasonIsSeptemberToApril() {
        assertThat(SupplementSafety.lowSunSeason(LocalDate.of(2026, 9, 1))).isTrue();
        assertThat(SupplementSafety.lowSunSeason(LocalDate.of(2026, 4, 30))).isTrue();
        assertThat(SupplementSafety.lowSunSeason(LocalDate.of(2026, 5, 1))).isFalse();
        assertThat(SupplementSafety.lowSunSeason(LocalDate.of(2026, 8, 31))).isFalse();
    }

    @Test
    void promptTextListsLimitsAndRules() {
        assertThat(SupplementSafety.PROMPT_TEXT).contains("witamina D: UL 100 µg", "magnez: UL 250 mg (tylko z "
                                                                + "suplementów)", "Lewotyroksyna", "potas")
                                                .doesNotContain("- inne");
    }
}
