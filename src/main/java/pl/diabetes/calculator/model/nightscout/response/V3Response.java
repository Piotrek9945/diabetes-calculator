package pl.diabetes.calculator.model.nightscout.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * Envelope of every Nightscout API v3 response: {@code {"status": 200, "result": ...}}.
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class V3Response<T> {
    private Integer status;
    private T result;
    private String message;
}
