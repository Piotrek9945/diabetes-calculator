package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.service.DayStatisticsService;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;

/** "Statystyki" in the phone app: the meals of one day of the table. */
@RestController
@RequiredArgsConstructor
public class StatisticsController {

    private final DayStatisticsService dayStatisticsService;

    /** Meals of the local day (YYYY-MM-DD) from Nightscout, oldest first. 400 with a Polish text for a bad date. */
    @GetMapping("/statistics/day/{date}")
    public ResponseEntity<?> getMealsOfDay(@PathVariable String date) {
        LocalDate day;
        try {
            day = LocalDate.parse(date);
        } catch (DateTimeParseException e) {
            return ResponseEntity.badRequest()
                                 .body("Nieprawidłowa data: " + date);
        }
        return ResponseEntity.ok(dayStatisticsService.mealsOfDay(day));
    }
}
