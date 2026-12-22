package pl.diabetes.calculator.report.health;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class HealthDataLoaderTest {

    private static MonthlyHealthReport report(String from, String to) {
        MonthlyHealthReport r = new MonthlyHealthReport();
        r.setPeriodFrom(LocalDate.parse(from));
        r.setPeriodTo(LocalDate.parse(to));
        return r;
    }

    @Test
    void previousMonthlyEndBeforeThePeriodOnePerPeriodNewestFirst() {
        MonthlyHealthReport octRerun = report("2026-10-01", "2026-10-31");
        MonthlyHealthReport octFirst = report("2026-10-01", "2026-10-31");
        MonthlyHealthReport sep = report("2026-09-01", "2026-09-30");
        MonthlyHealthReport nov = report("2026-11-01", "2026-11-30");    // overlaps a 30-day manual run
        // repository order: newest createdAt first
        List<MonthlyHealthReport> sent = List.of(nov, sep, octRerun, octFirst);

        List<MonthlyHealthReport> previous = HealthDataLoader.previousMonthly(
                sent, new HealthPeriod(LocalDate.parse("2026-11-09"), LocalDate.parse("2026-12-08")), 12);

        assertThat(previous).containsExactly(octRerun, sep);
    }

    @Test
    void loopStatesCoverTheWholePeriod() {
        var properties = new pl.diabetes.calculator.report.ReportProperties();
        HealthDataLoader loader = new HealthDataLoader(null, null, null, null, null, null, null, null, properties);

        assertThat(loader.loopDays(HealthPeriod.month(java.time.YearMonth.of(2026, 10)))).isEqualTo(34);
        assertThat(loader.loopDays(new HealthPeriod(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-07"))))
                .isEqualTo(28);
    }
}
