package pl.diabetes.calculator.equivalent.calculator.model;

import lombok.Getter;
import pl.diabetes.calculator.cache.ProfileCache;
import pl.diabetes.calculator.helpers.NumberUtil;

import java.util.Set;

@Getter
public abstract class Equivalent {

    private final double equivalent;

    protected Equivalent(double equivalent) {
        this.equivalent = equivalent;
    }

    protected static <T extends Equivalent> double combine(Set<T> equivalents) {
        return equivalents.stream()
                          .mapToDouble(Equivalent::getEquivalent)
                          .sum();
    }

    public double getGrams() {
        return equivalent * 10;
    }

    public int getRoundedToIntGrams() {
        return NumberUtil.roundToInt(getGrams());
    }

    public boolean isNegligible() {
        return getRoundedToIntGrams() < 1;
    }

    public InsulinDose calculateInsulinDose(ProfileCache profileCache) {
        return new InsulinDose(getGrams() / profileCache.getProfile()
                                                        .getCurrentInsulinCarbRatio());
    }

    @Override
    public String toString() {
        return NumberUtil.roundDoubleToOneDecimalPlace(equivalent);
    }
}
