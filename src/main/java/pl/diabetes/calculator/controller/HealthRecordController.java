package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.model.entity.HealthRecord;
import pl.diabetes.calculator.model.entity.HealthRecordType;
import pl.diabetes.calculator.model.entity.HealthRecordUnits;
import pl.diabetes.calculator.report.HealthRecordTypeService;
import pl.diabetes.calculator.report.metrics.BloodPressureReadings;
import pl.diabetes.calculator.repository.HealthRecordRepository;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

/**
 * Stores lab results and check-ups for the weekly report's complication risk.
 * The web UI lists them on the statistics page and asks for its PIN before adding or deleting.
 */
@RestController
@RequestMapping("/health-record")
@RequiredArgsConstructor
@Slf4j
public class HealthRecordController {

    private final HealthRecordRepository repository;
    private final HealthRecordTypeService typeService;

    /**
     * @param type  e.g. {@code HBA1C}, {@code BP_SYS}, {@code EYE_EXAM} (see {@link HealthRecordType})
     * @param value null for exams without a number
     * @param unit  default: the type's stored unit; for a catalog type one of {@link HealthRecordUnits#units}, converted
     *              to the stored unit before saving
     * @param date  default: today
     * @param name  required for {@code CUSTOM}: the test's name (at most {@value #MAX_NAME} characters)
     * @param textValue only for {@code CUSTOM}: a text result, e.g. "słomkowy" (at most {@value #MAX_TEXT})
     * @param qualifier "&gt;" or "&lt;" when the lab gave only a bound (eGFR "&gt;90"): {@code value} is the bound
     */
    public record HealthRecordRequest(String type, Double value, String unit, LocalDate date, String note,
                                      String name, String textValue, String qualifier) {
        public HealthRecordRequest(String type, Double value, String unit, LocalDate date, String note) {
            this(type, value, unit, date, note, null, null);
        }

        public HealthRecordRequest(String type, Double value, String unit, LocalDate date, String note,
                                   String name, String textValue) {
            this(type, value, unit, date, note, name, textValue, null);
        }
    }

    private static final ZoneId ZONE = ZoneId.of("Europe/Warsaw");
    static final int MAX_NAME = 80;
    static final int MAX_TEXT = 200;
    static final List<String> QUALIFIERS = List.of("<", ">");

    /**
     * A {@code CUSTOM} test named like a catalog test (e.g. "MCV") with a number becomes that catalog type, because the
     * report only reads catalog types. Other requests are returned unchanged.
     */
    static HealthRecordRequest reclassify(HealthRecordRequest request) {
        if (request.type() == null || !HealthRecordType.CUSTOM.name()
                                                              .equalsIgnoreCase(request.type()
                                                                                       .trim())
                || request.value() == null || !blank(request.textValue())) {
            return request;
        }
        return HealthRecordType.fromCustomName(request.name())
                               .map(t -> new HealthRecordRequest(t.name(), request.value(), request.unit(),
                                                                 request.date(), request.note(), null, null,
                                                                 request.qualifier()))
                               .orElse(request);
    }

    @PostMapping
    public ResponseEntity<String> add(@RequestBody HealthRecordRequest original) {
        HealthRecordRequest request = reclassify(original);
        HealthRecordType type;
        try {
            type = HealthRecordType.valueOf(request.type()
                                                   .trim()
                                                   .toUpperCase());
        } catch (RuntimeException e) {
            return ResponseEntity.badRequest()
                                 .body("Nieznany typ. Dozwolone: " + HealthRecordType.catalog() + " oraz CUSTOM");
        }
        String error = validate(type, request);
        if (error != null) {
            return ResponseEntity.badRequest()
                                 .body(error);
        }
        HealthRecord record = new HealthRecord();
        record.setType(type);
        record.setValue(storedValue(type, request));
        record.setQualifier(blank(request.qualifier()) ? null : request.qualifier()
                                                                       .trim());
        record.setCreatedAt(Instant.now());
        if (type == HealthRecordType.CUSTOM) {
            record.setName(request.name()
                                  .trim());
            record.setTextValue(blank(request.textValue()) ? null : request.textValue()
                                                                           .trim());
        }
        record.setUnit(type.isCatalog() && request.value() != null || blank(request.unit()) ? type.getDefaultUnit()
                : request.unit()
                         .trim());
        record.setDate(request.date() == null ? LocalDate.now() : request.date());
        record.setNote(request.note());
        if (type == HealthRecordType.BP_SYS || type == HealthRecordType.BP_DIA) {
            record.setPartOfDay(BloodPressureReadings.partOfDay(LocalTime.now(ZONE)));
        }
        repository.save(record);
        log.info("Zapisano wynik badania {} z {}", type, record.getDate());
        return ResponseEntity.status(HttpStatus.CREATED)
                             .body("Zapisano: " + record.displayLabel()
                                           + (request != original ? " (badanie z katalogu, nie „inne”)" : ""));
    }

