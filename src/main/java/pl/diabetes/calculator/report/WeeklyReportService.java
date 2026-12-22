package pl.diabetes.calculator.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.agent.AiAnalysis;
import pl.diabetes.calculator.report.agent.ReportAgent;
import pl.diabetes.calculator.report.agent.ReportTools;
import pl.diabetes.calculator.report.chart.DailyProfileChart;
import pl.diabetes.calculator.report.data.ReportData;
import pl.diabetes.calculator.report.data.ReportDataLoader;
import pl.diabetes.calculator.report.metrics.ReportAnalysis;
import pl.diabetes.calculator.report.metrics.ReportAnalyzer;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.repository.AutomationRepository;
import pl.diabetes.calculator.repository.SupplementRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;
import org.springframework.data.domain.PageRequest;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Builds and sends the weekly report: data, numbers, chart, AI agent, storage, mail. When the AI part fails the mail
 * still goes out with the statistics.
 */
@Service
@Slf4j
public class WeeklyReportService {

    private static final List<WeeklyReport.Status> SENT = List.of(WeeklyReport.Status.SENT,
                                                                  WeeklyReport.Status.SENT_WITHOUT_AI);

    private final ReportDataLoader loader;
    private final ReportAnalyzer analyzer;
    private final ReportMailSender mailSender;
    private final WeeklyReportRepository repository;
    private final MonthlyHealthReportRepository monthlyRepository;
    private final ReportProperties properties;
    private final Function<ReportProperties, ReportAgent> agentFactory;
    /** Earlier weekly reports the agent reads (one per date). */
    static final int HISTORY = 8;
    private final SupplementRepository supplementRepository;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                                                          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    @Value("${ai.anthropic-api-key:}")
    private String anthropicApiKey;
    /** The "Automatyzacje" tile; null in tests that do not need it. */
    @Autowired(required = false)
    private AutomationRepository automationRepository;
    /** Looks for a newer AndroidAPS release; null in tests that do not need it. */
    @Autowired(required = false)
    private AapsReleaseChecker releaseChecker;

    @Autowired
    public WeeklyReportService(ReportDataLoader loader, ReportAnalyzer analyzer, ReportMailSender mailSender,
                               WeeklyReportRepository repository, MonthlyHealthReportRepository monthlyRepository,
                               SupplementRepository supplementRepository, ReportProperties properties) {
        this(loader, analyzer, mailSender, repository, monthlyRepository, supplementRepository, properties, null);
    }

    WeeklyReportService(ReportDataLoader loader, ReportAnalyzer analyzer, ReportMailSender mailSender,
                        WeeklyReportRepository repository, MonthlyHealthReportRepository monthlyRepository,
                        SupplementRepository supplementRepository, ReportProperties properties,
                        Function<ReportProperties, ReportAgent> agentFactory) {
        this.supplementRepository = supplementRepository;
        this.loader = loader;
        this.analyzer = analyzer;
        this.mailSender = mailSender;
        this.repository = repository;
        this.monthlyRepository = monthlyRepository;
        this.properties = properties;
        this.agentFactory = agentFactory;
    }

    public record Built(ReportData data, ReportAnalysis analysis, byte[] chart) {
    }

    /** Data, numbers and chart; no AI, no mail. Used by the preview endpoint too. */
    public Built build(Instant end) {
        ReportData data = loader.load(end);
        ReportAnalysis analysis = analyzer.analyze(data);
        byte[] chart = DailyProfileChart.render(analysis.hourly(), "Profil dobowy %s – %s".formatted(
                analysis.weekFrom(), analysis.weekTo()));
        return new Built(data, analysis, chart);
    }

    public String preview(Instant end) {
        Built built = build(end);
        return ReportHtmlRenderer.render(built.analysis(), null, "podgląd bez AI", null,
                                         "data:image/png;base64," + Base64.getEncoder()
                                                                          .encodeToString(built.chart()));
    }

    public enum ManualRun {STARTED, ALREADY_SENT, RUNNING, MAIL_NOT_CONFIGURED}

    /** Starts {@link #generateAndSend} in a background thread (it takes minutes) unless today is sent or a run is on. */
    public ManualRun startManualRun(Instant end) {
        if (repository.existsByReportDateAndStatusIn(reportDate(end), SENT)) {
            return ManualRun.ALREADY_SENT;
        }
        if (running.get()) {
            return ManualRun.RUNNING;
        }
        String mailProblem = mailSender.deliveryProblem();
        if (mailProblem != null) {
            log.warn("Ręczny raport nie uruchomiony: {}", mailProblem);
            return ManualRun.MAIL_NOT_CONFIGURED;
        }
        Thread thread = new Thread(() -> {
            try {
                generateAndSend(end);
            } catch (RuntimeException e) {
                log.error("Ręczny raport nie powiódł się", e);
            }
        }, "weekly-report-manual");
        thread.setDaemon(true);
        thread.start();
        return ManualRun.STARTED;
    }

