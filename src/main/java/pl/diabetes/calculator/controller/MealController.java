package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import pl.diabetes.calculator.model.entity.UnexpectedQuery;
import pl.diabetes.calculator.photo.capture.PhotoCaptureRecorder;
import pl.diabetes.calculator.repository.UnexpectedQueryRepository;
import pl.diabetes.calculator.service.MealEditService;
import pl.diabetes.calculator.service.MealService;
import pl.diabetes.calculator.service.SnackSignalService;

import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

@RestController
@RequestMapping("/meal")
@RequiredArgsConstructor
@Slf4j
public class MealController {

    private final MealService mealService;
    private final MealEditService mealEditService;
    private final SnackSignalService snackSignalService;
    private final UnexpectedQueryRepository unexpectedQueryRepository;
    private final PhotoCaptureRecorder photoCaptureRecorder;

    @PostMapping("/custom")
    public ResponseEntity<String> addCustomMeal(@RequestParam(required = false) String name, @RequestParam Integer carbs,
                                                @RequestParam(required = false) Integer energy,
                                                @RequestParam(required = false) Integer fat,
                                                @RequestParam(required = false) Integer protein,
                                                @RequestParam(required = false) String estimateRequestId) {
        String reply = mealService.addCustomMeal(name, carbs, energy, fat, protein);
        // links the meal to the photo estimate it came from, for the benchmark data set only
        photoCaptureRecorder.recordConfirmed(estimateRequestId, name, carbs, energy, fat, protein);
        return ResponseEntity.ok(reply);
    }

    /**
     * A small snack signalled from the watch: approximate carbs (1-30 g, at most 30 g of signals in 60 min) and an
     * optional glycemic index {@code gi} 1-3 (wysoki, średni, niski IG); docs §8.5.
     */
    @PostMapping(value = "/snack-signal", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> addSnackSignal(@RequestParam int grams, @RequestParam(required = false) Integer gi) {
        return ResponseEntity.ok(snackSignalService.add(grams, gi));
    }

    @GetMapping
    public ResponseEntity<String> getMealList() {
        return ResponseEntity.ok(mealService.getMealList());
    }

    /** What "undo" would remove now: {@code {"foods": ["• 2 kromki chleb", ...]}}, an empty list when nothing. */
    @GetMapping("/last")
    public java.util.Map<String, List<String>> getLastMeal() {
        return java.util.Map.of("foods", mealService.lastMealPreview());
    }

    @DeleteMapping("/last")
    public ResponseEntity<String> undoLastMeal() {
        return ResponseEntity.ok(mealService.undoLastMeal());
    }

    /** Foods added by the calculator in the last 24 h, newest first. */
    @GetMapping("/recent")
    public List<MealEditService.RecentMeal> getRecentMeals() {
        return mealEditService.getRecent();
    }

    /** Deletes one food (history, Nightscout, open meal). Errors are plain text: 404 unknown, 502 Nightscout. */
    @DeleteMapping("/{id}")
    public ResponseEntity<?> deleteMeal(@PathVariable UUID id) {
        return edit(() -> mealEditService.delete(id));
    }

    /** Sets the eaten percent of the food as added (1–300). Errors are plain text: 400, 404, 502 Nightscout. */
    @PutMapping("/{id}/percent")
    public ResponseEntity<?> setConsumedPercent(@PathVariable UUID id, @RequestParam int value) {
        return edit(() -> mealEditService.setConsumedPercent(id, value));
    }

    /** Adds the food again {@code times} times (1–20) as it is now, e.g. 3 x 40%. Errors as above. */
    @PostMapping("/{id}/repeat")
    public ResponseEntity<?> repeatMeal(@PathVariable UUID id, @RequestParam int times) {
        return edit(() -> mealEditService.repeat(id, times));
    }

    /**
     * Adds the last added food again ("Powtórz posiłek"). Plain text like undo: the reply of an added meal, or the
     * reason nothing was added (no last meal, or it had several foods), always 200 so the voice reply shows it.
     */
    @PostMapping(value = "/repeat-last", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> repeatLastMeal() {
        try {
            return ResponseEntity.ok(mealEditService.repeatLast());
        } catch (IllegalStateException e) {
            log.error("Repeat of the last meal failed", e);
            return ResponseEntity.status(502)
                                 .body(e.getMessage());
        }
    }

    private ResponseEntity<?> edit(java.util.function.Supplier<MealEditService.EditResult> action) {
        try {
            return ResponseEntity.ok(action.get());
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                                 .body(e.getMessage());
        } catch (NoSuchElementException e) {
            return ResponseEntity.status(404)
                                 .body(e.getMessage());
        } catch (IllegalStateException e) {
            log.error("Meal change failed in Nightscout", e);
            return ResponseEntity.status(502)
                                 .body(e.getMessage());
        }
    }

    @PostMapping("/unexpected/{query}")
    public ResponseEntity<Void> addUnexpectedQuery(@PathVariable String query) {
        unexpectedQueryRepository.save(new UnexpectedQuery(query));
        return ResponseEntity.ok()
                             .build();
    }
}