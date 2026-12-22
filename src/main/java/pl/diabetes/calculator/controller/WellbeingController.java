package pl.diabetes.calculator.controller;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.model.entity.WellbeingCheckin;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.health.WellbeingCodes;
import pl.diabetes.calculator.repository.WellbeingCheckinRepository;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * "Samopoczucie": the weekly wellbeing check-in, one per calendar week (Monday-Sunday), editable for
 * {@link #EDITABLE_WEEKS} weeks back. The web UI asks for its PIN (checked in the browser only, as for the other
 * pages). Both AI reports read the check-ins.
 */
@RestController
@RequestMapping("/wellbeing")
@Slf4j
public class WellbeingController {

    static final int EDITABLE_WEEKS = 12;
    static final int MAX_NOTE = 500;

    private final WellbeingCheckinRepository repository;
    private final Supplier<LocalDate> today;

    @Autowired
    public WellbeingController(WellbeingCheckinRepository repository, ReportProperties properties) {
        this(repository, () -> LocalDate.now(properties.zoneId()));
    }

    WellbeingController(WellbeingCheckinRepository repository, Supplier<LocalDate> today) {
        this.repository = repository;
        this.today = today;
    }

    public record CheckinRequest(List<Integer> who5, Integer stress, Integer energy, Integer sleepQuality,
                                 Integer diabetesBurden, List<String> distressSources, List<String> tags,
                                 List<LocalDate> worseDays, String note) {
    }

    public record CheckinResponse(String weekStart, String weekEnd, List<Integer> who5, int who5Score, Integer stress,
                                  Integer energy, Integer sleepQuality, Integer diabetesBurden,
                                  List<String> distressSources, List<String> tags, List<String> worseDays,
                                  String note) {
        static CheckinResponse of(WellbeingCheckin c) {
            return new CheckinResponse(c.getWeekStart()
                                        .toString(), c.weekEnd()
                                                      .toString(), c.getWho5(), c.who5Score(), c.getStress(),
                                       c.getEnergy(), c.getSleepQuality(), c.getDiabetesBurden(),
                                       c.getDistressSources(), c.getTags(), c.getWorseDays()
                                                                             .stream()
                                                                             .map(LocalDate::toString)
                                                                             .toList(), c.getNote());
        }
    }

    static LocalDate monday(LocalDate day) {
        return day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
    }

    /** The latest {@code weeks} weeks (1-52) up to the current one, newest first. */
    @GetMapping
    public List<CheckinResponse> list(@RequestParam(defaultValue = "12") int weeks) {
        int n = Math.max(1, Math.min(52, weeks));
        LocalDate current = monday(today.get());
        return repository.findAllByWeekStartBetweenOrderByWeekStartDesc(current.minusWeeks(n), current)
                         .stream()
                         .map(CheckinResponse::of)
                         .toList();
    }

    @GetMapping("/{weekStart}")
    public ResponseEntity<CheckinResponse> get(
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
        return repository.findByWeekStart(weekStart)
                         .map(c -> ResponseEntity.ok(CheckinResponse.of(c)))
                         .orElse(ResponseEntity.notFound()
                                               .build());
    }

