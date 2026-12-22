package pl.diabetes.calculator.scheduler;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.WeeklyReportService;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Sends the weekly glucose report every Sunday at 18:00 (Polish time). Runs without asking: the AI cost is about
 * $0.3-1 per report.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class WeeklyReportScheduler {

    private final WeeklyReportService service;
    private final ReportProperties properties;

    @Scheduled(cron = "0 0 18 * * SUN", zone = "Europe/Warsaw")
    public void sendWeeklyReport() {
        if (!properties.isEnabled()) {
            log.info("Raport tygodniowy wyłączony (report.enabled=false)");
            return;
        }
        service.generateAndSend(Instant.now()
                                       .truncatedTo(ChronoUnit.MINUTES));
    }
}
