package pl.diabetes.calculator.controller;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.bolus.BolusNow;
import pl.diabetes.calculator.bolus.MealBolusService;
import pl.diabetes.calculator.bolus.MealsSinceBolus;

import java.time.Clock;

/** The dose to give now for watch faces and widgets (the patched AAPS sends it to the AAPS (Custom) watch face). */
@RestController
@RequestMapping("/bolus")
public class BolusController {

    private final MealBolusService mealBolusService;
    private final MealsSinceBolus mealsSinceBolus;
    private final Clock clock;

    @Autowired
    public BolusController(MealBolusService mealBolusService, MealsSinceBolus mealsSinceBolus) {
        this(mealBolusService, mealsSinceBolus, Clock.systemUTC());
    }

    BolusController(MealBolusService mealBolusService, MealsSinceBolus mealsSinceBolus, Clock clock) {
        this.mealBolusService = mealBolusService;
        this.mealsSinceBolus = mealsSinceBolus;
        this.clock = clock;
    }

    /** Read-only (nothing is logged in {@code meal_bolus}); see {@link BolusNow}. */
    @GetMapping("/now")
    public BolusNow now() {
        return BolusNow.of(mealBolusService.propose(), mealsSinceBolus.minDose(), clock.instant());
    }
}
