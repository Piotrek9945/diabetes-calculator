package pl.diabetes.calculator.model;

import lombok.Getter;
import lombok.Setter;

import java.util.Objects;

@Getter
public class FoodQuery {
    private final String name;
    private final Double count;
    private final String unit;
    private final FoodQueryType type;
    /**
     * The word of the query the unit was read from ("paluszki"), null when the unit was not in the query. When no food
     * has the unit, the search tries the word as the start of the name ("paluszki rybne" counted in pieces).
     */
    private final String unitWord;
    @Setter
    private CountModifier countModifier;

    public FoodQuery(String name) {
        this.name = name;
        this.count = null;
        this.unit = null;
        this.unitWord = null;
        this.type = FoodQueryType.NO_COUNT;
    }

    public FoodQuery(String name, Double count, String unit) {
        this(name, count, unit, null);
    }

    public FoodQuery(String name, Double count, String unit, String unitWord) {
        Objects.requireNonNull(count);
        Objects.requireNonNull(unit);
        this.name = name;
        this.count = count;
        this.unit = unit;
        this.unitWord = unitWord;
        this.type = FoodQueryType.WITH_COUNT;
    }
}
