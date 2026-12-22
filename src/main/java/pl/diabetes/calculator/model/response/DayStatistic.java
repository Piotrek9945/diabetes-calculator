package pl.diabetes.calculator.model.response;

import lombok.Data;

/**
 * One row of the web "Statystyki" table: meals of a local day (Europe/Warsaw) from Nightscout, the source of truth,
 * so carbs entered directly in AndroidAPS count too.
 */
@Data
public class DayStatistic {

    private String name;
    /** The day as YYYY-MM-DD (for {@code GET /statistics/day/{date}}); null for the average row. */
    private String date;
    /** kcal: the foods' energy for calculator meals, else carbs × 4 + WBT carbs × 10. */
    private int energy;
    /** Carbs eaten at once, grams. */
    private int carbs;
    /** Protein-fat units as grams of carbs (WBT × 10), entered as extended carbs. */
    private int wbtCarbs;
    /** Carbs without a food name (entered in AndroidAPS): their fat and protein are unknown. */
    private int carbsWithoutComposition;
    private int meals;
    /** True when part of the day's energy is only carbs × 4 (fat and protein unknown): the kcal are a lower bound. */
    private boolean energyLowerBound;
    /** For the average row: days with at least one meal it is computed from. */
    private Integer days;
}
