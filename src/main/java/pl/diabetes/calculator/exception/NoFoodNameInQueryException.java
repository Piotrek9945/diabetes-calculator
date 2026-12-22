package pl.diabetes.calculator.exception;

public class NoFoodNameInQueryException extends FoodQueryException {
    public NoFoodNameInQueryException() {
        super("W zapytaniu nie zawarto nazwy posiłku");
    }
}