    private LocalDate reportDate(Instant end) {
        return end.atZone(properties.zoneId())
                  .toLocalDate();
    }

    /**
     * The Sunday job. Skips a date that already has a sent report (e.g. after a redeploy) and returns null while another
     * run (manual or scheduled) is in progress.
     */
    public WeeklyReport generateAndSend(Instant end) {
        if (!running.compareAndSet(false, true)) {
            log.info("Raport jest już przygotowywany, pomijam");
            return null;
        }
        try {
            return generateAndSendOnce(end);
        } finally {
            running.set(false);
        }
    }

    private WeeklyReport generateAndSendOnce(Instant end) {
        LocalDate reportDate = reportDate(end);
        if (repository.existsByReportDateAndStatusIn(reportDate, SENT)) {
            log.info("Raport za {} już wysłany, pomijam", reportDate);
            return null;
        }
        WeeklyReport report = new WeeklyReport();
        report.setReportDate(reportDate);
        report.setPeriodEnd(end);
        report.setPeriodStart(ReportData.weekBefore(end, properties.zoneId()));
        try {
            String missingMail = mailSender.deliveryProblem();
            if (missingMail != null) {
                // fail before the paid AI call: the report could not be delivered anyway
                throw new IllegalStateException(missingMail);
            }
            Built built = build(end);
            report.setMetricsJson(mapper.writeValueAsString(built.analysis()
                                                                 .summary()));
            AapsReleaseChecker.Update update = releaseChecker == null ? null : releaseChecker.check();
            if (update != null) {
                log.info("Dostępna nowa wersja AAPS {} (używana: {})", update.latest(), update.current());
            }
            AiAnalysis ai = null;
            String aiError = null;
            Double cost = null;
            try {
                ReportAgent.Result result = runAgent(built, report, update);
                ai = result.analysis();
                cost = result.costUsd();
                report.setAnalysisJson(result.json());
                log.info("Raport AI gotowy: {} tur, {} wywołań narzędzi, ${}", result.turns(), result.toolCalls(),
                         "%.3f".formatted(cost));
            } catch (ReportAgent.AgentException e) {
                aiError = e.getMessage();
                cost = e.costUsd();
                log.error("Raport: analiza AI nie powiodła się", e);
            } catch (RuntimeException e) {
                aiError = e.getMessage();
                log.error("Raport: analiza AI nie powiodła się", e);
            }
            report.setCostUsd(cost);
            String html = ReportHtmlRenderer.render(built.analysis(), ai, aiError, cost,
                                                    "cid:" + ReportMailSender.CHART_CID, update);
            mailSender.send(ReportHtmlRenderer.subject(built.analysis()), html, built.chart());
            report.setStatus(ai == null ? WeeklyReport.Status.SENT_WITHOUT_AI : WeeklyReport.Status.SENT);
            report.setError(aiError);
            log.info("Raport za {} wysłany ({})", reportDate, report.getStatus());
        } catch (Exception e) {
            log.error("Raport za {} nie został wysłany", reportDate, e);
            report.setStatus(WeeklyReport.Status.FAILED);
            report.setError(String.valueOf(e.getMessage()));
        }
        return repository.save(report);
    }

    private ReportAgent.Result runAgent(Built built, WeeklyReport report, AapsReleaseChecker.Update update)
            throws Exception {
        ReportAgent agent;
        if (agentFactory != null) {
            agent = agentFactory.apply(properties);
        } else {
            if (anthropicApiKey == null || anthropicApiKey.isBlank()) {
                throw new IllegalStateException("brak ANTHROPIC_API_KEY");
            }
            agent = new ReportAgent(anthropicApiKey, properties);
        }
        List<WeeklyReport> previous = history(repository.findTop16ByStatusInOrderByCreatedAtDesc(SENT));
        ReportTools tools = new ReportTools(built.data(), built.analysis(), previous);
        String message = firstMessage(built.analysis(), previous, built.data()
                                                                            .wellbeing(), update);
        report.setFirstMessage(message);
        return agent.run(message, built.chart(), tools);
    }

    /** Newest first, one report per date (the newest run of a day), at most {@link #HISTORY} reports. */
    static List<WeeklyReport> history(List<WeeklyReport> reports) {
        java.util.Set<LocalDate> dates = new java.util.HashSet<>();
        return reports.stream()
                      .filter(r -> dates.add(r.getReportDate()))
                      .limit(HISTORY)
                      .toList();
    }

