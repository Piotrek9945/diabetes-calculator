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
import pl.diabetes.calculator.model.entity.Supplement;
import pl.diabetes.calculator.model.entity.SupplementDecision;
import pl.diabetes.calculator.report.SupplementRecommendationService;
import pl.diabetes.calculator.repository.SupplementDecisionRepository;
import pl.diabetes.calculator.repository.SupplementRepository;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * "Suplementy i leki": periods of taking a supplement or medication (start and end only, no daily log), and the
 * user's decisions on the monthly report's recommendations. The monthly report reads both. The web UI asks for its
 * PIN before every write (checked in the browser only, as for the other pages).
 */
@RestController
@RequestMapping("/supplement")
@RequiredArgsConstructor
@Slf4j
public class SupplementController {

    static final int MAX_NAME = 100;
    static final Set<String> KINDS = Set.of(Supplement.SUPPLEMENT, Supplement.MEDICATION);
    static final Set<String> DECISIONS = Set.of(SupplementDecision.TAKING, SupplementDecision.DECLINED,
                                                SupplementDecision.LATER);

    private final SupplementRepository repository;
    private final SupplementDecisionRepository decisionRepository;
    private final SupplementRecommendationService recommendationService;

    /**
     * @param kind   SUPPLEMENT (default) or MEDICATION
     * @param dose   amount per day in {@code unit}; may be null
     * @param since  default: today
     * @param source default: "własny"
     */
    public record SupplementRequest(String kind, String name, Double dose, String unit, String routine,
                                    LocalDate since, String note, String source) {
    }

    /** An item for the web page; {@code monthsTaken} up to the end or today. */
    public record SupplementResponse(UUID id, String kind, String name, Double dose, String unit, String routine,
                                     String since, String until, boolean active, String note, String source,
                                     long monthsTaken) {
        static SupplementResponse of(Supplement s, LocalDate today) {
            return new SupplementResponse(s.getId(), s.getKind(), s.getName(), s.getDose(), s.getUnit(),
                                          s.getRoutine(), str(s.getSince()), str(s.getUntil()),
                                          s.isActive() && s.getUntil() == null, s.getNote(), s.getSource(),
                                          s.monthsTaken(today));
        }
    }

    public record StopRequest(LocalDate until) {
    }

    /** @param since first day of the new dose; the old period ends the day before */
    public record DoseChangeRequest(Double dose, String unit, String routine, LocalDate since) {
    }

    public record DecisionRequest(String name, String decision, String reason, UUID supplementId) {
    }

    /** Active first, then by start, newest first. */
    @GetMapping
    public List<SupplementResponse> list() {
        LocalDate today = LocalDate.now();
        return repository.findAllByOrderBySinceDesc()
                         .stream()
                         .sorted(Comparator.comparing((Supplement s) -> !(s.isActive() && s.getUntil() == null)))
                         .map(s -> SupplementResponse.of(s, today))
                         .toList();
    }

    @PostMapping
    public ResponseEntity<?> add(@RequestBody SupplementRequest request) {
        String error = validate(request);
        if (error != null) {
            return ResponseEntity.badRequest()
                                 .body(error);
        }
        Supplement s = new Supplement();
        s.setKind(request.kind() == null || request.kind()
                                                   .isBlank() ? Supplement.SUPPLEMENT : request.kind()
                                                                                               .trim()
                                                                                               .toUpperCase());
        s.setName(request.name()
                         .trim());
        s.setDose(request.dose());
        s.setUnit(trim(request.unit()));
        s.setRoutine(trim(request.routine()));
        s.setSince(request.since() == null ? LocalDate.now() : request.since());
        s.setNote(trim(request.note()));
        s.setSource(blank(request.source()) ? Supplement.OWN : request.source()
                                                                     .trim());
        s.setActive(true);
        Supplement saved = repository.save(s);
        log.info("Dodano suplement/lek {} od {}", saved.getName(), saved.getSince());
        return ResponseEntity.status(HttpStatus.CREATED)
                             .body(SupplementResponse.of(saved, LocalDate.now()));
    }

    static String validate(SupplementRequest r) {
        if (r == null || blank(r.name())) {
            return "Podaj nazwę";
        }
        if (r.name()
             .trim()
             .length() > MAX_NAME) {
            return "Nazwa może mieć najwyżej " + MAX_NAME + " znaków";
        }
        if (!blank(r.kind()) && !KINDS.contains(r.kind()
                                                 .trim()
                                                 .toUpperCase())) {
            return "Rodzaj: SUPPLEMENT albo MEDICATION";
        }
        if (r.dose() != null && r.dose() <= 0) {
            return "Dawka musi być większa od zera";
        }
        if (r.since() != null && r.since()
                                  .isAfter(LocalDate.now())) {
            return "Data rozpoczęcia nie może być w przyszłości";
        }
        return null;
    }

