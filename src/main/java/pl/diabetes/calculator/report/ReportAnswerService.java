package pl.diabetes.calculator.report;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.health.HealthPeriod;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * The user's answers to the "Pytania do Ciebie" of the latest weekly report and of the latest monthly health report.
 * They are stored with that report and given to the agent in the next report of the same kind (weekly: first
 * message; monthly: first message too), paired with the questions.
 */
@Service
@RequiredArgsConstructor
public class ReportAnswerService {

    static final int MAX_ANSWER_LENGTH = 1000;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final WeeklyReportRepository repository;
    private final MonthlyHealthReportRepository monthlyRepository;

    public record QuestionAnswer(String question, String answer) {
    }

    /** Questions of one report: {@code title} e.g. "Raport tygodniowy z 2026-12-06" or "Przegląd zdrowia: listopad 2026". */
    public record Block(UUID reportId, String title, List<QuestionAnswer> items) {
    }

    /**
     * The weekly report's questions at the top level (reportId, reportDate, items; empty without a weekly report) and
     * the monthly report's in {@code monthly} (null without one).
     */
    public record Questions(UUID reportId, LocalDate reportDate, List<QuestionAnswer> items, Block monthly) {
    }

    /** Questions of the latest weekly and monthly report with the AI part, with the answers given so far. */
    public Optional<Questions> latestQuestions() {
        Optional<WeeklyReport> weekly = repository.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT);
        Block monthly = monthlyRepository == null ? null : monthlyRepository.findFirstByStatusOrderByCreatedAtDesc(
                                                                                    WeeklyReport.Status.SENT)
                                                                            .map(ReportAnswerService::block)
                                                                            .filter(b -> !b.items()
                                                                                           .isEmpty())
                                                                            .orElse(null);
        if (weekly.isEmpty() && monthly == null) {
            return Optional.empty();
        }
        return Optional.of(new Questions(weekly.map(WeeklyReport::getId)
                                               .orElse(null), weekly.map(WeeklyReport::getReportDate)
                                                                    .orElse(null), weekly.map(
                ReportAnswerService::withAnswers).orElse(List.of()), monthly));
    }

    /**
     * Replaces the answers of a weekly or monthly report (found by id). Questions not in the report and blank answers
     * are ignored.
     */
    public Block saveAnswers(UUID reportId, List<QuestionAnswer> answers) {
        Optional<WeeklyReport> weekly = repository.findById(reportId)
                                                  .filter(r -> r.getStatus() == WeeklyReport.Status.SENT);
        if (weekly.isPresent()) {
            WeeklyReport report = weekly.get();
            String stored = stored(questions(report.getAnalysisJson()), answers);
            report.setAnswersJson(stored);
            report.setAnsweredAt(stored == null ? null : Instant.now());
            repository.save(report);
            return block(report);
        }
        MonthlyHealthReport report = (monthlyRepository == null ? Optional.<MonthlyHealthReport>empty()
                : monthlyRepository.findById(reportId))
                .filter(r -> r.getStatus() == WeeklyReport.Status.SENT)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Nie ma takiego raportu"));
        String stored = stored(questions(report.getAnalysisJson()), answers);
        report.setAnswersJson(stored);
        report.setAnsweredAt(stored == null ? null : Instant.now());
        monthlyRepository.save(report);
        return block(report);
    }

    /** The answers to keep as JSON (question order, trimmed, cut), or null when none. */
    private static String stored(List<String> questions, List<QuestionAnswer> answers) {
        Map<String, String> byQuestion = new LinkedHashMap<>();
        for (QuestionAnswer a : answers == null ? List.<QuestionAnswer>of() : answers) {
            if (a != null && a.question() != null && questions.contains(a.question()) && a.answer() != null
                    && !a.answer()
                         .isBlank()) {
                String text = a.answer()
                               .trim();
                byQuestion.put(a.question(), text.length() > MAX_ANSWER_LENGTH ? text.substring(0, MAX_ANSWER_LENGTH)
                        : text);
            }
        }
        List<QuestionAnswer> kept = questions.stream()
                                             .filter(byQuestion::containsKey)
                                             .map(q -> new QuestionAnswer(q, byQuestion.get(q)))
                                             .toList();
        try {
            return kept.isEmpty() ? null : MAPPER.writeValueAsString(kept);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static Block block(WeeklyReport r) {
        return new Block(r.getId(), "Raport tygodniowy z " + r.getReportDate(), withAnswers(r));
    }

    private static Block block(MonthlyHealthReport r) {
        return new Block(r.getId(), "Przegląd zdrowia: " + new HealthPeriod(r.getPeriodFrom(), r.getPeriodTo()).label(),
                         withAnswers(r));
    }

    public static List<QuestionAnswer> withAnswers(MonthlyHealthReport report) {
        return withAnswers(report.getAnalysisJson(), report.getAnswersJson());
    }

    /** Every question of the report with its answer, or null when not answered. */
    public static List<QuestionAnswer> withAnswers(WeeklyReport report) {
        return withAnswers(report.getAnalysisJson(), report.getAnswersJson());
    }

    private static List<QuestionAnswer> withAnswers(String analysisJson, String answersJson) {
        Map<String, String> answers = new LinkedHashMap<>();
        answers(answersJson).forEach(a -> answers.put(a.question(), a.answer()));
        List<QuestionAnswer> result = new ArrayList<>();
        for (String q : questions(analysisJson)) {
            result.add(new QuestionAnswer(q, answers.get(q)));
        }
        return result;
    }

    static List<String> questions(String analysisJson) {
        if (analysisJson == null) {
            return List.of();
        }
        try {
            JsonNode node = MAPPER.readTree(analysisJson)
                                  .path("questionsForUser");
            List<String> result = new ArrayList<>();
            node.forEach(q -> {
                if (q.isTextual() && !q.asText()
                                       .isBlank()) {
                    result.add(q.asText());
                }
            });
            return result;
        } catch (Exception e) {
            return List.of();
        }
    }

    static List<QuestionAnswer> answers(String answersJson) {
        if (answersJson == null) {
            return List.of();
        }
        try {
            return MAPPER.readValue(answersJson, new TypeReference<>() {
            });
        } catch (Exception e) {
            return List.of();
        }
    }
}
