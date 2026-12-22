package pl.diabetes.calculator.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.report.MonthlyHealthReportService;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.health.HealthPeriod;

/**
 * Sends the monthly health report for the previous calendar month on the first Sunday of the month at 19:00 (Polish
 * time), an hour after the weekly report. Spring cron needs both day fields to match, so "1-7 * SUN" is the first
 * Sunday. About $0.3-1 per report.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class MonthlyHealthReportScheduler {

    private final MonthlyHealthReportService service;
    private final ReportProperties properties;

    @Scheduled(cron = "0 0 19 1-7 * SUN", zone = "Europe/Warsaw")
    public void sendMonthlyReport() {
        if (!properties.isMonthlyEnabled()) {
            log.info("Raport miesięczny wyłączony (report.monthly-enabled=false)");
            return;
        }
        service.generateAndSend(HealthPeriod.previousMonth(service.today()));
    }
}