    /**
     * Data first (in XML tags), the task last, as Anthropic recommends for long data-heavy prompts. The system prompt
     * refers to the tags by name.
     */
    String firstMessage(ReportAnalysis analysis, List<WeeklyReport> previous,
                        List<pl.diabetes.calculator.model.entity.WellbeingCheckin> wellbeing) throws Exception {
        return firstMessage(analysis, previous, wellbeing, null);
    }

    String firstMessage(ReportAnalysis analysis, List<WeeklyReport> previous,
                        List<pl.diabetes.calculator.model.entity.WellbeingCheckin> wellbeing,
                        AapsReleaseChecker.Update update) throws Exception {
        StringBuilder sb = new StringBuilder("<dane>\n");
        tag(sb, "pacjent", mapper.writeValueAsString(patient()));
        Map<String, Object> aaps = new LinkedHashMap<>(AapsSettings.sources(properties.getAapsVersion()));
        if (update != null) {
            Map<String, Object> newVersion = new LinkedHashMap<>(AapsSettings.newVersion(update));
            // the same release was already assessed: no need to fetch and read its notes again (web fetch is the
            // costliest part of a run)
            Map<String, String> earlier = earlierAapsAdvice(previous, update);
            if (earlier != null) {
                newVersion.put("ocenaZPoprzedniegoRaportu", earlier);
            }
            aaps.put("nowaWersja", newVersion);
        }
        aaps.put("ustawienia", AapsSettings.describe(properties.getAaps()));
        // the automations that are on now, from the "Automatyzacje" tile
        aaps.put("automatyzacje", PatientAutomations.describe(automationRepository == null ? List.of()
                : automationRepository.findAllByOrderBySinceDesc()));
        tag(sb, "aaps", mapper.writeValueAsString(aaps));
        Map<String, Object> code = CalculatorSources.describe(properties.getCalculatorSourceUrl());
        if (code != null) {
            tag(sb, "kalkulator", mapper.writeValueAsString(code));
        }
        WeeklyReport last = previous.stream()
                                    .filter(r -> r.getStatus() == WeeklyReport.Status.SENT
                                            && r.getAnalysisJson() != null)
                                    .findFirst()
                                    .orElse(null);
        if (last != null) {
            var a = mapper.readTree(last.getAnalysisJson());
            Map<String, Object> ledger = new LinkedHashMap<>();
            ledger.put("data", String.valueOf(last.getReportDate()));
            ledger.put("dzialania", a.path("actions"));
            ledger.put("rozliczenieWczesniejszych", a.path("progress"));
            ledger.put("sugestieUstawien", a.path("settingsRecommendations"));
            tag(sb, "poprzedni_raport", mapper.writeValueAsString(ledger));
        }
        String answers = answersSection(previous);
        if (!answers.isEmpty()) {
            tag(sb, "odpowiedzi", answers);
        }
        List<String> said = alreadySaid(previous);
        if (!said.isEmpty()) {
            tag(sb, "juz_mowilem", mapper.writeValueAsString(said));
        }
        String monthly = monthlySection();
        if (!monthly.isEmpty()) {
            tag(sb, "raport_miesieczny", monthly);
        }
        tag(sb, "samopoczucie", mapper.writeValueAsString(WellbeingSection.weekly(
                wellbeing == null ? List.of() : wellbeing, LocalDate.parse(analysis.weekTo()))));
        tag(sb, "podsumowanie", mapper.writeValueAsString(analysis.summary()));
        sb.append("</dane>\n\n");
        sb.append("""
                          Obraz powyżej to profil dobowy glikemii z tego tygodnia (percentyle 5-95 i 25-75, mediana).
                          Poprzednich raportów tygodniowych w bazie: %d (szczegóły: get_previous_reports).

                          Przygotuj raport za okres %s – %s.
                          """.formatted(previous.size(), analysis.weekFrom(), analysis.weekTo()));
        return sb.toString();
    }

