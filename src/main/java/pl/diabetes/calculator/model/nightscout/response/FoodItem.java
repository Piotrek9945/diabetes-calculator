package pl.diabetes.calculator.model.nightscout.response;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import jakarta.persistence.Embeddable;
import jakarta.persistence.Transient;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * A food inside the backend: from the food cache (with {@link #names}), in a meal ({@code meal_history} embeds it) or
 * read from Nightscout by the one-time import. Not served as is: {@code GET /food} serves {@code FoodResponse}.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
@Embeddable
public class FoodItem implements Serializable {

    /**
     * Nightscout API v3 returns {@code identifier} instead of {@code _id}; for food created via API v1 it is the
     * former {@code _id}, so meal history stays linked. Serialized (to the web UI) as {@code _id}.
     */
    @JsonAlias("identifier")
    private String _id;
    private String type;
    private String category;
    private String subcategory;
    /**
     * The main name: the first of {@link #names} for a food of the food DB, and so the name a meal is added under
     * (column {@code meal_history.name}, Nightscout notes, replies). Meals from before 15.12.2026 may hold several
     * names joined with " / ".
     */
    private String name;
    /**
     * The food's equal names, in their order (the first one is shown first); null for foods not from the food DB
     * (custom meals, meal history). Not stored in {@code meal_history}.
     */
    @Transient
    private List<String> names;
    private Integer portion;
    @com.fasterxml.jackson.databind.annotation.JsonSerialize(using = pl.diabetes.calculator.helpers.CarbsJsonSerializer.class)
    private Double carbs;
    private Integer fat;
    private Integer protein;
    private Integer energy;
    private Integer gi;
    private String unit;
    private String created_at;

    /** {@link #names}, or for a food without them (custom meal, AI proposal) just {@link #name}. */
    public List<String> nameList() {
        if (names != null && !names.isEmpty()) {
            return names;
        }
        return name == null || name.isBlank() ? List.of() : List.of(name.trim());
    }

    /**
     * The parts of a Nightscout food name with aliases ({@code "jajko / jajo"} or {@code "jajko/jajo"}), trimmed, empty
     * ones left out; only for the one-time import, the food DB keeps names as a list.
     */
    public static List<String> splitName(String name) {
        if (name == null) {
            return List.of();
        }
        return Arrays.stream(name.split("/"))
                     .map(String::trim)
                     .filter(part -> !part.isEmpty())
                     .toList();
    }

    public FoodItem copy() {
        FoodItem copy = new FoodItem();
        copy._id = _id;
        copy.type = type;
        copy.category = category;
        copy.subcategory = subcategory;
        copy.name = name;
        copy.names = names == null ? null : new ArrayList<>(names);
        copy.portion = portion;
        copy.carbs = carbs;
        copy.fat = fat;
        copy.protein = protein;
        copy.energy = energy;
        copy.gi = gi;
        copy.unit = unit;
        copy.created_at = created_at;
        return copy;
    }
}
