package pl.diabetes.calculator.report.data;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/** The days the clocks change in Poland have 23 and 25 hours: local hours must not be start of day + N hours. */
class ReportDataClockChangeTest {

    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    @Test
    void localHoursOnTheDayTheClocksGoForward() {
        LocalDate day = LocalDate.of(2027, 3, 28);

        assertThat(Instant.ofEpochMilli(ReportData.atHour(day, 1, WARSAW))).isEqualTo("2027-03-28T00:00:00Z");
        assertThat(Instant.ofEpochMilli(ReportData.atHour(day, 3, WARSAW))).isEqualTo("2027-03-28T01:00:00Z");
        assertThat(Instant.ofEpochMilli(ReportData.atHour(day, 21, WARSAW))).isEqualTo("2027-03-28T19:00:00Z");
    }

    @Test
    void localHoursOnTheDayTheClocksGoBack() {
        LocalDate day = LocalDate.of(2026, 10, 25);

        assertThat(Instant.ofEpochMilli(ReportData.atHour(day, 2, WARSAW))).isEqualTo("2026-10-25T00:00:00Z");
        assertThat(Instant.ofEpochMilli(ReportData.atHour(day, 3, WARSAW))).isEqualTo("2026-10-25T02:00:00Z");
        assertThat(Instant.ofEpochMilli(ReportData.atHour(day, 21, WARSAW))).isEqualTo("2026-10-25T20:00:00Z");
    }

    @Test
    void aWeekBackIsTheSameLocalTimeAcrossTheChange() {
        Instant sunday = Instant.parse("2026-10-25T17:00:00Z"); // 18:00 winter time, the day the clocks went back

        assertThat(ReportData.weekBefore(sunday, WARSAW)).isEqualTo("2026-10-18T16:00:00Z"); // 18:00 summer time
    }
}
