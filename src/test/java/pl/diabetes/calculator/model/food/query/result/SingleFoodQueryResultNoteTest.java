package pl.diabetes.calculator.model.food.query.result;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SingleFoodQueryResultNoteTest {

    private static SingleFoodQueryResult result(String unit, String name) {
        FoodItem item = new FoodItem();
        item.setName(name);
        item.setPortion(1);
        item.setUnit(unit);
        item.setCarbs(10.0);
        return new SingleFoodQueryResult(new FoodQueryResult(pl.diabetes.calculator.model.CountModifier.NORMAL, 1.0, item, false));
    }

    @Test
    void customMealNoteHasNoCountAndUnitPrefix() {
        SingleFoodQueryResult r = result(SingleFoodQueryResult.NO_UNIT, "koktajl marchewkowo-jabłkowy");
        assertEquals("koktajl marchewkowo-jabłkowy", r.getNightscoutFoodCompositionNote(false));
        assertEquals("• koktajl marchewkowo-jabłkowy", r.getNightscoutFoodCompositionNote(true));
    }

    @Test
    void regularFoodNoteKeepsCountAndUnit() {
        assertEquals("1 sztuka pizza", result("sztuka", "pizza").getNightscoutFoodCompositionNote(false));
    }

    @Test
    void customMealReplyRowHasOnlyName() {
        SingleFoodQueryResult r = result(SingleFoodQueryResult.NO_UNIT, "\uD83D\uDCF7 jab\u0142ko");
        java.util.List<String> rows = new java.util.ArrayList<>();
        SingleFoodQueryResult.addFoodItemRow(rows, r.getCount(), r.getCountModifier(), r.getItem());
        assertEquals(List.of("\uD83D\uDCF7 jab\u0142ko"), rows);
    }

    private static SingleFoodQueryResult slices(pl.diabetes.calculator.model.CountModifier modifier, double count) {
        FoodItem item = new FoodItem();
        item.setName("chleb");
        item.setPortion(1);
        item.setUnit("kromka");
        item.setCarbs(15.0);
        return new SingleFoodQueryResult(new FoodQueryResult(modifier, count, item, false));
    }

    /** The size is in the note and the reply row, agreeing with the unit ("mała kromka", "duże kromki"). */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
            "SMALL, 1, 1 mała kromka chleb, 1 mała kromka chleba",
            "BIG, 1, 1 duża kromka chleb, 1 duża kromka chleba",
            "BIG, 2, 2 duże kromki chleb, 2 duże kromki chleba",
            "NORMAL, 1, 1 kromka chleb, 1 kromka chleba"})
    void sizeIsInTheNoteAndTheRow(pl.diabetes.calculator.model.CountModifier modifier, double count, String note,
                                  String row) {
        SingleFoodQueryResult r = slices(modifier, count);
        assertEquals(note, r.getNightscoutFoodCompositionNote(false));
        List<String> rows = new java.util.ArrayList<>();
        SingleFoodQueryResult.addFoodItemRow(rows, r.getCount(), r.getCountModifier(), r.getItem());
        assertEquals(List.of(row), rows);
    }
}
