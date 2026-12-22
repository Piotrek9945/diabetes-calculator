package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.controller.HealthRecordController;
import pl.diabetes.calculator.controller.ReportController;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.report.ReportAnswerService.QuestionAnswer;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ReportAnswerServiceTest {

    private static final String Q1 = "Czy kalkulator bolusa ma 100%?";
    private static final String Q2 = "Czy 2.12 był alkohol?";

    private final WeeklyReportRepository repository = mock(WeeklyReportRepository.class);
    private final MonthlyHealthReportRepository monthlyRepository = mock(MonthlyHealthReportRepository.class);
    private final ReportAnswerService service = new ReportAnswerService(repository, monthlyRepository);
    private final WeeklyReport report = new WeeklyReport();
    private final MonthlyHealthReport monthly = new MonthlyHealthReport();

    ReportAnswerServiceTest() {
        report.setId(UUID.randomUUID());
        report.setReportDate(LocalDate.of(2026, 12, 4));
        report.setStatus(WeeklyReport.Status.SENT);
        report.setAnalysisJson("{\"summary\":\"x\",\"questionsForUser\":[\"" + Q1 + "\",\"" + Q2 + "\"]}");
        when(repository.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(
                Optional.of(report));
        when(repository.findById(report.getId())).thenReturn(Optional.of(report));
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        monthly.setId(UUID.randomUUID());
        monthly.setPeriodFrom(LocalDate.of(2026, 11, 1));
        monthly.setPeriodTo(LocalDate.of(2026, 11, 30));
        monthly.setStatus(WeeklyReport.Status.SENT);
        monthly.setAnalysisJson("{\"questionsForUser\":[\"Czy byłeś chory?\"]}");
        when(monthlyRepository.findById(monthly.getId())).thenReturn(Optional.of(monthly));
        when(monthlyRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void monthlyQuestionsAreListedAndSavedWithTheMonthlyReport() {
        when(monthlyRepository.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(
                Optional.of(monthly));

        ReportAnswerService.Block saved = service.saveAnswers(monthly.getId(),
                                                              List.of(new QuestionAnswer("Czy byłeś chory?", "nie")));

        assertThat(saved.title()).isEqualTo("Przegląd zdrowia: listopad 2026");
        assertThat(monthly.getAnswersJson()).contains("nie");
        assertThat(monthly.getAnsweredAt()).isNotNull();
        verify(repository, never()).save(any());
        ReportAnswerService.Questions q = service.latestQuestions()
                                                 .orElseThrow();
        assertThat(q.items()).hasSize(2);
        assertThat(q.monthly()
                    .items()).containsExactly(new QuestionAnswer("Czy byłeś chory?", "nie"));
    }

    @Test
    void onlyAMonthlyReportStillGivesQuestions() {
        when(repository.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(Optional.empty());
        when(monthlyRepository.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(
                Optional.of(monthly));

        ReportAnswerService.Questions q = service.latestQuestions()
                                                 .orElseThrow();

        assertThat(q.reportId()).isNull();
        assertThat(q.items()).isEmpty();
        assertThat(q.monthly()
                    .reportId()).isEqualTo(monthly.getId());
    }

    @Test
    void savesOnlyAnswersToTheReportsQuestionsInQuestionOrder() {
        service.saveAnswers(report.getId(), List.of(new QuestionAnswer(Q2, "  nie  "),
                                                    new QuestionAnswer("wymyślone pytanie", "x"),
                                                    new QuestionAnswer(Q1, "tak, 100%")));

        assertThat(ReportAnswerService.withAnswers(report)).containsExactly(new QuestionAnswer(Q1, "tak, 100%"),
                                                                            new QuestionAnswer(Q2, "nie"));
        assertThat(report.getAnsweredAt()).isNotNull();
    }

    @Test
    void blankAnswersClearAndUnansweredQuestionsStayNull() {
        service.saveAnswers(report.getId(), List.of(new QuestionAnswer(Q1, "tak")));
        service.saveAnswers(report.getId(), List.of(new QuestionAnswer(Q1, " ")));

        assertThat(report.getAnswersJson()).isNull();
        assertThat(service.latestQuestions()
                          .orElseThrow()
                          .items()).extracting(QuestionAnswer::answer)
                                   .containsExactly(null, null);
    }

    @Test
    void longAnswerIsCut() {
        service.saveAnswers(report.getId(), List.of(new QuestionAnswer(Q1, "a".repeat(5000))));

        assertThat(ReportAnswerService.withAnswers(report)
                                      .get(0)
                                      .answer()).hasSize(ReportAnswerService.MAX_ANSWER_LENGTH);
    }

    @Test
    void endpointsReadAndSaveAnswers() throws Exception {
        HealthRecordRepository records = mock(HealthRecordRepository.class);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new ReportController(mock(WeeklyReportService.class), service, mock(MonthlyHealthReportService.class)),
                new HealthRecordController(records, mock(HealthRecordTypeService.class))).build();

        mvc.perform(get("/report/questions"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.items[0].question").value(Q1))
           .andExpect(jsonPath("$.items[0].answer").doesNotExist());
        mvc.perform(post("/report/" + report.getId() + "/answers").contentType(MediaType.APPLICATION_JSON)
                                                                  .content("[{\"question\":\"" + Q1
                                                                                   + "\",\"answer\":\"tak\"}]"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.items[0].answer").value("tak"));
        mvc.perform(post("/report/" + UUID.randomUUID() + "/answers").contentType(MediaType.APPLICATION_JSON)
                                                                     .content("[]"))
           .andExpect(status().isNotFound());
        mvc.perform(post("/health-record").contentType(MediaType.APPLICATION_JSON)
                                          .content("{\"type\":\"HBA1C\",\"value\":6.8,\"date\":\"2026-11-20\"}"))
           .andExpect(status().isCreated());
        verify(records).save(any());
    }

    @Test
    void healthRecordsAreListedAndDeleted() throws Exception {
        HealthRecordRepository records = mock(HealthRecordRepository.class);
        pl.diabetes.calculator.model.entity.HealthRecord a1c = new pl.diabetes.calculator.model.entity.HealthRecord();
        a1c.setId(UUID.randomUUID());
        a1c.setType(pl.diabetes.calculator.model.entity.HealthRecordType.HBA1C);
        a1c.setValue(6.8);
        a1c.setUnit("%");
        a1c.setDate(LocalDate.of(2026, 11, 20));
        when(records.findAllByOrderByDateDesc()).thenReturn(List.of(a1c));
        when(records.existsById(a1c.getId())).thenReturn(true);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new HealthRecordController(records, mock(HealthRecordTypeService.class))).build();

        mvc.perform(get("/health-record"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$[0].label").value("HbA1c"))
           .andExpect(jsonPath("$[0].value").value(6.8))
           .andExpect(jsonPath("$[0].date").value("2026-11-20"));
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                   "/health-record/" + a1c.getId()))
           .andExpect(status().isNoContent());
        verify(records).deleteById(a1c.getId());
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
                   "/health-record/" + UUID.randomUUID()))
           .andExpect(status().isNotFound());
    }

    @Test
    void noReportGivesNoContent() throws Exception {
        when(repository.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)).thenReturn(Optional.empty());
        MockMvc mvc = MockMvcBuilders.standaloneSetup(
                new ReportController(mock(WeeklyReportService.class), service, mock(MonthlyHealthReportService.class))).build();

        mvc.perform(get("/report/questions")).andExpect(status().isNoContent());
    }
}
