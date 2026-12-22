package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.WellbeingCheckin;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WellbeingSectionTest {

    private static final LocalDate W1130 = LocalDate.of(2026, 11, 30);
    private static final LocalDate W1123 = LocalDate.of(2026, 11, 23);

    private static WellbeingCheckin checkin(LocalDate week, int item, int stress) {
        WellbeingCheckin c = ReportFixture.checkin(week, item, stress, week.plusDays(2));
        c.setDistressSources(List.of("HYPO"));
        c.setTags(List.of("SICK"));
        c.setNote("katar");
        return c;
    }

    @Test
    void weeklySectionUsesReportWeek() {
        Map<String, Object> s = WellbeingSection.weekly(List.of(checkin(W1130, 3, 6), checkin(W1123, 4, 3)),
                                                        LocalDate.of(2026, 12, 6));

        assertThat(s).containsEntry("tydzien", "2026-11-30 – 2026-12-06")
                     .doesNotContainKey("uwaga")
                     .containsEntry("who5", 60)
                     .containsEntry("stres", 6)
                     .containsEntry("zrodlaStresuCukrzycowego", List.of("strach przed niedocukrzeniem"))
                     .containsEntry("wydarzenia", List.of("choroba / infekcja"))
                     .containsEntry("gorszeDni", List.of("2026-12-02 śr"))
                     .containsEntry("notatka", "katar");
        assertThat((List<?>) s.get("poprzednie")).hasSize(1);
    }

    @Test
    void weeklySectionFallsBackToLastWeek() {
        Map<String, Object> s = WellbeingSection.weekly(List.of(checkin(W1130, 3, 6), checkin(W1123, 4, 3)),
                                                        LocalDate.of(2026, 12, 9));

        assertThat(s).containsEntry("tydzien", "2026-11-30 – 2026-12-06")
                     .containsEntry("uwaga", "poprzedni tydzień – bieżący jeszcze niewypełniony");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> previous = (List<Map<String, Object>>) s.get("poprzednie");
        assertThat(previous).singleElement()
                            .satisfies(p -> assertThat(p).containsEntry("tydzien", "2026-11-23 – 2026-11-29")
                                                         .containsEntry("who5", 80));
    }

    @Test
    void olderThanTwoWeeksIsNotUsed() {
        Map<String, Object> s = WellbeingSection.weekly(List.of(checkin(LocalDate.of(2026, 11, 9), 3, 6)),
                                                        LocalDate.of(2026, 12, 6));

        assertThat(s).isEqualTo(Map.of("status", "nie wypełniono"));
    }
}