    /** Creates or overwrites the week's check-in. */
    @PutMapping("/{weekStart}")
    public ResponseEntity<?> put(@PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart,
                                 @RequestBody CheckinRequest request) {
        String error = validate(weekStart, request, today.get());
        if (error != null) {
            return ResponseEntity.badRequest()
                                 .body(error);
        }
        Optional<WellbeingCheckin> existing = repository.findByWeekStart(weekStart);
        WellbeingCheckin c = existing.orElseGet(WellbeingCheckin::new);
        c.setWeekStart(weekStart);
        c.setWho5(new ArrayList<>(request.who5()));
        c.setStress(request.stress());
        c.setEnergy(request.energy());
        c.setSleepQuality(request.sleepQuality());
        c.setDiabetesBurden(request.diabetesBurden());
        c.setDistressSources(distinct(request.distressSources()));
        c.setTags(distinct(request.tags()));
        c.setWorseDays(request.worseDays() == null ? new ArrayList<>()
                               : new ArrayList<>(request.worseDays()
                                                        .stream()
                                                        .distinct()
                                                        .sorted()
                                                        .toList()));
        c.setNote(request.note() == null || request.note()
                                                   .isBlank() ? null : request.note()
                                                                              .trim());
        if (existing.isPresent()) {
            c.setUpdatedAt(Instant.now());
        }
        WellbeingCheckin saved = repository.save(c);
        log.info("Samopoczucie: {} tydzień {} (WHO-5 {})", existing.isPresent() ? "zmieniono" : "dodano",
                 weekStart, saved.who5Score());
        return ResponseEntity.ok(CheckinResponse.of(saved));
    }

    @DeleteMapping("/{weekStart}")
    public ResponseEntity<Void> delete(
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate weekStart) {
        Optional<WellbeingCheckin> found = repository.findByWeekStart(weekStart);
        if (found.isEmpty()) {
            return ResponseEntity.notFound()
                                 .build();
        }
        repository.delete(found.get());
        log.info("Samopoczucie: usunięto tydzień {}", weekStart);
        return ResponseEntity.noContent()
                             .build();
    }

    /** @return null when valid, else a Polish message */
    static String validate(LocalDate weekStart, CheckinRequest r, LocalDate today) {
        if (weekStart == null || weekStart.getDayOfWeek() != DayOfWeek.MONDAY) {
            return "Tydzień musi zaczynać się w poniedziałek";
        }
        LocalDate current = monday(today);
        if (weekStart.isAfter(current)) {
            return "Nie można wypełnić tygodnia z przyszłości";
        }
        if (weekStart.isBefore(current.minusWeeks(EDITABLE_WEEKS))) {
            return "Można wypełnić najwyżej " + EDITABLE_WEEKS + " tygodni wstecz";
        }
        if (r == null || r.who5() == null || r.who5()
                                              .size() != 5 || r.who5()
                                                               .stream()
                                                               .anyMatch(v -> v == null || v < 0 || v > 5)) {
            return "Odpowiedz na wszystkie 5 pytań WHO-5 (0-5)";
        }
        String slider = slider("stres", r.stress());
        if (slider == null) {
            slider = slider("energia", r.energy());
        }
        if (slider == null) {
            slider = slider("jakość snu", r.sleepQuality());
        }
        if (slider == null) {
            slider = slider("obciążenie cukrzycą", r.diabetesBurden());
        }
        if (slider != null) {
            return slider;
        }
        if (r.distressSources() != null && !WellbeingCodes.DISTRESS.keySet()
                                                                   .containsAll(r.distressSources())) {
            return "Nieznane źródło stresu cukrzycowego";
        }
        if (r.tags() != null && !WellbeingCodes.TAGS.keySet()
                                                    .containsAll(r.tags())) {
            return "Nieznane wydarzenie";
        }
        if (r.worseDays() != null && r.worseDays()
                                      .stream()
                                      .anyMatch(d -> d == null || d.isBefore(weekStart) || d.isAfter(
                                              weekStart.plusDays(6)))) {
            return "Gorsze dni muszą należeć do wybranego tygodnia";
        }
        if (r.note() != null && r.note()
                                 .trim()
                                 .length() > MAX_NOTE) {
            return "Notatka może mieć najwyżej " + MAX_NOTE + " znaków";
        }
        return null;
    }

    private static String slider(String name, Integer value) {
        return value == null || value < 0 || value > 10 ? "Oceń „" + name + "” w skali 0-10" : null;
    }

    private static List<String> distinct(List<String> codes) {
        return codes == null ? new ArrayList<>() : new ArrayList<>(codes.stream()
                                                                        .distinct()
                                                                        .toList());
    }
}
