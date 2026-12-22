package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.report.agent.AiAnalysis;
import pl.diabetes.calculator.report.agent.ReportAgent;
import pl.diabetes.calculator.report.agent.ReportTools;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.data.ReportDataLoader;
import pl.diabetes.calculator.report.metrics.ReportAnalysis;
import pl.diabetes.calculator.report.metrics.ReportAnalyzer;
import pl.diabetes.calculator.repository.WeeklyReportRepository;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class WeeklyReportServiceTest {

    private static final LocalDate LAST = LocalDate.of(2026, 11, 29);

    private final ReportFixture fixture = new ReportFixture(LAST, 14).glucose(t -> 100 + (int) (t / 300_000 % 12) * 10);
    private final ReportProperties properties = new ReportProperties();
    private final ReportDataLoader loader = mock(ReportDataLoader.class);
    private final ReportMailSender mail = mock(ReportMailSender.class);
    private final WeeklyReportRepository repository = mock(WeeklyReportRepository.class);
    private final ReportAgent agent = mock(ReportAgent.class);
    private final MonthlyHealthReportRepository monthly = mock(MonthlyHealthReportRepository.class);
    private final pl.diabetes.calculator.repository.SupplementRepository supplements = mock(
            pl.diabetes.calculator.repository.SupplementRepository.class);
    private final WeeklyReportService service = new WeeklyReportService(loader, new ReportAnalyzer(properties), mail,
                                                                        repository, monthly, supplements, properties,
                                                                        p -> agent);

    WeeklyReportServiceTest() {
        when(mail.deliveryProblem()).thenReturn(null);
        ReportData data = fixture.build();
        when(loader.load(any())).thenReturn(data);
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    private static AiAnalysis ai() {
        return new AiAnalysis("Podsumowanie <tygodnia>",
                              new AiAnalysis.WeeklyChange("baza", "AAPS profil, 03:00-06:00", "0,8 → 0,9 U/h",
                                                          "brzask +45 mg/dl w 6 z 7 nocy",
                                                          "mediana wzrostu 3:00→7:00 poniżej 20 mg/dl"),
                              List.of(new AiAnalysis.Action("Kiedy jesz pizzę, podaj bolus 20 min wcześniej",
                                                            "3 z 4 pizz powyżej 250")),
                              List.of(new AiAnalysis.Progress("Baza 3-6 +10%", "zalecona 29.11", "brzask niższy",
                                                              "lepiej")),
                              List.of("obserwacja"),
                              List.of(new AiAnalysis.SettingsRecommendation("baza", "03:00-06:00", "+10%",
                                                                            "pętla podnosi bazę", "średnia")),
                              List.of(new AiAnalysis.MealFinding("drożdżówka", "za mało WW", "dodaj 30%")),
                              List.of("późne kolacje"), List.of(), List.of(), List.of("więcej błonnika"), List.of(),
                              List.of(new AiAnalysis.DataGap("ciśnienie", "ryzyko", "POST /health-record")),
                              List.of("Czy była choroba?"),
                              List.of(new AiAnalysis.CheckToRecord("WAIST", "stłuszczenie wątroby")), "");
    }

    @Test
    void sendsReportWithAiAndStoresIt() throws Exception {
        when(agent.run(anyString(), any(), any(ReportTools.class))).thenReturn(
                new ReportAgent.Result(ai(), "{\"summary\":\"x\"}", 0.42, 3, 4));
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);

        WeeklyReport report = service.generateAndSend(fixture.end);

        verify(mail).send(anyString(), html.capture(), any());
        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.SENT);
        assertThat(report.getReportDate()).isEqualTo(LAST.plusDays(1));
        assertThat(report.getCostUsd()).isEqualTo(0.42);
        assertThat(report.getAnalysisJson()).isEqualTo("{\"summary\":\"x\"}");
        assertThat(report.getMetricsJson()).isNotBlank();
        assertThat(html.getValue()).contains("cid:" + ReportMailSender.CHART_CID)
                                   .contains("Podsumowanie &lt;tygodnia&gt;")
                                   .doesNotContain("Podsumowanie <tygodnia>")
                                   .contains("drożdżówka")
                                   .contains("Co zrobić w tym tygodniu")
                                   .contains("Kiedy jesz pizzę, podaj bolus 20 min wcześniej")
                                   .contains("⬆️ lepiej")
                                   .contains("Czy była choroba?")
                                   .contains("Pytania z raportu")
                                   .contains("$0.420")
                                   .contains("→ ")
                                   .contains("Zmiana w ustawieniach na ten tydzień")
                                   .contains("baza: 0,8 → 0,9 U/h")
                                   .contains("Jak sprawdzimy: mediana wzrostu 3:00→7:00 poniżej 20 mg/dl");
        assertThat(html.getValue()
                       .indexOf("Zmiana w ustawieniach na ten tydzień")).isLessThan(html.getValue()
                                                                                         .indexOf("Podsumowanie"));
    }

    @Test
    void agentFailureStillSendsStatisticsOnly() throws Exception {
        when(agent.run(anyString(), any(), any(ReportTools.class))).thenThrow(new RuntimeException("API 529"));
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);

        WeeklyReport report = service.generateAndSend(fixture.end);

        verify(mail).send(anyString(), html.capture(), any());
        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.SENT_WITHOUT_AI);
        assertThat(report.getError()).isEqualTo("API 529");
        assertThat(html.getValue()).contains("API 529")
                                   .contains("TIR");
    }

    @Test
    void mailFailureMarksReportFailed() throws Exception {
        when(agent.run(anyString(), any(), any(ReportTools.class))).thenReturn(
                new ReportAgent.Result(ai(), "{}", 0.1, 1, 0));
        org.mockito.Mockito.doThrow(new IllegalStateException("SMTP"))
                           .when(mail)
                           .send(anyString(), anyString(), any());

        WeeklyReport report = service.generateAndSend(fixture.end);

        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.FAILED);
        assertThat(report.getError()).isEqualTo("SMTP");
    }

    @Test
    void missingMailConfigurationStopsBeforePaidAiCall() throws Exception {
        when(mail.deliveryProblem()).thenReturn("report.mail-to (REPORT_MAIL_TO) nie jest ustawiony");

        assertThat(service.startManualRun(fixture.end)).isEqualTo(
                WeeklyReportService.ManualRun.MAIL_NOT_CONFIGURED);
        WeeklyReport report = service.generateAndSend(fixture.end);

        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.FAILED);
        assertThat(report.getError()).contains("REPORT_MAIL_TO");
        verify(agent, never()).run(anyString(), any(), any());
    }

    @Test
    void alreadySentDateIsSkipped() throws Exception {
        when(repository.existsByReportDateAndStatusIn(eq(LAST.plusDays(1)), any())).thenReturn(true);

        assertThat(service.generateAndSend(fixture.end)).isNull();

        verify(mail, never()).send(anyString(), anyString(), any());
        verify(agent, never()).run(anyString(), any(), any());
    }

    @Test
    void manualRunSendsInBackgroundAndRefusesSentDate() throws Exception {
        when(agent.run(anyString(), any(), any(ReportTools.class))).thenReturn(
                new ReportAgent.Result(ai(), "{}", 0.1, 1, 0));

        assertThat(service.startManualRun(fixture.end)).isEqualTo(WeeklyReportService.ManualRun.STARTED);

        verify(mail, org.mockito.Mockito.timeout(10_000)).send(anyString(), anyString(), any());
        when(repository.existsByReportDateAndStatusIn(eq(LAST.plusDays(1)), any())).thenReturn(true);
        assertThat(service.startManualRun(fixture.end)).isEqualTo(WeeklyReportService.ManualRun.ALREADY_SENT);
    }

    @Test
    void secondRunWhileFirstIsInProgressIsSkipped() throws Exception {
        java.util.concurrent.CountDownLatch agentStarted = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
        when(agent.run(anyString(), any(), any(ReportTools.class))).thenAnswer(i -> {
            agentStarted.countDown();
            release.await();
            return new ReportAgent.Result(ai(), "{}", 0.1, 1, 0);
        });

        assertThat(service.startManualRun(fixture.end)).isEqualTo(WeeklyReportService.ManualRun.STARTED);
        assertThat(agentStarted.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();

        assertThat(service.startManualRun(fixture.end)).isEqualTo(WeeklyReportService.ManualRun.RUNNING);
        assertThat(service.generateAndSend(fixture.end)).isNull();
        release.countDown();
        verify(mail, org.mockito.Mockito.timeout(10_000)
                                        .times(1)).send(anyString(), anyString(), any());
    }

    @Test
    void previewHasAllSectionsAndInlineChart() {
        String html = service.preview(fixture.end);

        assertThat(html).contains("data:image/png;base64,")
                        .contains("podgląd bez AI")
                        .contains("Ustawienia")
                        .contains("Posiłki")
                        .contains("Ryzyko");
        verify(mail, never()).send(anyString(), anyString(), any());
    }

    @Test
    void firstMessageLinksTheCalculatorSourceCode() throws Exception {
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());

        assertThat(service.firstMessage(analysis, List.of(), List.of()))
                .contains("<kalkulator>")
                .contains("https://raw.githubusercontent.com/Piotrek9945/diabetes-calculator/master/"
                          + "src/main/java/pl/diabetes/calculator/bolus/BolusCalculator.java");

        properties.setCalculatorSourceUrl("");
        assertThat(service.firstMessage(analysis, List.of(), List.of())).doesNotContain("<kalkulator>");
    }

    @Test
    void firstMessagePairsPreviousQuestionsWithAnswers() throws Exception {
        WeeklyReport previous = new WeeklyReport();
        previous.setStatus(WeeklyReport.Status.SENT);
        previous.setReportDate(LAST);
        previous.setAnalysisJson("{\"questionsForUser\":[\"Czy był alkohol?\",\"Co robiłeś przed 13?\"]}");
        previous.setAnswersJson("[{\"question\":\"Czy był alkohol?\",\"answer\":\"tak, 2 piwa\"}]");
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());

        String message = service.firstMessage(analysis, List.of(previous), List.of());

        assertThat(message).contains("<odpowiedzi>\nPytania z raportu 2026-11-29")
                           .contains("\"question\":\"Czy był alkohol?\",\"answer\":\"tak, 2 piwa\"")
                           .contains("\"question\":\"Co robiłeś przed 13?\",\"answer\":null");
        assertThat(service.firstMessage(analysis, List.of(), List.of())).doesNotContain("Pytania z poprzedniego")
                                                             .doesNotContain("Ostatni raport miesięczny");
    }

    @Test
    void firstMessageReusesTheAssessmentOfTheSameAapsReleaseInsteadOfFetchingItAgain() throws Exception {
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());
        AapsReleaseChecker.Update update = new AapsReleaseChecker.Update("4.0.0", "4.0.1", null);
        WeeklyReport earlier = new WeeklyReport();
        earlier.setStatus(WeeklyReport.Status.SENT);
        earlier.setReportDate(LAST);
        earlier.setFirstMessage(service.firstMessage(analysis, List.of(), List.of(), update));
        earlier.setAnalysisJson("{\"aapsUpdate\":\"Warto zaktualizować, poprawki Combo.\"}");

        assertThat(service.firstMessage(analysis, List.of(earlier), List.of(), update))
                .contains("\"ocenaZPoprzedniegoRaportu\":{\"data\":\"2026-11-29\",\"tekst\":\"Warto zaktualizować, "
                                  + "poprawki Combo.\"}");
        // a newer release needs a fresh look
        assertThat(service.firstMessage(analysis, List.of(earlier), List.of(),
                                        new AapsReleaseChecker.Update("4.0.0", "4.1.0", null)))
                .contains("\"wersja\":\"4.1.0\"")
                .doesNotContain("ocenaZPoprzedniegoRaportu");
    }

    @Test
    void firstMessageCarriesTheLatestMonthlyReport() throws Exception {
        MonthlyHealthReport m = new MonthlyHealthReport();
        m.setPeriodFrom(LocalDate.of(2026, 11, 1));
        m.setPeriodTo(LocalDate.of(2026, 11, 30));
        m.setAnalysisJson("{\"summary\":\"Dobry miesiąc\",\"actions\":[{\"action\":\"Spacer po obiedzie\","
                                  + "\"why\":\"x\"}],\"lessons\":[{\"title\":\"Sen a insulina\"}],"
                                  + "\"doctorTopics\":[\"ciśnienie\"]}");
        when(monthly.findAllByStatusInOrderByCreatedAtDesc(any(), any())).thenReturn(List.of(m));
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());

        assertThat(service.firstMessage(analysis, List.of(), List.of())).contains(
                                                                     "<raport_miesieczny>\nPrzegląd zdrowia 2026-11-01 – 2026-11-30")
                                                             .contains("Spacer po obiedzie")
                                                             .contains("\"lekcje\":[\"Sen a insulina\"]")
                                                             .contains("ciśnienie");
    }

    @Test
    void firstMessageTellsWhenEachTestWasLastDoneAndWhenTheNextLabVisitIs() throws Exception {
        pl.diabetes.calculator.model.entity.HealthRecord a1c = new pl.diabetes.calculator.model.entity.HealthRecord();
        a1c.setType(pl.diabetes.calculator.model.entity.HealthRecordType.HBA1C);
        a1c.setValue(6.8);
        a1c.setDate(LAST.minusMonths(3));
        fixture.records.add(a1c);
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());

        String message = service.firstMessage(analysis, List.of(), List.of());

        assertThat(message).contains("\"type\":\"HBA1C\"")
                           .contains("\"date\":\"2026-08-29\"")
                           .contains("\"dueDate\":\"2027-02-28\"")
                           .contains("\"status\":\"aktualne\"")
                           .contains("HbA1c (ostatnio 2026-08-29, następne 2027-02-28)")
                           .contains("\"labVisit\":{\"lastVisit\":\"2026-08-29\"");
    }

    @Test
    void subjectShowsPeriodAndTir() {
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());

        assertThat(ReportHtmlRenderer.subject(analysis)).startsWith("Raport glikemii")
                                                        .contains("TIR");
    }

    @Test
    void historyKeepsTheNewestRunOfEachDate() {
        WeeklyReport rerun = new WeeklyReport();
        rerun.setReportDate(LocalDate.of(2026, 12, 7));
        WeeklyReport first = new WeeklyReport();
        first.setReportDate(LocalDate.of(2026, 12, 7));
        WeeklyReport older = new WeeklyReport();
        older.setReportDate(LocalDate.of(2026, 11, 30));

        assertThat(WeeklyReportService.history(List.of(rerun, first, older))).containsExactly(rerun, older);
    }

    @Test
    void firstMessageListsTheMedicinesTakenNowFromTheSupplementTile() throws Exception {
        var ebivol = new pl.diabetes.calculator.model.entity.Supplement();
        ebivol.setKind(pl.diabetes.calculator.model.entity.Supplement.MEDICATION);
        ebivol.setName("Ebivol 5mg");
        ebivol.setDose(0.5);
        ebivol.setUnit("tabl.");
        ebivol.setRoutine("1x dziennie koło 22:00");
        ebivol.setSince(LocalDate.of(2022, 1, 1));
        var stopped = new pl.diabetes.calculator.model.entity.Supplement();
        stopped.setKind(pl.diabetes.calculator.model.entity.Supplement.SUPPLEMENT);
        stopped.setName("Witamina D3");
        stopped.setUntil(LocalDate.of(2026, 12, 7));
        when(supplements.findAllByOrderBySinceDesc()).thenReturn(List.of(ebivol, stopped));
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());

        String message = service.firstMessage(analysis, List.of(), List.of());

        assertThat(message).contains("\"leki\":[\"Ebivol 5mg 0,5 tabl. – 1x dziennie koło 22:00 (od 2022-01-01)\"]")
                           .contains("\"suplementy\":\"" + PatientMedications.NONE + "\"");
    }

    @Test
    void firstMessageListsTheActiveAutomationsFromTheAutomationTile() throws Exception {
        var automations = mock(pl.diabetes.calculator.repository.AutomationRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "automationRepository", automations);
        var on = new pl.diabetes.calculator.model.entity.Automation();
        on.setName("Niska glikemia");
        on.setRule("gdy BG < 80 → cel 120");
        on.setSince(LocalDate.of(2026, 11, 1));
        var stopped = new pl.diabetes.calculator.model.entity.Automation();
        stopped.setName("Noc");
        stopped.setRule("po 23:00 → cel 110");
        stopped.setUntil(LocalDate.of(2026, 11, 30));
        when(automations.findAllByOrderBySinceDesc()).thenReturn(List.of(on, stopped));
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(fixture.build());

        String message = service.firstMessage(analysis, List.of(), List.of());

        assertThat(message).contains("\"automatyzacje\":[\"Niska glikemia – gdy BG < 80 → cel 120 (od 2026-11-01)\"]")
                           .doesNotContain("Noc – ");
    }

    @Test
    void firstMessageCarriesTheWellbeingCheckin() throws Exception {
        ReportData data = fixture.build();
        ReportAnalysis analysis = new ReportAnalyzer(properties).analyze(data);
        var checkin = ReportFixture.checkin(LocalDate.of(2026, 11, 23), 3, 7);

        assertThat(service.firstMessage(analysis, List.of(), List.of(checkin))).contains("<samopoczucie>")
                                                                              .contains("2026-11-23 – 2026-11-29")
                                                                              .contains("\"stres\":7");
        assertThat(service.firstMessage(analysis, List.of(), List.of())).contains(
                "<samopoczucie>\n{\"status\":\"nie wypełniono\"}");
    }
}
