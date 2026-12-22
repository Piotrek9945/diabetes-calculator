package pl.diabetes.calculator.equivalent.calculator;

import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

public class ProteinFatEquivalentCalculator extends AbstractEquivalentCalculator {

    private static final int KCAL_PER_ONE_PROTEIN_FAT_EQUIVALENT = 100;

    @Override
    public ProteinFatEquivalent calculateEquivalent(FoodItem item, double queryCount) {
        double multiplier = getMultiplier(item, queryCount);
        return new ProteinFatEquivalent(multiplier * calculateTheEquivalent(item));
    }

    private double calculateTheEquivalent(FoodItem item) {
        if (canCalculateFromOverallEnergyKcal(item)) {
            return calculateFromOverallEnergyKcal(item);
        } else if (canCalculateDirectlyFromFatAndProtein(item)) {
            return calculateDirectlyFromFatAndProtein(item);
        } else {
            return 0;
        }
    }

    private double calculateFromOverallEnergyKcal(FoodItem item) {
        final int CARB_KCAL_PER_GRAM = 4;
        int overallEnergyKcal = item.getEnergy();
        double carbs = item.getCarbs();
        return (overallEnergyKcal - CARB_KCAL_PER_GRAM * carbs) / (double) KCAL_PER_ONE_PROTEIN_FAT_EQUIVALENT;
    }

    private double calculateDirectlyFromFatAndProtein(FoodItem item) {
        final int PROTEIN_KCAL_PER_GRAM = 4;
        final int FAT_KCAL_PER_GRAM = 9;
        int protein = item.getProtein();
        int fat = item.getFat();
        return (PROTEIN_KCAL_PER_GRAM * protein + FAT_KCAL_PER_GRAM * fat) / (double) KCAL_PER_ONE_PROTEIN_FAT_EQUIVALENT;
    }

    private boolean canCalculateFromOverallEnergyKcal(FoodItem item) {
        return item.getEnergy() != null && item.getEnergy() > 0;
    }

    private boolean canCalculateDirectlyFromFatAndProtein(FoodItem item) {
        return item.getFat() != null && item.getProtein() != null;
    }
}
