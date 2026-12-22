package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** application.yml binds into {@link ReportProperties} the way the live report test (and the server) reads it. */
class ReportPropertiesYmlTest {

    @Test
    void aapsSettingsAndPatientFactsBind() throws Exception {
        ReportProperties p = LiveWeeklyReportTest.fromApplicationYml();

        assertThat(p.getAaps()).containsEntry("ApsUseDynamicSensitivity", "true")
                               .containsEntry("ApsMaxSmbFrequency", "3")
                               .containsEntry("AutosensMax", "1.5");
        assertThat(p.getAapsVersion()).isEqualTo("4.0.1");
        // every catalog key is in application.yml (empty = for the user to fill in), and every key there is known
        assertThat(AapsSettings.describe(p.getAaps())).hasSize(AapsSettings.CATALOG.size());
        assertThat(p.getPatient()
                    .getSex()).isEqualTo("mężczyzna");
        assertThat(p.getPatient()
                    .getBirthYear()).isEqualTo(1992);
        assertThat(p.getPatient()
                    .getConditions()).contains("nadciśnienie tętnicze");
        assertThat(p.getLoopDays()).isEqualTo(28);
    }
}
