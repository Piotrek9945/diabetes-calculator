package pl.diabetes.calculator.model;

import lombok.AllArgsConstructor;
import lombok.Data;

@Data
@AllArgsConstructor
public class TimeValue {

    private String time;
    private Double value;
}
