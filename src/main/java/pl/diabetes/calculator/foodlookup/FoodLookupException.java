package pl.diabetes.calculator.foodlookup;

public class FoodLookupException extends RuntimeException {

    public FoodLookupException(String message) {
        super(message);
    }

    public FoodLookupException(String message, Throwable cause) {
        super(message, cause);
    }
}
