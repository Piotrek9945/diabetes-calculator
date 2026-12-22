package pl.diabetes.calculator.bolus;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.client.HomeAssistantReadClient;
import pl.diabetes.calculator.client.HomeAssistantReadClient.State;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Steps of the last hour for the meal bolus, from the phone's Health Connect daily steps sensor in Home Assistant
 * ({@code meal-bolus.steps-entity}, a running total that starts again at midnight). Null when switched off, not
 * configured, stale or unreadable: the dose then has no activity term.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class StepsService {

    static final Duration WINDOW = Duration.ofHours(1);

    private final HomeAssistantReadClient homeAssistant;
    private final MealBolusProperties properties;

    public Integer stepsLastHour(Instant now) {
        if (!properties.isActivityEnabled()) {
            return null;
        }
        if (!homeAssistant.isConfigured()) {
            log.info("Meal bolus: no steps, Home Assistant is not configured (home-assistant.url, HA_TOKEN)");
            return null;
        }
        try {
            String entity = properties.getStepsEntity();
            State current = homeAssistant.state(entity);
            if (number(current.state()) == null
                    || Duration.between(current.time(), now)
                               .toMinutes() > properties.getStepsMaxAgeMinutes()) {
                log.info("Meal bolus: steps sensor {} is stale or unavailable ({} at {})", entity, current.state(),
                         current.time());
                return null;
            }
            List<State> history = homeAssistant.history(entity, now.minus(WINDOW)
                                                                   .minus(Duration.ofMinutes(10)), now);
            Integer steps = steps(history, current, now);
            if (steps == null) {
                log.info("Meal bolus: steps sensor {} has no value from an hour ago", entity);
            }
            return steps;
        } catch (RuntimeException e) {
            log.warn("Meal bolus: steps from Home Assistant failed: {}", e.getMessage());
            return null;
        }
    }

    /**
     * Steps from {@code now − 1 h} to the current report: the increments of the running total, where a drop (midnight)
     * starts again from 0. Null without a numeric value at or before the hour's start.
     */
    static Integer steps(List<State> history, State current, Instant now) {
        Instant start = now.minus(WINDOW);
        Double previous = null;
        double steps = 0;
        boolean started = false;
        for (State s : concat(history, current)) {
            Double value = number(s.state());
            if (value == null) {
                continue;
            }
            if (!s.time()
                  .isAfter(start)) {
                previous = value;
                started = true;
                continue;
            }
            if (!started) {
                return null;
            }
            steps += value >= previous ? value - previous : value;
            previous = value;
        }
        return started ? (int) Math.round(steps) : null;
    }

    private static List<State> concat(List<State> history, State current) {
        List<State> all = new java.util.ArrayList<>(history);
        all.add(current);
        return all;
    }

    static Double number(String state) {
        try {
            return Double.parseDouble(state);
        } catch (RuntimeException e) {
            return null;
        }
    }
}
