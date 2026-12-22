package pl.diabetes.calculator.report;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WearableDaily;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.agent.AgentLoop;
import pl.diabetes.calculator.report.health.HealthAnalysis;
import pl.diabetes.calculator.report.health.HealthData;
import pl.diabetes.calculator.report.health.HealthDataLoader;
import pl.diabetes.calculator.report.health.HealthPeriod;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.YearMonth;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MonthlyHealthReportServiceTest {

    private static final HealthPeriod NOVEMBER = HealthPeriod.month(YearMonth.of(2026, 11));

    private final ReportFixture fixture = new ReportFixture(LocalDate.of(2026, 11, 30), 60).glucose(t -> 130);
    private final ReportProperties properties = new ReportProperties();
    private final HealthDataLoader loader = mock(HealthDataLoader.class);
    private final ReportMailSender mail = mock(ReportMailSender.class);
    private final MonthlyHealthReportRepository repository = mock(MonthlyHealthReportRepository.class);
    @SuppressWarnings("unchecked")
    private final AgentLoop<HealthAnalysis> agent = mock(AgentLoop.class);
    private final MonthlyHealthReportService service = new MonthlyHealthReportService(loader, mail, repository,
                                                                                      properties, p -> agent);

    MonthlyHealthReportServiceTest() {
        when(mail.deliveryProblem()).thenReturn(null);
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
        WearableDaily w = new WearableDaily();
        w.setDate(LocalDate.of(2026, 11, 20));
        w.setSleepMinutes(400);
        w.setSleepStart(LocalTime.of(23, 50));
        WeeklyReport weekly = new WeeklyReport();
        weekly.setReportDate(LocalDate.of(2026, 11, 29));
        weekly.setStatus(WeeklyReport.Status.SENT);
        weekly.setAnalysisJson("{\"summary\":\"Tydzień <ok>\"}");
        when(loader.load(eq(NOVEMBER), any())).thenReturn(
                new HealthData(NOVEMBER, LocalDate.of(2026, 12, 6), fixture.build(), List.of(w), List.of(),
                               List.of(weekly), List.of(), properties.getPatient(), List.of("HBA1C")));
    }

    private static HealthAnalysis ai() {
        return new HealthAnalysis("Miesiąc <stabilny>",
                                  List.of(new HealthAnalysis.AreaComment("Sen", "Za krótko śpisz.",
                                                                         "Celuj w 7 h snu.")),
                                  List.of(new HealthAnalysis.Progress("Spacer po obiedzie", "zalecony 29.11",
                                                                      "5 z 7 dni", "lepiej")),
                                  List.of(new HealthAnalysis.Connection("Krótki sen → więcej insuliny",
                                                                        "8 vs 14 dni, +6 j.", "umiarkowane")),
                                  List.of(new HealthAnalysis.Lesson("Sen a insulina", "Śr. 6,3 h snu.",
                                                                    List.of("Akapit pierwszy.", "Akapit drugi."),
                                                                    List.of("Stała pora pobudki."))),
                                  List.of(new HealthAnalysis.Action("Kładź się przed 23:30", "zaśnięcie 23:50")),
                                  "Tygodniowe raporty zgodne.", List.of("ciśnienie"), List.of("Czy byłeś chory?"),
                                  List.of(new HealthAnalysis.DataGap("SpO2 w nocy", "ustawienia zegarka")));
    }

    @Test
    void sendsReportWithAiWithoutImageAndStoresIt() throws Exception {
        when(agent.run(anyString(), any())).thenReturn(new AgentLoop.Result<>(ai(), "{\"summary\":\"x\"}", 0.5, 4, 3));
        ArgumentCaptor<String> subject = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);
        ArgumentCaptor<String> first = ArgumentCaptor.forClass(String.class);

        MonthlyHealthReport report = service.generateAndSend(NOVEMBER);

        verify(mail).send(subject.capture(), html.capture(), isNull());
        verify(agent).run(first.capture(), any());
        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.SENT);
        assertThat(report.getPeriodFrom()).isEqualTo(LocalDate.of(2026, 11, 1));
        assertThat(report.getCostUsd()).isEqualTo(0.5);
        assertThat(report.getSummaryJson()).contains("\"scorecard\"");
        assertThat(subject.getValue()).startsWith("Przegląd zdrowia listopad 2026: ");
        assertThat(first.getValue()).contains("\"raportyTygodnioweWOkresie\":1")
                                    .contains("Tydzień <ok>");
        assertThat(html.getValue()).contains("Miesiąc &lt;stabilny&gt;")
                                   .doesNotContain("Miesiąc <stabilny>")
                                   .contains("Za krótko śpisz.")
                                   .contains("Celuj w 7 h snu.")
                                   .contains("⬆️ lepiej")
                                   .contains("Krótki sen → więcej insuliny")
                                   .contains("Lekcja miesiąca: Sen a insulina")
                                   .contains("Akapit drugi.")
                                   .contains("Stała pora pobudki.")
                                   .contains("Kładź się przed 23:30")
                                   .contains("Tydzień &lt;ok&gt;")
                                   .contains("Badania kontrolne")
                                   .contains("$0.500");
    }

    @Test
    void missingNutritionPartStillSendsTheAnalysisAndSaysWhyInThatSection() throws Exception {
        when(agent.run(anyString(), any())).thenReturn(
                new AgentLoop.Result<>(ai(), "{\"summary\":\"x\"}", 0.5, 4, 3, "błąd API: 400 <grammar>"));
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);

        MonthlyHealthReport report = service.generateAndSend(NOVEMBER);

        verify(mail).send(anyString(), html.capture(), isNull());
        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.SENT);
        assertThat(report.getError()).isEqualTo("błąd API: 400 <grammar>");
        assertThat(html.getValue()).contains("Miesiąc &lt;stabilny&gt;")
                                   .doesNotContain("Analiza AI niedostępna")
                                   .contains("Porady AI o odżywianiu i suplementach niedostępne: błąd API: 400 "
                                                     + "&lt;grammar&gt;");
    }

    @Test
    void aiFailureStillSendsTheNumbers() throws Exception {
        when(agent.run(anyString(), any())).thenThrow(new RuntimeException("timeout"));
        ArgumentCaptor<String> html = ArgumentCaptor.forClass(String.class);

        MonthlyHealthReport report = service.generateAndSend(NOVEMBER);

        verify(mail).send(anyString(), html.capture(), isNull());
        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.SENT_WITHOUT_AI);
        assertThat(html.getValue()).contains("Analiza AI niedostępna: timeout")
                                   .contains("Obszary")
                                   .contains("Zalecenia i wskazówki</th>")
                                   .contains("brak informacji – analiza AI niedostępna");
    }

    @Test
    void sentPeriodIsSkippedAndMailProblemStopsBeforeTheAiCall() throws Exception {
        when(repository.existsByPeriodFromAndPeriodToAndStatusIn(eq(NOVEMBER.from()), eq(NOVEMBER.to()), any()))
                .thenReturn(true);
        assertThat(service.generateAndSend(NOVEMBER)).isNull();
        assertThat(service.startManualRun(NOVEMBER)).isEqualTo(MonthlyHealthReportService.ManualRun.ALREADY_SENT);

        when(repository.existsByPeriodFromAndPeriodToAndStatusIn(any(), any(), any())).thenReturn(false);
        when(mail.deliveryProblem()).thenReturn("brak REPORT_MAIL_TO");
        MonthlyHealthReport report = service.generateAndSend(NOVEMBER);
        assertThat(report.getStatus()).isEqualTo(WeeklyReport.Status.FAILED);
        verify(agent, never()).run(anyString(), any());
    }

    @Test
    void toolsJoinWatchAndGlucosePerDayAndCompareDays() throws Exception {
        var tools = new pl.diabetes.calculator.report.health.HealthReportTools(loader.load(NOVEMBER, null));
        var json = new com.fasterxml.jackson.databind.ObjectMapper();

        String daily = tools.execute("get_daily_data", json.readTree("{\"days\":30}"));
        String compare = tools.execute("compare_days", json.readTree(
                "{\"metric\":\"senH\",\"op\":\"<\",\"threshold\":7,\"outcome\":\"tirPct\",\"lag_days\":0,\"days\":30}"));
        String factors = tools.execute("get_factor_effects", json.readTree("{\"scope\":\"historia\"}"));

        assertThat(daily).contains("\"data\":\"2026-11-20\",\"dzien\":\"pt\",\"senH\":6.7,\"zasniecieGodz\":23.8")
                         .contains("\"tirPct\":100.0");
        assertThat(compare).contains("\"dniZWarunkiem\":1")
                           .contains("za mało dni");
        assertThat(factors).contains("\"dni\":");
    }

    @Test
    void manualRunRepeatsAPeriodSentWithoutAiButTheScheduleDoesNot() {
        when(repository.existsByPeriodFromAndPeriodToAndStatusIn(any(), any(), any())).thenAnswer(
                i -> i.<java.util.Collection<?>>getArgument(2)
                      .contains(WeeklyReport.Status.SENT_WITHOUT_AI));
        when(agent.run(anyString(), any())).thenReturn(new AgentLoop.Result<>(ai(), "{}", 0.1, 1, 0));

        assertThat(service.generateAndSend(NOVEMBER)).isNull();
        assertThat(service.startManualRun(NOVEMBER)).isEqualTo(MonthlyHealthReportService.ManualRun.STARTED);
    }

    @Test
    void firstMessageCarriesAnswersToThePreviousMonthlyQuestions() throws Exception {
        MonthlyHealthReport previous = new MonthlyHealthReport();
        previous.setStatus(WeeklyReport.Status.SENT);
        previous.setPeriodFrom(LocalDate.of(2026, 10, 1));
        previous.setPeriodTo(LocalDate.of(2026, 10, 31));
        previous.setAnalysisJson("{\"questionsForUser\":[\"Czy byłeś chory?\",\"Ile pijesz kawy?\"]}");
        previous.setAnswersJson("[{\"question\":\"Czy byłeś chory?\",\"answer\":\"tak, grypa\"}]");
        HealthData base = loader.load(NOVEMBER, null);
        HealthData data = new HealthData(base.period(), base.today(), base.report(), base.wearable(), base.records(),
                                         base.weeklyReports(), List.of(previous), base.patient(),
                                         base.offeredChecks());

        String message = service.firstMessage(data, pl.diabetes.calculator.report.health.HealthAnalyzer.analyze(data));

        assertThat(message).contains("<odpowiedzi>\nPytania z raportu 2026-10-01 – 2026-10-31")
                           .contains("\"answer\":\"tak, grypa\"")
                           .contains("\"question\":\"Ile pijesz kawy?\",\"answer\":null")
                           .contains("<notatki>");
    }

    @Test
    void firstMessageCarriesTheActiveAutomationsFromTheAutomationTile() throws Exception {
        var automations = mock(pl.diabetes.calculator.repository.AutomationRepository.class);
        org.springframework.test.util.ReflectionTestUtils.setField(service, "automationRepository", automations);
        var on = new pl.diabetes.calculator.model.entity.Automation();
        on.setName("Niska glikemia");
        on.setRule("gdy BG < 80 → cel 120");
        on.setSince(LocalDate.of(2026, 11, 1));
        when(automations.findAllByOrderBySinceDesc()).thenReturn(List.of(on));
        HealthData data = loader.load(NOVEMBER, null);

        String message = service.firstMessage(data, pl.diabetes.calculator.report.health.HealthAnalyzer.analyze(data));

        assertThat(message).contains("\"automatyzacje\":[\"Niska glikemia – gdy BG < 80 → cel 120 (od 2026-11-01)\"]");
    }

    @Test
    void firstMessageTellsWhenEachTestWasLastDoneAndWhenTheNextLabVisitIs() throws Exception {
        pl.diabetes.calculator.model.entity.HealthRecord a1c = new pl.diabetes.calculator.model.entity.HealthRecord();
        a1c.setType(pl.diabetes.calculator.model.entity.HealthRecordType.HBA1C);
        a1c.setValue(6.8);
        a1c.setDate(LocalDate.of(2026, 9, 6));
        HealthData base = loader.load(NOVEMBER, null);
        HealthData data = new HealthData(base.period(), base.today(), base.report(), base.wearable(), List.of(a1c),
                                         base.weeklyReports(), base.previousMonthly(), base.patient(),
                                         base.offeredChecks());

        String message = service.firstMessage(data, pl.diabetes.calculator.report.health.HealthAnalyzer.analyze(data));

        assertThat(message).contains("\"lastDate\":\"2026-09-06\"")
                           .contains("\"dueDate\":\"2027-03-06\"")
                           .contains("\"status\":\"OK\"")
                           .contains("\"labVisit\":{\"lastVisit\":\"2026-09-06\",\"nextVisit\":\"2027-03-06\","
                                             + "\"status\":\"zaplanowana\"");
    }

    @Test
    void previewHasNoAiAndNoMail() {
        String html = service.preview(NOVEMBER);

        assertThat(html).contains("Przegląd zdrowia – listopad 2026")
                        .contains("podgląd bez AI")
                        .contains("Zalecenia i wskazówki</th>")
                        .contains(">brak informacji</td>")
                        .contains("GRI (strefa A-E)");
        verify(mail, never()).send(any(), any(), any());
    }

    private HealthData nutritionData() {
        pl.diabetes.calculator.model.entity.Supplement d3 = new pl.diabetes.calculator.model.entity.Supplement();
        d3.setKind(pl.diabetes.calculator.model.entity.Supplement.SUPPLEMENT);
        d3.setName("Witamina D3 <2000>");
        d3.setDose(2000.0);
        d3.setUnit("IU");
        d3.setSince(LocalDate.of(2026, 7, 1));
        d3.setActive(true);
        pl.diabetes.calculator.model.entity.HealthRecord urine = new pl.diabetes.calculator.model.entity.HealthRecord();
        urine.setType(pl.diabetes.calculator.model.entity.HealthRecordType.CUSTOM);
        urine.setName("kolor moczu");
        urine.setTextValue("słomkowy");
        urine.setDate(LocalDate.of(2026, 11, 10));
        HealthData base = loader.load(NOVEMBER, LocalDate.of(2026, 12, 6));
        return new HealthData(base.period(), base.today(), base.report(), base.wearable(), List.of(urine),
                              base.weeklyReports(), base.previousMonthly(), base.patient(), base.offeredChecks(),
                              List.of(d3), List.of());
    }

    @Test
    void firstMessageAndToolsCarryNutritionSupplementsAndCustomTests() throws Exception {
        HealthData data = nutritionData();
        var summary = pl.diabetes.calculator.report.health.HealthAnalyzer.analyze(data);

        String first = service.firstMessage(data, summary);

        assertThat(first).contains("\"aktywneSuplementy\":1")
                         .contains("\"suplementy\":[\"Witamina D3 <2000>")
                         .contains("\"foodPatterns\"")
                         .contains("Witamina D3 <2000>")
                         .contains("kolor moczu")
                         .contains("słomkowy")
                         .contains("\"lowSunSeason\":true");
        var tools = new pl.diabetes.calculator.report.health.HealthReportTools(data);
        com.fasterxml.jackson.databind.ObjectMapper m = new com.fasterxml.jackson.databind.ObjectMapper();
        assertThat(tools.execute("get_supplements", m.readTree("{}"))).contains("Witamina D3 <2000>")
                                                                       .contains("brak badania kontrolnego");
        assertThat(tools.execute("get_food_patterns", m.readTree("{\"days\":30}"))).contains("\"confidence\"");
        assertThat(tools.execute("get_health_records", m.readTree("{}"))).contains("kolor moczu")
                                                                         .contains("słomkowy");
        // the vitamin D check is due 3 months after the start, so it joins the next lab visit
        assertThat(summary.labVisit()
                          .tests()).extracting(pl.diabetes.calculator.report.health.LabVisitPlanner.BundledTest::type)
                                   .contains("VITAMIN_D");
    }

    @Test
    void mailShowsNutritionWithBlockedDoseAndDisclaimer() {
        HealthData data = nutritionData();
        var summary = pl.diabetes.calculator.report.health.HealthAnalyzer.analyze(data);
        HealthAnalysis base = ai();
        HealthAnalysis.Nutrition nutrition = new HealthAnalysis.Nutrition(
                "Dieta <ok>, ryb mało.",
                List.of(new HealthAnalysis.DietGap("mało ryb", "omega-3, witamina D", "0 dni/tydzień", "słabe")),
                List.of(new HealthAnalysis.FoodAdvice("Śledź 2× w tygodniu", "omega-3", "2 porcje/tydzień",
                                                      "omega-3")),
                List.of(new HealthAnalysis.TestToDo("VITAMIN_D", "kontrola suplementu", "2027-01")),
                List.of(new HealthAnalysis.OtherTest("badanie ogólne moczu", "przesiew")),
                List.of(new HealthAnalysis.SupplementAdvice("Witamina D3 <2000>", "witamina D", "zwiększ", "kapsułka",
                                                            "Vigantoletten", 6000, "IU", "do obiadu", "do kwietnia",
                                                            "kości", "zima", "olej", "wynik niski",
                                                            "4 mies., brak kontroli", "A", "silne", "VITAMIN_D",
                                                            "25(OH)D w styczniu")),
                List.of("Witaminę D bierz z tłustym posiłkiem."),
                new HealthAnalysis.MealPlan("Więcej ryb i kiszonek, zimowe warzywa.", List.of(
                        new HealthAnalysis.PlanDay("Dzień 1", List.of(new HealthAnalysis.PlanMeal(
                                "śniadanie", "Owsianka z jabłkiem <i> orzechami",
                                List.of("40 g płatków owsianych", "1 jabłko"),
                                List.of("Zalej płatki mlekiem.", "Gotuj 3 minuty."), 10, 45,
                                "błonnik przy stłuszczeniu wątroby"))))));
        HealthAnalysis ai = new HealthAnalysis(base.summary(), base.areaComments(), base.progress(),
                                               base.connections(), base.lessons(), base.actions(),
                                               base.weeklyConsistency(), base.doctorTopics(),
                                               base.questionsForUser(), base.dataGaps(), nutrition);

        String html = MonthlyHealthRenderer.render(summary, ai, null, 0.4);
        String withoutAi = MonthlyHealthRenderer.render(summary, null, "wyłączona", null);

        assertThat(html).contains("Odżywianie i suplementacja")
                        .contains("Dieta &lt;ok&gt;, ryb mało.")
                        .contains("Witamina D3 &lt;2000&gt; – zwiększ")
                        .contains(NutritionRenderer.BLOCKED)
                        .doesNotContain("6000 IU dziennie")
                        .contains("UL 100 µg")
                        .contains("Śledź 2× w tygodniu")
                        .contains("Przykładowy jadłospis na 3 dni")
                        .contains("Owsianka z jabłkiem &lt;i&gt; orzechami")
                        .contains("<li>Gotuj 3 minuty.</li>")
                        .contains("45 g")
                        .contains("badanie ogólne moczu")
                        .contains("Witaminę D bierz z tłustym posiłkiem.")
                        .contains(NutritionRenderer.DISCLAIMER);
        assertThat(withoutAi).contains("Jak często jesz grupy produktów")
                             .contains("Co bierzesz teraz")
                             .doesNotContain(NutritionRenderer.DISCLAIMER);
    }

    @Test
    void keyLabsGiveTheLatestValueWithThePreviousOne() {
        var older = new pl.diabetes.calculator.model.entity.HealthRecord();
        older.setType(pl.diabetes.calculator.model.entity.HealthRecordType.HBA1C);
        older.setValue(7.1);
        older.setDate(LocalDate.of(2026, 3, 1));
        var newer = new pl.diabetes.calculator.model.entity.HealthRecord();
        newer.setType(pl.diabetes.calculator.model.entity.HealthRecordType.HBA1C);
        newer.setValue(6.6);
        newer.setDate(LocalDate.of(2026, 9, 1));

        var labs = MonthlyHealthReportService.keyLabs(List.of(older, newer));

        assertThat(labs).hasSize(MonthlyHealthReportService.KEY_LABS.size());
        assertThat(labs.get(0)).containsEntry("wynik", 6.6)
                               .containsEntry("data", "2026-09-01")
                               .containsEntry("poprzedni", 7.1)
                               .containsEntry("jednostka", "%");
        assertThat(labs.get(1)).containsEntry("wynik", "brak wyniku");
    }

    @Test
    void agentMayReadTheCalculatorSourceCode() throws Exception {
        HealthData data = loader.load(NOVEMBER, null);

        String message = service.firstMessage(data, pl.diabetes.calculator.report.health.HealthAnalyzer.analyze(data));

        assertThat(MonthlyHealthReportService.DEFINITION.web()).isTrue();
        assertThat(message).contains("https://github.com/Piotrek9945/diabetes-calculator")
                           .contains("https://raw.githubusercontent.com/Piotrek9945/diabetes-calculator/master/"
                                     + "src/main/java/pl/diabetes/calculator/bolus/BolusCalculator.java");
    }

    @Test
    void everyLinkedCalculatorFileExists() {
        assertThat(CalculatorSources.FILES).isNotEmpty()
                                           .allSatisfy(file -> assertThat(java.nio.file.Path.of(file)).exists());
    }

    @Test
    void noCalculatorLinksWhenTheRepositoryIsNotSet() {
        assertThat(CalculatorSources.describe("")).isNull();
    }
}

