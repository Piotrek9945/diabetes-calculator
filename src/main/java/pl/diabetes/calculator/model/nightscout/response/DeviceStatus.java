package pl.diabetes.calculator.model.nightscout.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class DeviceStatus {
    private String device;
    private Pump pump;
}
