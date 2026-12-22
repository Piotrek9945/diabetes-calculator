package pl.diabetes.calculator.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.bolus.MealChangeSignal;

import java.util.Map;

/** Long poll for the patched AndroidAPS: answers when a meal changed, so the dose on the watch is refreshed at once. */
@RestController
@RequestMapping("/bolus")
public class MealChangesController {

    static final long MAX_WAIT_SECONDS = 55;

    private final MealChangeSignal signal;

    public MealChangesController(MealChangeSignal signal) {
        this.signal = signal;
    }

    /**
     * @param since the version the client knows; without it (or with an old one) the reply is immediate
     * @param waitSeconds how long to wait for a change, at most {@value #MAX_WAIT_SECONDS}
     */
    @GetMapping("/changes")
    public Map<String, Long> changes(@RequestParam(required = false) Long since,
                                     @RequestParam(defaultValue = "50") long waitSeconds) throws InterruptedException {
        long wait = Math.max(0, Math.min(waitSeconds, MAX_WAIT_SECONDS));
        long known = since == null ? Long.MIN_VALUE : since;
        return Map.of("version", signal.awaitChange(known, wait * 1000));
    }
}
