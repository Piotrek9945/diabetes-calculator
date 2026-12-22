package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.report.ReportProperties;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DailyHealthTableTest {

    /** 20 days; every 2nd night short (5 h) and the next day needs 10 j. more insulin. */
    private static List<Map<String, Object>> rows() {
        List<Map<String, Object>> rows = new ArrayList<>();
        for (int d = 0; d < 20; d++) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("data", LocalDate.of(2026, 11, 1)
                                   .plusDays(d)
                                   .toString());
            boolean shortNight = d % 2 == 0;
            r.put("senH", shortNight ? 5.0 : 7.5);
            boolean afterShort = d % 2 == 1;
            r.put("insulinaU", (afterShort ? 80.0 : 70.0) + d % 3);
            rows.add(r);
        }
        return rows;
    }

    @Test
    void comparesTheNextDayAfterShortNights() {
        Map<String, Object> r = DailyHealthTable.compare(rows(), "senH", "<", 6, "insulinaU", 1);

        assertThat(r.get("dniZWarunkiem")).isEqualTo(10);
        assertThat(r.get("dniPozostale")).isEqualTo(9);
        assertThat((Double) r.get("roznica")).isBetween(9.0, 11.0);
        assertThat(r.get("istotne")).isEqualTo(true);
        assertThat(r.get("wynik")).isEqualTo("insulinaU następnego dnia");
    }

    @Test
    void sameDayHasNoEffectAndFewDaysGiveOnlyCounts() {
        Map<String, Object> same = DailyHealthTable.compare(rows(), "senH", "<", 6, "insulinaU", 0);
        assertThat((Double) same.get("roznica")).isLessThan(0);

        Map<String, Object> few = DailyHealthTable.compare(rows().subList(0, 6), "senH", "<", 6, "insulinaU", 1);
        assertThat(few).containsEntry("dniZWarunkiem", 3)
                       .doesNotContainKey("roznica");
        assertThat((String) few.get("wniosek")).contains("za mało dni");
    }

    @Test
    void unknownMetricIsRejectedWithTheList() {
        assertThatThrownBy(() -> DailyHealthTable.compare(rows(), "piwo", ">", 0, "tirPct", 0))
                .hasMessageContaining("senH");
    }

    @Test
    void monthlyAgentGetsItsOwnLimitsAndKeepsTheModel() {
        ReportProperties p = new ReportProperties();
        ReportProperties m = p.forMonthly();

        assertThat(m.getEffort()).isEqualTo("high");
        assertThat(m.getMaxTokens()).isEqualTo(64000);
        assertThat(m.getMaxTurns()).isEqualTo(20);
        assertThat(m.getModel()).isEqualTo(p.getModel());
        assertThat(p.getEffort()).isEqualTo("high");
    }

    @Test
    void weeklyReportsOfTwelveWeeksAreRead() {
        HealthDataLoader loader = new HealthDataLoader(null, null, null, null, null, null, null, null, new ReportProperties());

        assertThat(loader.weeklyFrom(HealthPeriod.lastDays(LocalDate.of(2026, 12, 6), 30)))
                .isEqualTo(LocalDate.of(2026, 9, 14));
    }

    @Test
    void worseDayMetric() {
        var fixture = new pl.diabetes.calculator.report.ReportFixture(LocalDate.of(2026, 11, 30), 30).glucose(t -> 120);
        fixture.wellbeing.add(pl.diabetes.calculator.report.ReportFixture.checkin(LocalDate.of(2026, 11, 23), 3, 5,
                                                                                 LocalDate.of(2026, 11, 25)));
        HealthData data = new HealthData(HealthPeriod.month(java.time.YearMonth.of(2026, 11)), LocalDate.of(2026, 12, 6),
                                         fixture.build(), List.of(), List.of(), List.of(), List.of(),
                                         new ReportProperties.Patient(), List.of());

        List<Map<String, Object>> rows = DailyHealthTable.rows(data, LocalDate.of(2026, 11, 22),
                                                               LocalDate.of(2026, 11, 30));

        assertThat(rows.get(0)).doesNotContainKey("gorszyDzien");          // 22.11, week without a check-in
        assertThat(rows.get(1)).containsEntry("gorszyDzien", 0);           // 23.11
        assertThat(rows.get(3)).containsEntry("gorszyDzien", 1);           // 25.11
        assertThat(rows.get(8)).doesNotContainKey("gorszyDzien");          // 30.11, next week
        assertThat(DailyHealthTable.METRICS).containsKey("gorszyDzien");
    }
}
