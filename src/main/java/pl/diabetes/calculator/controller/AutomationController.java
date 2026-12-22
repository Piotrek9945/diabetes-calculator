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
import pl.diabetes.calculator.model.entity.Automation;
import pl.diabetes.calculator.repository.AutomationRepository;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * "Automatyzacje": the AndroidAPS automations the user has switched on, as periods (start and end, no log of runs).
 * AAPS does not send them to Nightscout, so the user enters them; both reports pass the active ones to the AI. The
 * web UI asks for its PIN before every write (checked in the browser only, as for the other pages).
 */
@RestController
@RequestMapping("/automation")
@RequiredArgsConstructor
@Slf4j
public class AutomationController {

    static final int MAX_NAME = 100;
    static final int MAX_RULE = 1000;

    private final AutomationRepository repository;

    /** @param since default: today */
    public record AutomationRequest(String name, String rule, LocalDate since, String note) {
    }

    public record AutomationResponse(UUID id, String name, String rule, String since, String until, boolean active,
                                     String note) {
        static AutomationResponse of(Automation a) {
            return new AutomationResponse(a.getId(), a.getName(), a.getRule(), str(a.getSince()), str(a.getUntil()),
                                          a.activeNow(), a.getNote());
        }
    }

    public record StopRequest(LocalDate until) {
    }

    /** @param since first day of the new rule; the old period ends the day before */
    public record ChangeRequest(String rule, LocalDate since) {
    }

    /** Active first, then by start, newest first. */
    @GetMapping
    public List<AutomationResponse> list() {
        return repository.findAllByOrderBySinceDesc()
                         .stream()
                         .sorted(Comparator.comparing((Automation a) -> !a.activeNow()))
                         .map(AutomationResponse::of)
                         .toList();
    }

    @PostMapping
    public ResponseEntity<?> add(@RequestBody AutomationRequest request) {
        String error = validate(request);
        if (error != null) {
            return ResponseEntity.badRequest()
                                 .body(error);
        }
        Automation a = new Automation();
        a.setName(request.name()
                         .trim());
        a.setRule(request.rule()
                         .trim());
        a.setSince(request.since() == null ? LocalDate.now() : request.since());
        a.setNote(trim(request.note()));
        a.setActive(true);
        Automation saved = repository.save(a);
        log.info("Dodano automatyzację {} od {}", saved.getName(), saved.getSince());
        return ResponseEntity.status(HttpStatus.CREATED)
                             .body(AutomationResponse.of(saved));
    }

    static String validate(AutomationRequest r) {
        if (r == null || blank(r.name())) {
            return "Podaj nazwę";
        }
        if (r.name()
             .trim()
             .length() > MAX_NAME) {
            return "Nazwa może mieć najwyżej " + MAX_NAME + " znaków";
        }
        if (blank(r.rule())) {
            return "Opisz regułę: warunek i akcję";
        }
        if (r.rule()
             .trim()
             .length() > MAX_RULE) {
            return "Reguła może mieć najwyżej " + MAX_RULE + " znaków";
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
        Optional<Automation> found = repository.findById(id);
        if (found.isEmpty()) {
            return ResponseEntity.notFound()
                                 .build();
        }
        Automation a = found.get();
        LocalDate until = request == null || request.until() == null ? LocalDate.now() : request.until();
        if (a.getSince() != null && until.isBefore(a.getSince())) {
            return ResponseEntity.badRequest()
                                 .body("Data zakończenia przed rozpoczęciem");
        }
        a.setUntil(until);
        a.setActive(false);
        repository.save(a);
        log.info("Zakończono automatyzację {} {}", a.getName(), until);
        return ResponseEntity.ok(AutomationResponse.of(a));
    }

    /** New rule from {@code since} (default today): the old period ends the day before, a new one starts. */
    @PostMapping("/{id}/change")
    public ResponseEntity<?> change(@PathVariable UUID id, @RequestBody ChangeRequest request) {
        Optional<Automation> found = repository.findById(id);
        if (found.isEmpty()) {
            return ResponseEntity.notFound()
                                 .build();
        }
        if (request == null || blank(request.rule())) {
            return ResponseEntity.badRequest()
                                 .body("Opisz regułę: warunek i akcję");
        }
        if (request.rule()
                   .trim()
                   .length() > MAX_RULE) {
            return ResponseEntity.badRequest()
                                 .body("Reguła może mieć najwyżej " + MAX_RULE + " znaków");
        }
        Automation old = found.get();
        LocalDate since = request.since() == null ? LocalDate.now() : request.since();
        if (old.getSince() != null && !since.isAfter(old.getSince())) {
            return ResponseEntity.badRequest()
                                 .body("Nowa reguła musi zacząć się po " + old.getSince());
        }
        old.setUntil(since.minusDays(1));
        old.setActive(false);
        repository.save(old);
        Automation next = new Automation();
        next.setName(old.getName());
        next.setRule(request.rule()
                            .trim());
        next.setSince(since);
        next.setNote(old.getNote());
        next.setActive(true);
        Automation saved = repository.save(next);
        log.info("Zmieniono regułę automatyzacji {} od {}", saved.getName(), since);
        return ResponseEntity.ok(AutomationResponse.of(saved));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        if (!repository.existsById(id)) {
            return ResponseEntity.notFound()
                                 .build();
        }
        repository.deleteById(id);
        log.info("Usunięto automatyzację {}", id);
        return ResponseEntity.noContent()
                             .build();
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
