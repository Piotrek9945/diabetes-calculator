package pl.diabetes.calculator.equivalent.calculator;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;
import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;
import pl.diabetes.calculator.helpers.NumberUtil;

import java.util.Optional;

/**
 * Turns a meal's WBT into the extended carbs entry for AndroidAPS (docs §8.2, AD-15).
 * <p>
 * AAPS (Oref1) drains all carbs on board through one shared rate, at least min_5m_carbimpact (about 20 g/h here) when
 * BG does not rise. Pańkowska's full 10 g per WBT, sent 30 min after the meal, kept COB high for hours and the loop
 * gave SMB for carbs that were not there. So only a part of the WBT is sent, it starts after the meal's own carbs
 * ({@code startDelay}) and is spread like Pańkowska's extended bolus: 2 h + 1 h per WBT, at least 3 h, at most 6 h.
 * The part depends on the meal ({@link WbtEcarbsProperties#factorFor}): 50% for 2 WBT with enough carbs (Trio's FPU
 * default), more for bigger meals (fat and protein act more than linearly) and for meals with few carbs (protein
 * without carbs raises glucose more, and there is no carb bolus whose tail covers part of it).
 */
@Component
@RequiredArgsConstructor
public class ExtendedCarbsPlanner {

    private final WbtEcarbsProperties properties;

    /**
     * @param equivalent the meal's WBT
     * @param carbs      the meal's carbs (g), sent at once
     */
    public Optional<ExtendedCarbsPlan> plan(ProteinFatEquivalent equivalent, double carbs) {
        double wbt = equivalent.getEquivalent();
        if (properties.getFactor() <= 0 || wbt < properties.getMinWbt()) {
            return Optional.empty();
        }
        double factor = properties.factorFor(wbt, carbs);
        int grams = NumberUtil.roundToInt(equivalent.getGrams() * factor);
        if (grams < 1) {
            return Optional.empty();
        }
        int minimum = properties.getBaseMinutes() + properties.getMinutesPerWbt();
        int duration = NumberUtil.roundToInt(properties.getBaseMinutes() + properties.getMinutesPerWbt() * wbt);
        duration = Math.min(Math.max(duration, minimum), properties.getMaxMinutes());
        return Optional.of(new ExtendedCarbsPlan(grams, properties.getStartDelay(), duration,
                                                 NumberUtil.roundToInt(factor * 100), wbt));
    }
}
