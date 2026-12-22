package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AapsReleaseCheckerTest {

    @Test
    void comparesVersionNumbers() {
        assertThat(AapsReleaseChecker.isNewer("4.0.0", "4.0.1")).isTrue();
        assertThat(AapsReleaseChecker.isNewer("4.0.0", "v4.1")).isTrue();
        assertThat(AapsReleaseChecker.isNewer("4.0.9", "4.1.0")).isTrue();
        assertThat(AapsReleaseChecker.isNewer("3.4.2.6", "4.0.0")).isTrue();
        assertThat(AapsReleaseChecker.isNewer("4.0.0", "4.0.0")).isFalse();
        assertThat(AapsReleaseChecker.isNewer("4.0.1", "4.0.0")).isFalse();
        assertThat(AapsReleaseChecker.isNewer("4.0.10", "4.0.9")).isFalse();
        assertThat(AapsReleaseChecker.isNewer("4.0.0", "")).isFalse();
        assertThat(AapsReleaseChecker.isNewer("4.0.0", "ios-testflight")).isFalse();
    }

    @Test
    void updateOnlyWhenNewer() {
        assertThat(AapsReleaseChecker.update("4.0.0", "4.0.1", "https://x")).isEqualTo(
                new AapsReleaseChecker.Update("4.0.0", "4.0.1", "https://x"));
        assertThat(AapsReleaseChecker.update("4.0.1", "4.0.1", "https://x")).isNull();
        assertThat(AapsReleaseChecker.update("4.0.0", null, null)).isNull();
    }

    @Test
    void newVersionGoesToTheAgentWithNotesLink() {
        var m = AapsSettings.newVersion(new AapsReleaseChecker.Update("4.0.0", "4.0.1", "https://gh/rel"));
        assertThat(m).containsEntry("wersja", "4.0.1")
                     .containsEntry("uzywanaWersja", "4.0.0")
                     .containsEntry("notatkiWydan", AapsReleaseChecker.RELEASE_NOTES_URL)
                     .containsEntry("wydanieNaGitHubie", "https://gh/rel");
    }

    @Test
    void mailShowsUpdateWithAndWithoutAi() {
        var update = new AapsReleaseChecker.Update("4.0.0", "4.0.1", "https://gh/rel");
        StringBuilder withoutAi = new StringBuilder();
        ReportHtmlRenderer.aapsUpdate(withoutAi, update, null);
        assertThat(withoutAi.toString()).contains("Nowa wersja AndroidAPS: 4.0.1")
                                        .contains("masz 4.0.0")
                                        .contains("Analiza zmian niedostępna")
                                        .contains(AapsReleaseChecker.RELEASE_NOTES_URL);
        StringBuilder none = new StringBuilder();
        ReportHtmlRenderer.aapsUpdate(none, null, null);
        assertThat(none).isEmpty();
    }
}
