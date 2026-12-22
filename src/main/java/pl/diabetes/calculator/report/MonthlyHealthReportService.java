package pl.diabetes.calculator.report;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.agent.AgentLoop;
import pl.diabetes.calculator.report.agent.ReportAgent;
import pl.diabetes.calculator.report.health.HealthAnalysis;
import pl.diabetes.calculator.report.health.HealthAnalyzer;
import pl.diabetes.calculator.report.health.HealthData;
import pl.diabetes.calculator.report.health.HealthDataLoader;
import pl.diabetes.calculator.report.health.HealthPeriod;
import pl.diabetes.calculator.report.health.HealthReportPrompt;
import pl.diabetes.calculator.report.health.HealthReportTools;
import pl.diabetes.calculator.report.health.HealthSummary;
import pl.diabetes.calculator.report.health.NutritionSummary;
import pl.diabetes.calculator.report.health.SupplementValidator;
import pl.diabetes.calculator.report.metrics.SettingsSignalsCalculator;
import pl.diabetes.calculator.repository.AutomationRepository;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Builds and sends the monthly health report ("Przegląd zdrowia"): data, numbers, AI agent, storage, mail. Same rules
 * as the weekly report: numbers in Java, the mail goes out without the AI part when it fails, one sent report per
 * period, one run at a time, mail checked before the paid AI call.
 */
@Service
@Slf4j
public class MonthlyHealthReportService {

    /** The main answer, then "nutrition" in a follow-up turn (one schema with both is too large for the API). */
    public static final AgentLoop.Definition<HealthAnalysis> DEFINITION = new AgentLoop.Definition<>(
            HealthReportPrompt.SYSTEM, HealthAnalysis.SCHEMA, HealthAnalysis.class, HealthReportTools.SPECS,
            new AgentLoop.FollowUp("nutrition", HealthReportPrompt.NUTRITION_REQUEST,
                                   HealthAnalysis.NUTRITION_SCHEMA), true);
    private static final String[] MONTHS = {"styczeń", "luty", "marzec", "kwiecień", "maj", "czerwiec", "lipiec",
            "sierpień", "wrzesień", "październik", "listopad", "grudzień"};

    static String season(int month) {
        return switch (month) {
            case 12, 1, 2 -> "zima";
            case 3, 4, 5 -> "wiosna";
            case 6, 7, 8 -> "lato";
            default -> "jesień";
        };
    }

    /** Period of a manual run and of the preview without a month: the last 30 days. */
    public static final int MANUAL_DAYS = 30;
    private static final List<WeeklyReport.Status> SENT = List.of(WeeklyReport.Status.SENT,
                                                                  WeeklyReport.Status.SENT_WITHOUT_AI);
    /** A manual run may repeat a period that went out without the AI part (e.g. the AI answer was cut off). */
    private static final List<WeeklyReport.Status> SENT_WITH_AI = List.of(WeeklyReport.Status.SENT);

