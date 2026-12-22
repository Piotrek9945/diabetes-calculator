package pl.diabetes.calculator.helpers;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.SerializerProvider;

import java.io.IOException;

/**
 * Carbs of a food: one decimal place is kept (a 0.7 g stick has 0.5 g), but whole numbers are written without ".0",
 * as before, so that clients reading an integer keep working for all other foods.
 */
public class CarbsJsonSerializer extends JsonSerializer<Double> {

    @Override
    public void serialize(Double value, JsonGenerator json, SerializerProvider serializers) throws IOException {
        if (value == Math.rint(value)) {
            json.writeNumber(value.longValue());
        } else {
            json.writeNumber(value.doubleValue());
        }
    }
}
