package pl.diabetes.calculator.report.health;

import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.HealthRecordTypeService;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.data.ReportDataLoader;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.repository.SupplementDecisionRepository;
import pl.diabetes.calculator.repository.SupplementRepository;
import pl.diabetes.calculator.repository.WearableDailyRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Loads the monthly report's inputs: the weekly report's data up to the period end (glucose, meals, loop), 180 days of
 * watch data for the personal baselines, lab results, the weekly reports of the last 12 weeks (configurable),
 * earlier monthly reports, and the supplements with the decisions on earlier recommendations.
 */
@Component
@RequiredArgsConstructor
public class HealthDataLoader {

    public static final int BASELINE_DAYS = 180;
    static final List<WeeklyReport.Status> SENT = List.of(WeeklyReport.Status.SENT,
                                                          WeeklyReport.Status.SENT_WITHOUT_AI);

    private final ReportDataLoader reportLoader;
    private final WearableDailyRepository wearableRepository;
    private final HealthRecordRepository healthRecordRepository;
    private final WeeklyReportRepository weeklyRepository;
    private final MonthlyHealthReportRepository monthlyRepository;
    private final HealthRecordTypeService typeService;
    private final SupplementRepository supplementRepository;
    private final SupplementDecisionRepository decisionRepository;
    private final ReportProperties properties;

    /** First date of the weekly reports read: the period start or N weeks before its end, whichever is earlier. */
    LocalDate weeklyFrom(HealthPeriod period) {
        LocalDate weeks = period.to()
                                .minusWeeks(properties.getMonthly()
                                                      .getWeeklyHistoryWeeks())
                                .plusDays(1);
        return weeks.isBefore(period.from()) ? weeks : period.from();
    }

    /**
     * Earlier monthly reports only: each ends before {@code period} starts (a manual 30-day run overlaps the calendar
     * month and must not read itself as history), one per period (the newest run), newest period first.
     */
    static List<MonthlyHealthReport> previousMonthly(List<MonthlyHealthReport> sent, HealthPeriod period, int limit) {
        Set<String> periods = new HashSet<>();
        return sent.stream()
                   .filter(r -> r.getPeriodTo() != null && r.getPeriodTo()
                                                            .isBefore(period.from()))
                   .filter(r -> periods.add(r.getPeriodFrom() + "/" + r.getPeriodTo()))
                   .sorted(Comparator.comparing(MonthlyHealthReport::getPeriodTo)
                                     .reversed())
                   .limit(limit)
                   .toList();
    }

    int loopDays(HealthPeriod period) {
        return Math.max(properties.getLoopDays(), period.days() + 3);
    }

    public HealthData load(HealthPeriod period, LocalDate today) {
        var zone = properties.zoneId();
        // loop states for the whole period (+3 days for the day-after columns), at least report.loop-days
        ReportData report = reportLoader.load(period.end(zone), loopDays(period));
        return new HealthData(period, today, report,
                              wearableRepository.findAllByDateBetweenOrderByDateAsc(
                                      period.to()
                                            .minusDays(BASELINE_DAYS), period.to()),
                              healthRecordRepository.findAll(),
                              weeklyRepository.findAllByReportDateBetweenAndStatusInOrderByReportDateAsc(
                                      weeklyFrom(period), period.to(), SENT),
                              previousMonthly(monthlyRepository.findAllByStatusInOrderByCreatedAtDesc(
                                      SENT, PageRequest.of(0, properties.getMonthly()
                                                                        .getPreviousMonthly() * 3)), period,
                                              properties.getMonthly()
                                                        .getPreviousMonthly()),
                              properties.getPatient(),
                              typeService.currentCodes(),
                              supplementRepository.findAllByOrderBySinceDesc(),
                              decisionRepository.findAllByOrderByDateDesc());
    }
}
