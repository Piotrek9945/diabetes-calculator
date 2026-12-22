package pl.diabetes.calculator.foodlookup;

/** One AI model that knows typical nutrition values of foods. */
public interface FoodLookupModel {

    String label();

    /**
     * @throws FoodLookupException when the model gives no usable answer
     */
    FoodLookupAnswer lookup(FoodLookupRequest request);
}
