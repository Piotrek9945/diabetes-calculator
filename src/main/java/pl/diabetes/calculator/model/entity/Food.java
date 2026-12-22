package pl.diabetes.calculator.model.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.OrderColumn;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Fetch;
import org.hibernate.annotations.FetchMode;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A food of the food DB (docs §8.4, AD-21). Until 2026-12-15 the food DB was the Nightscout {@code food} collection; its foods
 * were copied here with their Nightscout identifiers, which {@code meal_history._id} still points to.
 */
@Entity
@Table(name = "food")
@Data
@NoArgsConstructor
public class Food {

    static final String TYPE = "food";

    /** Nightscout identifier for the copied foods (24-hex or UUID), a new UUID for the others. */
    @Id
    @Column(length = 36)
    private String id;
    /**
     * The food's names (table {@code food_name}, one row per name): equal for the search, in the order kept by
     * {@code position} (the first one is shown first). Loaded with one extra query for all foods of a list.
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @Fetch(FetchMode.SUBSELECT)
    @CollectionTable(name = "food_name", joinColumns = @JoinColumn(name = "food_id"))
    @OrderColumn(name = "position")
    @Column(name = "name", nullable = false, columnDefinition = "text")
    private List<String> names = new ArrayList<>();
    @Column(nullable = false)
    private String unit;
    /** Amount in {@link #unit} the values below are for (100 for grams, 1 for the other units). */
    @Column(nullable = false)
    private Integer portion;
    /** Grams per {@link #portion}; required for new and changed foods (a few old Nightscout foods had none). */
    private Double carbs;
    /** Kcal; WBT is computed from it. */
    private Integer energy;
    /** By the owner's convention the food DB keeps only carbs and kcal: fat and protein are 0. */
    private Integer fat;
    private Integer protein;
    private Integer gi;
    private String category;
    private String subcategory;
    private Instant createdAt;
    private Instant updatedAt;

    /** A new food with a new id; only carbs and kcal (fat and protein 0). */
    public static Food create(List<String> names, String unit, int portion, double carbs, Integer energy, Instant now) {
        Food food = new Food();
        food.id = UUID.randomUUID()
                      .toString();
        food.category = "";
        food.subcategory = "";
        food.fat = 0;
        food.protein = 0;
        food.gi = 2;
        food.createdAt = now;
        food.setValues(names, unit, portion, carbs, energy);
        return food;
    }

    /** A copy of a Nightscout food, with its identifier and all its values; its name is split into names on "/". */
    public static Food fromNightscout(FoodItem item) {
        Food food = new Food();
        food.id = item.get_id();
        food.names.addAll(FoodItem.splitName(item.getName()));
        food.unit = item.getUnit();
        food.portion = item.getPortion();
        food.carbs = item.getCarbs();
        food.energy = item.getEnergy();
        food.fat = item.getFat();
        food.protein = item.getProtein();
        food.gi = item.getGi();
        food.category = item.getCategory();
        food.subcategory = item.getSubcategory();
        food.createdAt = parseInstant(item.getCreated_at());
        return food;
    }

    public void setValues(List<String> names, String unit, int portion, double carbs, Integer energy) {
        // the same list object, so Hibernate updates the rows of the managed collection
        this.names.clear();
        this.names.addAll(names);
        this.unit = unit;
        this.portion = portion;
        this.carbs = carbs;
        this.energy = energy;
    }

    /**
     * The food for the food search and meals: its names, and the first (main) one as {@code name}.
     */
    public FoodItem toFoodItem() {
        FoodItem item = new FoodItem();
        item.set_id(id);
        item.setType(TYPE);
        item.setCategory(category);
        item.setSubcategory(subcategory);
        item.setName(names.isEmpty() ? null : names.get(0));
        item.setNames(List.copyOf(names));
        item.setPortion(portion);
        item.setCarbs(carbs);
        item.setFat(fat);
        item.setProtein(protein);
        item.setEnergy(energy);
        item.setGi(gi);
        item.setUnit(unit);
        item.setCreated_at(createdAt == null ? null : createdAt.toString());
        return item;
    }

    private static Instant parseInstant(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Instant.parse(text);
        } catch (DateTimeParseException e) {
            return null;
        }
    }
}
