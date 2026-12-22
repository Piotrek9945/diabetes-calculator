package pl.diabetes.calculator.report.health;

import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.Supplement;
import pl.diabetes.calculator.model.entity.SupplementDecision;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.ReportData;

import java.time.LocalDate;
import java.util.List;

/**
 * Everything the monthly report reads, loaded once.
 *
 * @param report          glucose, treatments, meals, loop states and notes ({@code report.history-days} up to the
 *                        period end), as for the weekly report
 * @param wearable        watch days of the baseline ({@link HealthDataLoader#BASELINE_DAYS}) up to the period end,
 *                        oldest first
 * @param weeklyReports   weekly reports sent in the last {@code report.monthly.weekly-history-weeks} weeks up to the
 *                        period end (at least the whole period), oldest first
 * @param previousMonthly up to {@code report.monthly.previous-monthly} earlier sent monthly reports, newest first
 * @param offeredChecks   catalog codes the lab form offers now (picked by the latest weekly report)
 * @param supplements     every supplement and medication period ("Suplementy i leki"), any date
 * @param decisions       the user's decisions on earlier supplement recommendations
 */
public record HealthData(HealthPeriod period, LocalDate today, ReportData report, List<WearableDaily> wearable,
                         List<HealthRecord> records, List<WeeklyReport> weeklyReports,
                         List<MonthlyHealthReport> previousMonthly, ReportProperties.Patient patient,
                         List<String> offeredChecks, List<Supplement> supplements,
                         List<SupplementDecision> decisions) {

    /** Without supplements (tests). */
    public HealthData(HealthPeriod period, LocalDate today, ReportData report, List<WearableDaily> wearable,
                      List<HealthRecord> records, List<WeeklyReport> weeklyReports,
                      List<MonthlyHealthReport> previousMonthly, ReportProperties.Patient patient,
                      List<String> offeredChecks) {
        this(period, today, report, wearable, records, weeklyReports, previousMonthly, patient, offeredChecks,
             List.of(), List.of());
    }

    /** Weekly reports dated within the period itself. */
    public List<WeeklyReport> weeklyInPeriod() {
        return weeklyReports.stream()
                            .filter(r -> r.getReportDate() != null && period.contains(r.getReportDate()))
                            .toList();
    }

    /** Watch rows dated within {@code p}. */
    public List<WearableDaily> wearableIn(HealthPeriod p) {
        return wearable.stream()
                       .filter(w -> p.contains(w.getDate()))
                       .toList();
    }
}
