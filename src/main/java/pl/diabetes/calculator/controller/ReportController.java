package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.report.MonthlyHealthReportService;
import pl.diabetes.calculator.report.ReportAnswerService;
import pl.diabetes.calculator.report.WeeklyReportService;
import pl.diabetes.calculator.report.health.HealthPeriod;

import java.time.Instant;
import java.time.YearMonth;
import java.util.List;
import java.util.UUID;

/**
 * Weekly report: free preview (statistics and chart, no AI, no mail), manual run, and the user's answers to the
 * report's questions. Monthly health report: free preview and manual run, for a calendar month ({@code month=2026-11})
 * or, without it, the last 30 days.
 */
@RestController
@RequestMapping("/report")
@RequiredArgsConstructor
public class ReportController {

    private final WeeklyReportService service;
    private final ReportAnswerService answers;
    private final MonthlyHealthReportService monthly;

    @GetMapping(value = "/weekly/preview", produces = MediaType.TEXT_HTML_VALUE + ";charset=UTF-8")
    public ResponseEntity<String> preview() {
        return ResponseEntity.ok(service.preview(Instant.now()));
    }

    /**
     * Manual run of the Sunday job (paid AI call and mail) for the last 7 days. Runs in the background because it takes
     * a few minutes. At most one report per day: a date already sent is refused.
     */
    @PostMapping("/weekly/send")
    public ResponseEntity<String> send() {
        return switch (service.startManualRun(Instant.now())) {
            case STARTED -> ResponseEntity.accepted()
                                          .body("Raport w przygotowaniu, mail przyjdzie za kilka minut.");
            case ALREADY_SENT -> ResponseEntity.status(HttpStatus.CONFLICT)
                                               .body("Raport za dzisiaj został już wysłany.");
            case RUNNING -> ResponseEntity.status(HttpStatus.CONFLICT)
                                          .body("Raport jest właśnie przygotowywany.");
            case MAIL_NOT_CONFIGURED -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                                                      .body("Wysyłka maila nie działa (brak REPORT_MAIL_TO / "
                                                                    + "REPORT_MAIL_USERNAME albo serwer poczty odrzucił "
                                                                    + "logowanie). Raport nie został uruchomiony, "
                                                                    + "szczegóły w logu.");
        };
    }

    @GetMapping(value = "/monthly/preview", produces = MediaType.TEXT_HTML_VALUE + ";charset=UTF-8")
    public ResponseEntity<String> monthlyPreview(@RequestParam(required = false) YearMonth month) {
        return ResponseEntity.ok(monthly.preview(period(month)));
    }

    /**
     * Manual monthly report (paid AI call and mail) in the background; refused when the period is already sent with
     * the AI part (a period sent without it can be repeated).
     */
    @PostMapping("/monthly/send")
    public ResponseEntity<String> monthlySend(@RequestParam(required = false) YearMonth month) {
        HealthPeriod period = period(month);
        return switch (monthly.startManualRun(period)) {
            case STARTED -> ResponseEntity.accepted()
                                          .body("Przegląd zdrowia za " + period.label()
                                                        + " w przygotowaniu, mail przyjdzie za kilka minut.");
            case ALREADY_SENT -> ResponseEntity.status(HttpStatus.CONFLICT)
                                               .body("Przegląd zdrowia za " + period.label() + " został już wysłany.");
            case RUNNING -> ResponseEntity.status(HttpStatus.CONFLICT)
                                          .body("Przegląd zdrowia jest właśnie przygotowywany.");
            case MAIL_NOT_CONFIGURED -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                                                      .body("Wysyłka maila nie działa; raport nie został uruchomiony, "
                                                                    + "szczegóły w logu.");
        };
    }

    private HealthPeriod period(YearMonth month) {
        return month == null ? HealthPeriod.lastDays(monthly.today(), MonthlyHealthReportService.MANUAL_DAYS)
                : HealthPeriod.month(month);
    }

    /**
     * Questions of the latest weekly report (top level) and monthly report ({@code monthly}) with the answers given so
     * far; 204 when there is neither.
     */
    @GetMapping("/questions")
    public ResponseEntity<ReportAnswerService.Questions> questions() {
        return answers.latestQuestions()
                      .map(ResponseEntity::ok)
                      .orElse(ResponseEntity.noContent()
                                            .build());
    }

    /** Saves the answers to a weekly or monthly report's questions (replaces earlier ones). */
    @PostMapping("/{reportId}/answers")
    public ResponseEntity<ReportAnswerService.Block> saveAnswers(@PathVariable UUID reportId,
                                                                     @RequestBody List<ReportAnswerService.QuestionAnswer> body) {
        return ResponseEntity.ok(answers.saveAnswers(reportId, body));
    }
}