    /**
     * The newest earlier report's {@code aapsUpdate} for the same pair of versions (read from the {@code nowaWersja}
     * of its first message), as {data, tekst}; null when there is none.
     */
    Map<String, String> earlierAapsAdvice(List<WeeklyReport> previous, AapsReleaseChecker.Update update) {
        for (WeeklyReport r : previous) {
            if (r.getStatus() != WeeklyReport.Status.SENT || r.getAnalysisJson() == null
                    || r.getFirstMessage() == null) {
                continue;
            }
            try {
                String fm = r.getFirstMessage();
                int start = fm.indexOf("<aaps>\n");
                int end = fm.indexOf("\n</aaps>", start);
                if (start < 0 || end < 0) {
                    continue;
                }
                var version = mapper.readTree(fm.substring(start + "<aaps>\n".length(), end))
                                    .path("nowaWersja");
                String advice = mapper.readTree(r.getAnalysisJson())
                                      .path("aapsUpdate")
                                      .asText("");
                if (update.latest()
                          .equals(version.path("wersja")
                                         .asText()) && update.current()
                                                             .equals(version.path("uzywanaWersja")
                                                                            .asText()) && !advice.isBlank()) {
                    Map<String, String> m = new LinkedHashMap<>();
                    m.put("data", String.valueOf(r.getReportDate()));
                    m.put("tekst", advice);
                    return m;
                }
            } catch (Exception e) {
                log.debug("Raport: nie odczytano oceny AAPS z raportu {}", r.getReportDate(), e);
            }
        }
        return null;
    }

    private static void tag(StringBuilder sb, String name, String content) {
        sb.append('<')
          .append(name)
          .append(">\n")
          .append(content)
          .append("\n</")
          .append(name)
          .append(">\n");
    }

    private Map<String, Object> patient() {
        Map<String, Object> patient = new LinkedHashMap<>();
        ReportProperties.Patient p = properties.getPatient();
        patient.put("typCukrzycy", p.getDiabetesType());
        patient.put("plec", p.getSex());
        patient.put("rokUrodzenia", p.getBirthYear());
        patient.put("rokRozpoznania", p.getDiagnosisYear());
        patient.put("palenie", p.getSmoker());
        patient.put("chorobyWspolistniejace", p.getConditions());
        // what the user takes now, from the "Suplementy i leki" tile
        List<pl.diabetes.calculator.model.entity.Supplement> taken = supplementRepository == null ? List.of()
                : supplementRepository.findAllByOrderBySinceDesc();
        patient.put("leki", PatientMedications.describe(taken, pl.diabetes.calculator.model.entity.Supplement.MEDICATION));
        patient.put("suplementy", PatientMedications.describe(taken,
                                                              pl.diabetes.calculator.model.entity.Supplement.SUPPLEMENT));
        return patient;
    }

    /** Diet and lifestyle tips of the last 2 reports, so the agent does not repeat them without a new reason. */
    private List<String> alreadySaid(List<WeeklyReport> previous) throws Exception {
        List<String> said = new java.util.ArrayList<>();
        for (WeeklyReport r : previous.stream()
                                      .filter(r -> r.getAnalysisJson() != null)
                                      .limit(2)
                                      .toList()) {
            var a = mapper.readTree(r.getAnalysisJson());
            for (String field : List.of("dietTips", "lifestyleTips")) {
                a.path(field)
                 .forEach(t -> said.add(r.getReportDate() + ": " + t.asText()));
            }
        }
        return said;
    }

    /**
     * The latest sent monthly health report (summary, actions, lessons, doctor topics), so the weekly agent stays
     * consistent with it; empty without one.
     */
    String monthlySection() throws Exception {
        if (monthlyRepository == null) {
            return "";
        }
        MonthlyHealthReport last = monthlyRepository.findAllByStatusInOrderByCreatedAtDesc(
                                                            List.of(WeeklyReport.Status.SENT), PageRequest.of(0, 1))
                                                    .stream()
                                                    .findFirst()
                                                    .orElse(null);
        if (last == null || last.getAnalysisJson() == null) {
            return "";
        }
        var analysis = mapper.readTree(last.getAnalysisJson());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("podsumowanie", analysis.path("summary"));
        m.put("dzialania", analysis.path("actions"));
        m.put("lekcje", analysis.path("lessons")
                                .findValuesAsText("title"));
        m.put("tematyDlaLekarza", analysis.path("doctorTopics"));
        return "Przegląd zdrowia %s – %s:%n%s".formatted(last.getPeriodFrom(),
                                                                                     last.getPeriodTo(),
                                                                                     mapper.writeValueAsString(m));
    }

    /** The questions of the latest earlier report with the user's answers (null = not answered). */
    private String answersSection(List<WeeklyReport> previous) throws Exception {
        WeeklyReport last = previous.stream()
                                    .filter(r -> r.getStatus() == WeeklyReport.Status.SENT)
                                    .findFirst()
                                    .orElse(null);
        if (last == null) {
            return "";
        }
        List<ReportAnswerService.QuestionAnswer> items = ReportAnswerService.withAnswers(last);
        if (items.isEmpty()) {
            return "";
        }
        return "Pytania z raportu %s i odpowiedzi użytkownika (null = bez odpowiedzi):%n%s".formatted(
                last.getReportDate(), mapper.writeValueAsString(items));
    }
}
