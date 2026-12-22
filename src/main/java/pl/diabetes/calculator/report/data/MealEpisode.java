package pl.diabetes.calculator.report.data;

import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;

import java.util.List;

/**
 * A meal: carb treatments that start within {@link MealEpisodeBuilder#CLUSTER} of the first one.
 *
 * @param immediateCarbs carbs logged without duration (g)
 * @param extendedCarbs  extended carbs, e.g. WBT from the calculator (g)
 * @param extendedMinutes the longest extended carbs duration
 * @param extendedDelayMinutes minutes from the meal start to the extended carbs entry (30 until 10.12.2026, 60 since)
 * @param unknownCarbs   immediate carbs from entries without a food name (AAPS, "dodany ręcznie")
 * @param source         {@code kalkulator}, {@code zdjęcie} or {@code AAPS}
 */
public record MealEpisode(long start, double immediateCarbs, double extendedCarbs, double extendedMinutes,
                          double unknownCarbs, List<FoodPortion> foods, String source, String notes,
                          double extendedDelayMinutes) {

    public MealEpisode(long start, double immediateCarbs, double extendedCarbs, double extendedMinutes,
                       double unknownCarbs, List<FoodPortion> foods, String source, String notes) {
        this(start, immediateCarbs, extendedCarbs, extendedMinutes, unknownCarbs, foods, source, notes, 0);
    }

    /**
     * Protein-fat units of the meal: from its foods (meal_history keeps the full WBT however much of it went to AAPS),
     * else from the WBT entry's note ({@link ExtendedCarbsPlan#noteLine()}), else extended carbs / 10 (entries sent at
     * 100%). Does not depend on {@code wbt-ecarbs.factor}.
     */
    public double wbt() {
        boolean known = foods.stream()
                             .anyMatch(f -> f.wbtCarbs() != null);
        if (known) {
            return foods.stream()
                        .mapToDouble(f -> f.wbtCarbs() == null ? 0 : f.wbtCarbs())
                        .sum() / 10;
        }
        return noteWbt().orElse(extendedCarbs / 10);
    }

    /** The full WBT written in the WBT entry's note, empty for entries without it (before the meal-dependent factor). */
    public java.util.OptionalDouble noteWbt() {
        return ExtendedCarbsPlan.wbtFromNote(notes);
    }

    public double totalCarbs() {
        return immediateCarbs + extendedCarbs;
    }

    /** True when the foods have nutrient values (meal entered through the calculator). */
    public boolean hasComposition() {
        return unknownCarbs == 0 && !foods.isEmpty() && foods.stream()
                                        .allMatch(f -> f.carbs() != null);
    }

    /** Food names plus "bez składu N g" for carbs logged without a food, for tables and the agent. */
    public List<String> foodLabels() {
        List<String> labels = new java.util.ArrayList<>(foods.stream()
                                                             .map(FoodPortion::name)
                                                             .toList());
        if (unknownCarbs > 0) {
            labels.add("bez składu %.0f g".formatted(unknownCarbs));
        }
        return labels;
    }

    public Double energy() {
        if (unknownCarbs > 0 || foods.isEmpty() || foods.stream()
                                    .anyMatch(f -> f.energy() == null)) {
            return null;
        }
        return foods.stream()
                    .mapToDouble(FoodPortion::energy)
                    .sum();
    }
}
