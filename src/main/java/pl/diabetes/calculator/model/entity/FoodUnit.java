package pl.diabetes.calculator.model.entity;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.Table;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * A unit of the food DB (table {@code food_unit}, docs §8.4): {@code food.unit} holds its {@link #name}. Managed in the
 * phone app ("Statystyki" → "Inne") through {@code /food-unit}; a unit used by a food cannot be deleted.
 */
@Entity
@Table(name = "food_unit")
@Data
@NoArgsConstructor
public class FoodUnit {

    /** Singular nominative, as written in replies after the count 1: "łyżka". */
    @Id
    @Column(length = 50)
    private String name;
    /** Written after the other counts: "łyżki"; the name itself for "g". */
    @Column(nullable = false, length = 50)
    private String plural;
    /**
     * Extra spoken forms the parser takes for this unit, folded (lowercase, no Polish characters): what speech
     * recognition makes of the word ("yka") and forms the dictionary does not lead back to {@link #name} ("ml").
     * Regular inflected forms need not be here: the parser compares base forms.
     */
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "food_unit_form", joinColumns = @JoinColumn(name = "unit_name"))
    @Column(name = "form", nullable = false, length = 50)
    private Set<String> forms = new LinkedHashSet<>();

    public FoodUnit(String name, String plural, Set<String> forms) {
        this.name = name;
        this.plural = plural;
        this.forms = new LinkedHashSet<>(forms);
    }
}