    /** Null when the request is valid, else the Polish error message. */
    static String validate(HealthRecordType type, HealthRecordRequest request) {
        if (!blank(request.qualifier())) {
            if (!QUALIFIERS.contains(request.qualifier()
                                            .trim())) {
                return "Nieznany znak wyniku „%s”. Dozwolone: < lub >".formatted(request.qualifier()
                                                                                       .trim());
            }
            if (request.value() == null) {
                return "Znak < lub > wymaga wartości liczbowej";
            }
        }
        if (type == HealthRecordType.CUSTOM) {
            if (blank(request.name())) {
                return "Podaj nazwę badania";
            }
            if (request.name()
                       .trim()
                       .length() > MAX_NAME) {
                return "Nazwa badania może mieć najwyżej " + MAX_NAME + " znaków";
            }
            if (request.value() == null && blank(request.textValue())) {
                return "Podaj wynik: liczbę albo opis";
            }
            if (request.textValue() != null && request.textValue()
                                                      .trim()
                                                      .length() > MAX_TEXT) {
                return "Opis wyniku może mieć najwyżej " + MAX_TEXT + " znaków";
            }
            return null;
        }
        if (!blank(request.textValue())) {
            return "Opis wyniku tylko dla badania spoza katalogu (CUSTOM)";
        }
        if (request.value() == null) {
            return type.isValueRequired() ? "Brak wartości dla " + type : null;
        }
        Double value = storedValue(type, request);
        if (value == null) {
            return "Nieznana jednostka „%s” dla %s. Dozwolone: %s".formatted(request.unit()
                                                                              .trim(), type.getLabel(),
                                                                       String.join(", ",
                                                                                   HealthRecordUnits.units(type)));
        }
        if (type.getMin() != null && (value < type.getMin() || value > type.getMax())) {
            return "Wynik %s poza zakresem %s–%s %s".formatted(type.getLabel(), fmt(type.getMin()), fmt(type.getMax()),
                                                              type.getDefaultUnit());
        }
        return null;
    }

    /**
     * A catalog result in the type's stored unit (converted from an accepted alternative unit); null for an unknown
     * unit. {@code CUSTOM} keeps its value as sent.
     */
    private static Double storedValue(HealthRecordType type, HealthRecordRequest request) {
        if (request.value() == null || !type.isCatalog()) {
            return request.value();
        }
        return HealthRecordUnits.toStored(type, request.value(), request.unit())
                                .orElse(null);
    }

    private static String fmt(double v) {
        return v == Math.rint(v) ? String.valueOf((long) v) : String.valueOf(v);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /**
     * A stored result for the history table; {@code label} is the Polish name of the type (the user's name for
     * {@code CUSTOM}), {@code date} is YYYY-MM-DD, {@code textValue} is a custom test's text result, {@code qualifier}
     * is "&gt;" or "&lt;" for a bound ({@code value} is the bound).
     */
    public record HealthRecordResponse(UUID id, String type, String label, Double value, String unit, String date,
                                       String note, String name, String textValue, String qualifier) {
        static HealthRecordResponse of(HealthRecord r) {
            return new HealthRecordResponse(r.getId(), r.getType()
                                                        .name(), r.displayLabel(), r.getValue(), r.getUnit(),
                                            r.getDate() == null ? null : r.getDate()
                                                                          .toString(), r.getNote(), r.getName(),
                                            r.getTextValue(), r.getQualifier());
        }
    }

    /**
     * Checks the web form offers now: picked by the latest report ({@code checksToRecord}), HbA1c always, the default
     * list before any report picked checks. Saving works for every catalog type, offered or not.
     */
    @GetMapping("/types")
    public List<HealthRecordTypeService.TypeView> types() {
        return typeService.formTypes();
    }

    /** Every check a report can ask for, with how often and why (web table "Katalog badań"). */
    @GetMapping("/catalog")
    public List<HealthRecordTypeService.CatalogEntry> catalog() {
        return typeService.catalog();
    }

    /** All results, newest first (history table in the web UI). */
    @GetMapping
    public List<HealthRecordResponse> list() {
        return repository.findAllByOrderByDateDesc()
                         .stream()
                         .filter(r -> r.getType() != null)
                         .map(HealthRecordResponse::of)
                         .toList();
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        if (!repository.existsById(id)) {
            return ResponseEntity.notFound()
                                 .build();
        }
        repository.deleteById(id);
        log.info("Usunięto wynik badania {}", id);
        return ResponseEntity.noContent()
                             .build();
    }
}
