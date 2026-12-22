package pl.diabetes.calculator.model.entity;

import jakarta.persistence.Embedded;
import jakarta.persistence.Entity;
import jakarta.persistence.EntityListeners;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Data;
import pl.diabetes.calculator.bolus.MealHistoryChangeListener;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.UUID;

@Entity
@EntityListeners(MealHistoryChangeListener.class)
@Table
@Data
public class MealHistory {

    @Id
    private UUID id;

    /**
     * When the row was added, as an instant: unambiguous also in the hour repeated when the clocks go back. Null in rows
     * from before 15.12.2026; use {@link #instant()}.
     */
    private Instant addedAt = Instant.now();
    /** Local wall-clock time of {@link #addedAt} (server zone), for the day queries and the display. */
    private LocalDateTime date = LocalDateTime.ofInstant(addedAt, ZoneId.systemDefault());

    private Double count;
    /** {@code CountModifier} name (small, big portion) of the food as added; null in older rows = normal. */
    private String countModifier;
    private Integer calculatedCarbsInGrams;
    private Integer calculatedFatProteinCarbsInGrams;

    @Embedded
    private FoodItem foodItem;

    /** This food's WW treatment in Nightscout (API v3 identifier); null for rows from before it was stored. */
    private String nightscoutCarbId;
    /**
     * Date of that treatment. Nightscout derives the identifier from device, date and event type, so a replacement
     * must have another date (+1 ms), or it would overwrite the treatment it replaces.
     */
    private Instant nightscoutCarbAt;
    /** The meal's shared WBT (extended carbs) treatment, once the meal timer has sent it; shared by the meal's rows. */
    private String nightscoutExtendedCarbsId;
    /** Start time of that WBT treatment, so it can be replaced with the same start. */
    private Instant extendedCarbsAt;

    /** Values as added, kept from the first "Przyjęte" change on, so every change is a percent of these. */
    private Double originalCount;
    private Integer originalCarbsInGrams;
    private Integer originalFatProteinCarbsInGrams;
    /** Percent of the added portion that was eaten; null means 100. */
    private Integer consumedPercent;

    public MealHistory(SingleFoodQueryResult result) {
        this.id = result.getId();
        this.count = result.getCount();
        this.countModifier = result.getCountModifier()
                                   .name();
        this.calculatedCarbsInGrams = result.getCarbEquivalent()
                                            .getRoundedToIntGrams();
        this.calculatedFatProteinCarbsInGrams = result.getProteinFatEquivalent()
                                                      .getRoundedToIntGrams();
        this.foodItem = result.getItem();
        this.nightscoutCarbId = result.getNightscoutCarbId();
        this.nightscoutCarbAt = result.getNightscoutCarbAt();
    }

    public int getConsumedPercentOrFull() {
        return consumedPercent == null ? 100 : consumedPercent;
    }

    /**
     * The size of the portion as added: 0.8 small, 1.2 big ("1 mała kromka"), 1 otherwise or for an unknown name.
     * The carbs and WBT of the row already include it; values counted again from the food (kcal, fat, protein) need it.
     */
    public CountModifier getCountModifierOrNormal() {
        if (countModifier == null) {
            return CountModifier.NORMAL;
        }
        try {
            return CountModifier.valueOf(countModifier);
        } catch (IllegalArgumentException e) {
            return CountModifier.NORMAL;
        }
    }

    /** Sets the local time and the instant it reads as in the server zone. */
    public void setDate(LocalDateTime date) {
        this.date = date;
        this.addedAt = date == null ? null : date.atZone(ZoneId.systemDefault())
                                                 .toInstant();
    }

    /**
     * When the row was added. Older rows have only the local {@link #date}; in the hour repeated in October it reads as
     * the first pass (summer time), an hour early for the second.
     */
    public Instant instant() {
        if (addedAt != null) {
            return addedAt;
        }
        return date == null ? null : date.atZone(ZoneId.systemDefault())
                                         .toInstant();
    }

    protected MealHistory() {
    }
}
