package pl.diabetes.calculator.report;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.HealthRecordUnits;
import pl.diabetes.calculator.model.entity.MonthlyHealthReport;
import pl.diabetes.calculator.model.entity.WeeklyReport;
import pl.diabetes.calculator.report.health.PastRecommendation;
import pl.diabetes.calculator.repository.HealthRecordRepository;
import pl.diabetes.calculator.repository.MonthlyHealthReportRepository;
import pl.diabetes.calculator.repository.WeeklyReportRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Which checks the web form "Wyniki badań" offers. The latest sent report with an AI part picks them from the
 * {@link HealthRecordType} catalog ({@code checksToRecord}); HbA1c is always offered. Before any report has picked
 * checks, the form offers the types listed by default ({@link HealthRecordType#isListedByDefault()}).
 */
@Service
public class HealthRecordTypeService {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** A monthly report's {@code nutrition.testsToDo} are recommended for this many days after it was sent. */
    static final int MONTHLY_TESTS_DAYS = 62;

    private final WeeklyReportRepository repository;
    /** Null in tests without monthly reports. */
    private final MonthlyHealthReportRepository monthlyRepository;
    /** Null in tests that do not check which recommended checks are done. */
    private final HealthRecordRepository recordRepository;

    @Autowired
    public HealthRecordTypeService(WeeklyReportRepository repository,
                                   MonthlyHealthReportRepository monthlyRepository,
                                   HealthRecordRepository recordRepository) {
        this.repository = repository;
        this.monthlyRepository = monthlyRepository;
        this.recordRepository = recordRepository;
    }

    public HealthRecordTypeService(WeeklyReportRepository repository,
                                   MonthlyHealthReportRepository monthlyRepository) {
        this(repository, monthlyRepository, null);
    }

    public HealthRecordTypeService(WeeklyReportRepository repository) {
        this(repository, null);
    }

    /**
     * A check offered by the form. {@code type} is a {@link HealthRecordType} name, or {@code BP} for blood pressure
     * ({@code pressure} true: the form sends {@code BP_SYS} and {@code BP_DIA}). {@code min}/{@code max} are null for
     * exams without a value. {@code reason} is why the report asked for it (null for the default list).
     */
    /**
     * @param recommended picked by the latest weekly report (or on the default list without a report)
     * @param custom      the last entry, {@code CUSTOM}: a test outside the catalog with a name and a number or text
     * @param units       units the result may be entered in, {@code unit} (stored) first; the backend converts the rest
     */
    public record TypeView(String type, String label, String unit, Double min, Double max, boolean valueRequired,
                           boolean pressure, String reason, boolean recommended, boolean custom, List<String> units) {
        public TypeView(String type, String label, String unit, Double min, Double max, boolean valueRequired,
                        boolean pressure, String reason, boolean recommended, boolean custom) {
            this(type, label, unit, min, max, valueRequired, pressure, reason, recommended, custom,
                 unit == null || unit.isBlank() ? List.of() : List.of(unit));
        }

        public TypeView(String type, String label, String unit, Double min, Double max, boolean valueRequired,
                        boolean pressure, String reason, boolean recommended) {
            this(type, label, unit, min, max, valueRequired, pressure, reason, recommended, false);
        }
    }

    /** The last form entry: any test outside the catalog. */
    static final TypeView CUSTOM_VIEW = new TypeView(HealthRecordType.CUSTOM.name(), "Inne badanie (spoza katalogu)",
                                                     "", null, null, false, false, null, false, true);

    /**
     * One catalog check for the web table "Katalog badań": every check a report can ask for ({@code BP} once).
     * {@code unit} is null for exams without a value.
     */
    public record CatalogEntry(String type, String label, String unit, String frequency, String description) {
    }

    /** The whole {@link HealthRecordType} catalog in catalog order: the report's {@code checksToRecord} picks only from it. */
    public List<CatalogEntry> catalog() {
        List<CatalogEntry> result = new ArrayList<>();
        for (HealthRecordType t : HealthRecordType.catalog()) {
            if (t == HealthRecordType.BP_DIA) {
                continue;
            }
            TypeView v = view(t, null, false);
            result.add(new CatalogEntry(v.type(), v.label(), v.unit(), t.getFrequency(), t.getDescription()));
        }
        return result;
    }

    /**
     * Every catalog check for the lab form: the recommended ones ({@link #currentTypes()}) first, then the rest of
     * the catalog, so any check from "Katalog badań" can be recorded, and last {@link #CUSTOM_VIEW}. A recommended
     * check already done ({@link #isDone}) moves to the rest of the catalog, except blood pressure
     * ({@link HealthRecordType#isFrequent()}).
     */
    public List<TypeView> formTypes() {
        Picks picks = picks();
        List<HealthRecord> records = recordRepository == null ? List.of() : recordRepository.findAllByOrderByDateDesc();
        LocalDate today = LocalDate.now(ZONE);
        List<TypeView> result = new ArrayList<>(currentTypes(picks).stream()
                                                                   .filter(v -> !isDone(v.type(), picks.since()
                                                                                                       .get(v.type()),
                                                                                        records, today))
                                                                   .toList());
        for (HealthRecordType t : HealthRecordType.catalog()) {
            if (t == HealthRecordType.BP_DIA) {
                continue;
            }
            TypeView v = view(t, null, false);
            if (result.stream()
                      .noneMatch(r -> r.type()
                                       .equals(v.type()))) {
                result.add(v);
            }
        }
        result.add(CUSTOM_VIEW);
        return result;
    }

    /**
     * The recommended checks: picked by the latest weekly report and the latest monthly report's
     * {@code nutrition.testsToDo} (sent within {@link #MONTHLY_TESTS_DAYS} days), HbA1c always; the default list
     * without either. The weekly reason wins when both ask for a check.
     */
    public List<TypeView> currentTypes() {
        return currentTypes(picks());
    }

    /**
     * The checks the reports picked: code → reason ({@code reasons} null when no report picked any) and code → when
     * the report that picked it was sent.
     */
    private record Picks(Map<String, String> reasons, Map<String, Instant> since) {
    }

    private Picks picks() {
        Map<String, String> picked = null;
        Map<String, Instant> since = new LinkedHashMap<>();
        for (WeeklyReport report : repository.findTop4ByStatusInOrderByCreatedAtDesc(
                List.of(WeeklyReport.Status.SENT))) {
            Optional<Map<String, String>> checks = checksToRecord(report);
            if (checks.isPresent()) {
                picked = checks.get();
                picked.keySet()
                      .forEach(code -> since.put(code, report.getCreatedAt()));
                break;
            }
        }
        Optional<MonthlyHealthReport> monthlyReport = recentMonthlyReport();
        Map<String, String> monthly = monthlyReport.map(HealthRecordTypeService::testsOf)
                                                   .orElse(Map.of());
        if (!monthly.isEmpty()) {
            picked = picked == null ? new LinkedHashMap<>() : new LinkedHashMap<>(picked);
            for (Map.Entry<String, String> e : monthly.entrySet()) {
                if (!picked.containsKey(e.getKey())) {
                    picked.put(e.getKey(), e.getValue());
                    since.put(e.getKey(), monthlyReport.get()
                                                       .getCreatedAt());
                }
            }
        }
        return new Picks(picked, since);
    }

    /** Server time zone: the form's dates are local dates. */
    private static final ZoneId ZONE = ZoneId.systemDefault();

    /**
     * Whether a recommended check is done, so the form no longer lists it as recommended. Picked by a report sent at
     * {@code since}: a result dated on or after the report's day, or entered after the report with a date in the last
     * {@value HealthRecordType#MIN_LAB_INTERVAL_MONTHS} months (a result older than the report, entered late): the
     * report's choice wins only once the type's interval has passed. For every check, report or not, it is done until
     * the type's interval ({@link HealthRecordType#nextDue}: a week for weight, at least
     * {@value HealthRecordType#MIN_LAB_INTERVAL_MONTHS} months for labs) since the last result has passed. Blood
     * pressure is never done.
     */
    static boolean isDone(String code, Instant since, List<HealthRecord> records, LocalDate today) {
        HealthRecordType type = code.equals(HealthRecordType.BP) ? HealthRecordType.BP_SYS
                : HealthRecordType.valueOf(code);
        if (type.isFrequent()) {
            return false;
        }
        var ofType = records.stream()
                            .filter(r -> r.getType() != null && r.getType()
                                                                 .isCatalog() && r.getDate() != null && r.getType()
                                                                                                         .code()
                                                                                                         .equals(code));
        List<HealthRecord> list = ofType.toList();
        // never before the type's interval since the last result has passed, whoever asked for the check
        boolean tooSoon = list.stream()
                              .map(HealthRecord::getDate)
                              .max(LocalDate::compareTo)
                              .map(last -> type.nextDue(last)
                                               .isAfter(today))
                              .orElse(false);
        if (tooSoon || since == null) {
            return tooSoon;
        }
        LocalDate recent = today.minusMonths(HealthRecordType.MIN_LAB_INTERVAL_MONTHS);
        LocalDate reportDay = since.atZone(ZONE)
                                   .toLocalDate();
        return list.stream()
                   .anyMatch(r -> !r.getDate()
                                    .isBefore(reportDay) || r.getCreatedAt() != null && r.getCreatedAt()
                                                                                         .isAfter(since)
                           && !r.getDate()
                                .isBefore(recent));
    }

    private List<TypeView> currentTypes(Picks picks) {
        Map<String, String> picked = picks.reasons();
        List<TypeView> result = new ArrayList<>();
        for (HealthRecordType t : HealthRecordType.catalog()) {
            if (t == HealthRecordType.BP_DIA) {
                continue;
            }
            String code = t.code();
            boolean offered = picked == null ? t.isListedByDefault()
                    : picked.containsKey(code) || t == HealthRecordType.HBA1C;
            if (offered) {
                result.add(view(t, picked == null ? null : picked.get(code), true));
            }
        }
        return result;
    }

    /** Codes of {@link #currentTypes()} ({@code BP} for blood pressure). */
    public List<String> currentCodes() {
        return currentTypes().stream()
                             .map(TypeView::type)
                             .toList();
    }

    private static TypeView view(HealthRecordType t, String reason, boolean recommended) {
        if (t == HealthRecordType.BP_SYS) {
            return new TypeView(HealthRecordType.BP, "Ciśnienie tętnicze", t.getDefaultUnit(), null, null, true, true,
                                reason, recommended);
        }
        return new TypeView(t.name(), capitalize(t.getLabel()), t.isValueRequired() ? t.getDefaultUnit() : null,
                            t.getMin(), t.getMax(), t.isValueRequired(), false, reason, recommended, false,
                            HealthRecordUnits.units(t));
    }

    /** "masa ciała" → "Masa ciała"; abbreviations like "eGFR" stay. */
    static String capitalize(String label) {
        if (label.length() < 2 || Character.isUpperCase(label.charAt(1))) {
            return label;
        }
        return Character.toUpperCase(label.charAt(0)) + label.substring(1);
    }

    /** Code → "przegląd zdrowia: reason" of the latest recent monthly report's tests; empty without one. */
    Map<String, String> monthlyTests() {
        return recentMonthlyReport().map(HealthRecordTypeService::testsOf)
                                    .orElse(new LinkedHashMap<>());
    }

    /** The latest sent monthly report if sent within {@link #MONTHLY_TESTS_DAYS} days. */
    private Optional<MonthlyHealthReport> recentMonthlyReport() {
        if (monthlyRepository == null) {
            return Optional.empty();
        }
        return monthlyRepository.findFirstByStatusOrderByCreatedAtDesc(WeeklyReport.Status.SENT)
                                .filter(r -> r.getCreatedAt() != null && !r.getCreatedAt()
                                                                           .isBefore(Instant.now()
                                                                                            .minus(MONTHLY_TESTS_DAYS,
                                                                                                   ChronoUnit.DAYS)));
    }

    private static Map<String, String> testsOf(MonthlyHealthReport report) {
        Map<String, String> result = new LinkedHashMap<>();
        List<String> codes = HealthRecordType.codes();
        for (String[] t : PastRecommendation.testsToDo(report)) {
            if (codes.contains(t[0])) {
                result.putIfAbsent(t[0], t[1].isEmpty() ? "przegląd zdrowia" : "przegląd zdrowia: " + t[1]);
            }
        }
        return result;
    }

    /** Code → reason of the report's known {@code checksToRecord}; empty when the report has none. */
    static Optional<Map<String, String>> checksToRecord(WeeklyReport report) {
        if (report.getAnalysisJson() == null) {
            return Optional.empty();
        }
        try {
            JsonNode node = MAPPER.readTree(report.getAnalysisJson())
                                  .path("checksToRecord");
            List<String> codes = HealthRecordType.codes();
            Map<String, String> result = new LinkedHashMap<>();
            node.forEach(c -> {
                String code = c.path("type")
                               .asText("")
                               .trim()
                               .toUpperCase();
                if (codes.contains(code)) {
                    String reason = c.path("reason")
                                     .asText("")
                                     .trim();
                    result.put(code, reason.isEmpty() ? null : reason);
                }
            });
            return result.isEmpty() ? Optional.empty() : Optional.of(result);
        } catch (Exception e) {
            return Optional.empty();
        }
    }
}
