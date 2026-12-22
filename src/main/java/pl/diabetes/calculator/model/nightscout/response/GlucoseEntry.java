package pl.diabetes.calculator.model.nightscout.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One CGM reading from Nightscout {@code entries} (type {@code sgv}), in mg/dl.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class GlucoseEntry {
    /** Epoch milliseconds. */
    private long date;
    private Integer sgv;
    private String type;
}