    /** Ends the period ({@code until} default today). */
    @PostMapping("/{id}/stop")
    public ResponseEntity<?> stop(@PathVariable UUID id, @RequestBody(required = false) StopRequest request) {
        Optional<Supplement> found = repository.findById(id);
        if (found.isEmpty()) {
            return ResponseEntity.notFound()
                                 .build();
        }
        Supplement s = found.get();
        LocalDate until = request == null || request.until() == null ? LocalDate.now() : request.until();
        if (s.getSince() != null && until.isBefore(s.getSince())) {
            return ResponseEntity.badRequest()
                                 .body("Data zakończenia przed rozpoczęciem");
        }
        s.setUntil(until);
        s.setActive(false);
        repository.save(s);
        log.info("Zakończono {} {}", s.getName(), until);
        return ResponseEntity.ok(SupplementResponse.of(s, LocalDate.now()));
    }

    /** New dose from {@code since} (default today): the old period ends the day before, a new one starts. */
    @PostMapping("/{id}/dose-change")
    public ResponseEntity<?> changeDose(@PathVariable UUID id, @RequestBody DoseChangeRequest request) {
        Optional<Supplement> found = repository.findById(id);
        if (found.isEmpty()) {
            return ResponseEntity.notFound()
                                 .build();
        }
        Supplement old = found.get();
        LocalDate since = request.since() == null ? LocalDate.now() : request.since();
        if (old.getSince() != null && !since.isAfter(old.getSince())) {
            return ResponseEntity.badRequest()
                                 .body("Nowa dawka musi zacząć się po " + old.getSince());
        }
        if (request.dose() != null && request.dose() <= 0) {
            return ResponseEntity.badRequest()
                                 .body("Dawka musi być większa od zera");
        }
        old.setUntil(since.minusDays(1));
        old.setActive(false);
        repository.save(old);
        Supplement next = new Supplement();
        next.setKind(old.getKind());
        next.setName(old.getName());
        next.setDose(request.dose());
        next.setUnit(blank(request.unit()) ? old.getUnit() : request.unit()
                                                                    .trim());
        next.setRoutine(blank(request.routine()) ? old.getRoutine() : request.routine()
                                                                             .trim());
        next.setSince(since);
        next.setNote(old.getNote());
        next.setSource(old.getSource());
        next.setActive(true);
        Supplement saved = repository.save(next);
        log.info("Zmieniono dawkę {} od {}", saved.getName(), since);
        return ResponseEntity.ok(SupplementResponse.of(saved, LocalDate.now()));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        if (!repository.existsById(id)) {
            return ResponseEntity.notFound()
                                 .build();
        }
        repository.deleteById(id);
        log.info("Usunięto suplement/lek {}", id);
        return ResponseEntity.noContent()
                             .build();
    }

    /** The latest monthly report's supplement items with the user's decisions; 204 without any. */
    @GetMapping("/recommendations")
    public ResponseEntity<SupplementRecommendationService.Recommendations> recommendations() {
        return recommendationService.latest()
                                    .map(ResponseEntity::ok)
                                    .orElse(ResponseEntity.noContent()
                                                          .build());
    }

    /**
     * Takes it, declined it or later; a new decision on the same item replaces the old one. Answers the stored
     * decision as JSON ({@code decision, reason, date}).
     */
    @PostMapping("/recommendations/{reportId}/decision")
    public ResponseEntity<?> decide(@PathVariable UUID reportId, @RequestBody DecisionRequest request) {
        if (request == null || blank(request.name())) {
            return ResponseEntity.badRequest()
                                 .body("Podaj nazwę zalecenia");
        }
        String decision = request.decision() == null ? "" : request.decision()
                                                                   .trim()
                                                                   .toUpperCase();
        if (!DECISIONS.contains(decision)) {
            return ResponseEntity.badRequest()
                                 .body("Decyzja: TAKING, DECLINED albo LATER");
        }
        SupplementDecision d = decisionRepository.findFirstByReportIdAndRecommendationNameIgnoreCase(
                                                         reportId, request.name()
                                                                          .trim())
                                                 .orElseGet(SupplementDecision::new);
        d.setReportId(reportId);
        d.setRecommendationName(request.name()
                                       .trim());
        d.setNutrient(recommendationService.nutrientOf(reportId, request.name()
                                                                         .trim())
                                           .orElse(d.getNutrient()));
        d.setDecision(decision);
        d.setReason(trim(request.reason()));
        d.setDate(LocalDate.now());
        d.setSupplementId(request.supplementId());
        decisionRepository.save(d);
        log.info("Decyzja {} dla zalecenia {}", decision, d.getRecommendationName());
        return ResponseEntity.ok(new SupplementRecommendationService.Decision(d.getDecision(), d.getReason(),
                                                                              str(d.getDate())));
    }

    private static String str(LocalDate d) {
        return d == null ? null : d.toString();
    }

    private static String trim(String s) {
        return blank(s) ? null : s.trim();
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
