package pl.diabetes.calculator.model.nightscout.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class Pump {
    private Integer reservoir;
}
