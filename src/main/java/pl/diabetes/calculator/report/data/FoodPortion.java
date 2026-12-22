package pl.diabetes.calculator.report.data;

/**
 * One food of a meal. Nutrients are for the eaten amount; null when unknown (meals logged without the calculator only
 * have the food name from the Nightscout note).
 *
 * @param carbs    carbs in grams (WW x 10)
 * @param wbtCarbs protein-fat units as grams of carbs (WBT x 10)
 * @param category the food DB's "category / subcategory"; null when unknown (meals from the Nightscout note)
 */
public record FoodPortion(String name, String key, Double carbs, Double wbtCarbs, Double fat, Double protein,
                          Double energy, Integer gi, String category) {

    public FoodPortion(String name, String key, Double carbs, Double wbtCarbs, Double fat, Double protein,
                       Double energy, Integer gi) {
        this(name, key, carbs, wbtCarbs, fat, protein, energy, gi, null);
    }

    /** "category / subcategory" of the food DB, null when both are blank. */
    public static String category(String category, String subcategory) {
        boolean c = category != null && !category.isBlank();
        boolean s = subcategory != null && !subcategory.isBlank();
        if (c && s) {
            return category.trim() + " / " + subcategory.trim();
        }
        return c ? category.trim() : s ? subcategory.trim() : null;
    }

    /** Lower-case name without Polish diacritics, used to group the same food across meals. */
    public static String key(String name) {
        String n = name.toLowerCase()
                       .trim()
                       .replace('ą', 'a')
                       .replace('ć', 'c')
                       .replace('ę', 'e')
                       .replace('ł', 'l')
                       .replace('ń', 'n')
                       .replace('ó', 'o')
                       .replace('ś', 's')
                       .replace('ź', 'z')
                       .replace('ż', 'z');
        return n.replaceAll("\\s+", " ");
    }
}