    private final HealthDataLoader loader;
    private final ReportMailSender mailSender;
    private final MonthlyHealthReportRepository repository;
    private final ReportProperties properties;
    private final Function<ReportProperties, AgentLoop<HealthAnalysis>> agentFactory;
    private final AtomicBoolean running = new AtomicBoolean();
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule())
                                                          .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    @Value("${ai.anthropic-api-key:}")
    private String anthropicApiKey;
    /** The "Automatyzacje" tile; null in tests that do not need it. */
    @Autowired(required = false)
    private AutomationRepository automationRepository;

    @Autowired
    public MonthlyHealthReportService(HealthDataLoader loader, ReportMailSender mailSender,
                                      MonthlyHealthReportRepository repository, ReportProperties properties) {
        this(loader, mailSender, repository, properties, null);
    }

    MonthlyHealthReportService(HealthDataLoader loader, ReportMailSender mailSender,
                               MonthlyHealthReportRepository repository, ReportProperties properties,
                               Function<ReportProperties, AgentLoop<HealthAnalysis>> agentFactory) {
        this.loader = loader;
        this.mailSender = mailSender;
        this.repository = repository;
        this.properties = properties;
        this.agentFactory = agentFactory;
    }

    public LocalDate today() {
        return LocalDate.now(properties.zoneId());
    }

    /** Numbers only; no AI, no mail (free). */
    public String preview(HealthPeriod period) {
        HealthData data = loader.load(period, today());
        return MonthlyHealthRenderer.render(HealthAnalyzer.analyze(data), null, "podgląd bez AI", null);
    }

    public enum ManualRun {STARTED, ALREADY_SENT, RUNNING, MAIL_NOT_CONFIGURED}

    /**
     * Starts the report in a background thread unless the period is already sent with the AI part or a run is on. A
     * period sent without the AI part can be run again.
     */
    public ManualRun startManualRun(HealthPeriod period) {
        if (repository.existsByPeriodFromAndPeriodToAndStatusIn(period.from(), period.to(), SENT_WITH_AI)) {
            return ManualRun.ALREADY_SENT;
        }
        if (running.get()) {
            return ManualRun.RUNNING;
        }
        String mailProblem = mailSender.deliveryProblem();
        if (mailProblem != null) {
            log.warn("Ręczny raport miesięczny nie uruchomiony: {}", mailProblem);
            return ManualRun.MAIL_NOT_CONFIGURED;
        }
        Thread thread = new Thread(() -> {
            try {
                generateAndSend(period, SENT_WITH_AI);
            } catch (RuntimeException e) {
                log.error("Ręczny raport miesięczny nie powiódł się", e);
            }
        }, "monthly-report-manual");
        thread.setDaemon(true);
        thread.start();
        return ManualRun.STARTED;
    }

    /** The first-Sunday job; returns null when the period is already sent or another run is in progress. */
    public MonthlyHealthReport generateAndSend(HealthPeriod period) {
        return generateAndSend(period, SENT);
    }

    /** @param skipIf statuses of an earlier report of the same period that make this run skip */
    private MonthlyHealthReport generateAndSend(HealthPeriod period, List<WeeklyReport.Status> skipIf) {
        if (!running.compareAndSet(false, true)) {
            log.info("Raport miesięczny jest już przygotowywany, pomijam");
            return null;
        }
        try {
            return generateAndSendOnce(period, skipIf);
        } finally {
            running.set(false);
        }
    }

    private MonthlyHealthReport generateAndSendOnce(HealthPeriod period, List<WeeklyReport.Status> skipIf) {
        if (repository.existsByPeriodFromAndPeriodToAndStatusIn(period.from(), period.to(), skipIf)) {
            log.info("Raport miesięczny za {} już wysłany, pomijam", period.label());
            return null;
        }
        MonthlyHealthReport report = new MonthlyHealthReport();
        report.setPeriodFrom(period.from());
        report.setPeriodTo(period.to());
        try {
            String missingMail = mailSender.deliveryProblem();
            if (missingMail != null) {
                throw new IllegalStateException(missingMail);
            }
            HealthData data = loader.load(period, today());
            HealthSummary summary = HealthAnalyzer.analyze(data);
            report.setSummaryJson(mapper.writeValueAsString(summary));
            HealthAnalysis ai = null;
            String aiError = null;
            Double cost = null;
            try {
                String message = firstMessage(data, summary);
                report.setFirstMessage(message);
                AgentLoop.Result<HealthAnalysis> result = agent().run(message, new HealthReportTools(data));
                ai = result.analysis();
                cost = result.costUsd();
                // the main analysis is there, only the nutrition part is missing: the mail says so in that section
                aiError = result.partialError();
                report.setAnalysisJson(SupplementValidator.markBlocked(result.json(), ai == null ? null
                        : ai.nutrition(), summary.nutrition(), data.today()));
                log.info("Raport miesięczny AI gotowy: {} tur, {} wywołań narzędzi, ${}", result.turns(),
                         result.toolCalls(), "%.3f".formatted(cost));
            } catch (ReportAgent.AgentException e) {
                aiError = e.getMessage();
                cost = e.costUsd();
                log.error("Raport miesięczny: analiza AI nie powiodła się", e);
            } catch (RuntimeException e) {
                aiError = e.getMessage();
                log.error("Raport miesięczny: analiza AI nie powiodła się", e);
            }
            report.setCostUsd(cost);
            mailSender.send(MonthlyHealthRenderer.subject(summary),
                            MonthlyHealthRenderer.render(summary, ai, aiError, cost), null);
            report.setStatus(ai == null ? WeeklyReport.Status.SENT_WITHOUT_AI : WeeklyReport.Status.SENT);
            report.setError(aiError);
            log.info("Raport miesięczny za {} wysłany ({})", period.label(), report.getStatus());
        } catch (Exception e) {
            log.error("Raport miesięczny za {} nie został wysłany", period.label(), e);
            report.setStatus(WeeklyReport.Status.FAILED);
            report.setError(String.valueOf(e.getMessage()));
        }
        return repository.save(report);
    }

    private AgentLoop<HealthAnalysis> agent() {
        if (agentFactory != null) {
            return agentFactory.apply(properties.forMonthly());
        }
        if (anthropicApiKey == null || anthropicApiKey.isBlank()) {
            throw new IllegalStateException("brak ANTHROPIC_API_KEY");
        }
        return new AgentLoop<>(anthropicApiKey, properties.forMonthly(), DEFINITION);
    }

    /** The questions of the latest earlier monthly report with the user's answers (null = not answered). */
    private String answersSection(HealthData data) throws Exception {
        MonthlyHealthReport last = data.previousMonthly()
                                       .stream()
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
        return "Pytania z raportu %s – %s i odpowiedzi użytkownika (null = bez odpowiedzi):%n%s".formatted(
                last.getPeriodFrom(), last.getPeriodTo(), mapper.writeValueAsString(items));
    }

    /**
     * Data first (in XML tags), the task last. The therapy block tells the agent the insulin, DIA and loop settings
     * from Nightscout and {@code report.aaps}, so it does not ask about them.
     */
    String firstMessage(HealthData data, HealthSummary summary) throws Exception {
        Map<String, Object> patient = new LinkedHashMap<>();
        ReportProperties.Patient p = properties.getPatient();
        patient.put("plec", p.getSex());
        patient.put("typCukrzycy", p.getDiabetesType());
        patient.put("rokUrodzenia", p.getBirthYear());
        patient.put("rokRozpoznania", p.getDiagnosisYear());
        patient.put("palenie", p.getSmoker());
        patient.put("wzrostCm", p.getHeightCm());
        patient.put("chorobyWspolistniejace", p.getConditions());
        // what the user takes now, from the "Suplementy i leki" tile (details: nutrition.supplements)
        patient.put("leki", PatientMedications.describe(data.supplements(),
                                                        pl.diabetes.calculator.model.entity.Supplement.MEDICATION));
        patient.put("suplementy", PatientMedications.describe(data.supplements(),
                                                              pl.diabetes.calculator.model.entity.Supplement.SUPPLEMENT));
        Map<String, Object> therapy = new LinkedHashMap<>();
        therapy.put("wersjaAaps", properties.getAapsVersion());
        Map<String, Object> profile = new LinkedHashMap<>(SettingsSignalsCalculator.profileForAgent(data.report()));
        profile.remove("godziny");
        therapy.put("profil", profile);
        therapy.put("ustawieniaAaps", AapsSettings.describe(properties.getAaps())
                                                  .stream()
                                                  .filter(m -> !"nie podano".equals(m.get("wartosc")))
                                                  .map(m -> m.get("klucz") + " = " + m.get("wartosc"))
                                                  .toList());
        // the AndroidAPS automations that are on now, from the "Automatyzacje" tile
        therapy.put("automatyzacje", PatientAutomations.describe(automationRepository == null ? List.of()
                : automationRepository.findAllByOrderBySinceDesc()));
        Map<String, Object> code = CalculatorSources.describe(properties.getCalculatorSourceUrl());
        if (code != null) {
            therapy.put("kodKalkulatora", code);
        }
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("raportyTygodnioweWOkresie", data.weeklyInPeriod()
                                                     .size());
        context.put("raportyTygodnioweZOstatnichTygodni", data.weeklyReports()
                                                              .size());
        context.put("tygodniHistorii", properties.getMonthly()
                                                 .getWeeklyHistoryWeeks());
        context.put("poprzednieRaportyMiesieczne", data.previousMonthly()
                                                       .size());
        context.put("aktywneSuplementy", summary.nutrition()
                                                .supplements()
                                                .stream()
                                                .filter(NutritionSummary.SupplementView::active)
                                                .count());
        context.put("niespojnosciSuplementow", summary.nutrition()
                                                      .suspicions()
                                                      .size());
        context.put("sezonNiskiegoNaslonecznienia", summary.nutrition()
                                                           .lowSunSeason());
        // for the seasonal produce of the sample menu
        context.put("miesiacRaportu", MONTHS[data.today()
                                                 .getMonthValue() - 1]);
        context.put("poraRoku", season(data.today()
                                           .getMonthValue()));

        StringBuilder sb = new StringBuilder("<dane>\n");
        tag(sb, "pacjent", mapper.writeValueAsString(patient));
        tag(sb, "terapia", mapper.writeValueAsString(therapy));
        tag(sb, "kontekst", mapper.writeValueAsString(context));
        tag(sb, "badania", mapper.writeValueAsString(keyLabs(data.records())));
        String answers = answersSection(data);
        if (!answers.isEmpty()) {
            tag(sb, "odpowiedzi", answers);
        }
        tag(sb, "notatki", mapper.writeValueAsString(HealthReportTools.notes(data, data.period()
                                                                                         .from())));
        tag(sb, "podsumowanie", mapper.writeValueAsString(summary));
        sb.append("</dane>\n\n");
        sb.append("Przygotuj przegląd zdrowia za okres %s (%s – %s, %d dni; dziś %s).%s".formatted(
                summary.label(), summary.from(), summary.to(), summary.days(), data.today(),
                data.previousMonthly()
                    .isEmpty() ? " To pierwszy raport miesięczny." : ""));
        return sb.toString();
    }

    /** Lab results the review needs most, so the agent does not have to call get_health_records for them. */
    static final List<HealthRecordType> KEY_LABS = List.of(HealthRecordType.HBA1C, HealthRecordType.LDL,
                                                           HealthRecordType.HDL, HealthRecordType.TG,
                                                           HealthRecordType.EGFR, HealthRecordType.UACR,
                                                           HealthRecordType.ALT, HealthRecordType.TSH,
                                                           HealthRecordType.VITAMIN_D);

    /**
     * The latest value of each key lab test with its date and unit, and the value before it (for the trend); tests
     * never entered are listed as "brak wyniku".
     */
    static List<Map<String, Object>> keyLabs(List<HealthRecord> records) {
        List<Map<String, Object>> result = new java.util.ArrayList<>();
        for (HealthRecordType type : KEY_LABS) {
            List<HealthRecord> mine = records.stream()
                                             .filter(r -> r.getType() == type && r.getValue() != null
                                                     && r.getDate() != null)
                                             .sorted(java.util.Comparator.comparing(HealthRecord::getDate)
                                                                         .reversed())
                                             .toList();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("badanie", type.getLabel());
            if (mine.isEmpty()) {
                row.put("wynik", "brak wyniku");
            } else {
                HealthRecord last = mine.get(0);
                row.put("wynik", last.getValue());
                row.put("jednostka", last.getUnit() == null ? type.getDefaultUnit() : last.getUnit());
                row.put("data", last.getDate()
                                    .toString());
                if (mine.size() > 1) {
                    row.put("poprzedni", mine.get(1)
                                             .getValue());
                    row.put("poprzedniData", mine.get(1)
                                                 .getDate()
                                                 .toString());
                }
            }
            result.add(row);
        }
        return result;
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
}
