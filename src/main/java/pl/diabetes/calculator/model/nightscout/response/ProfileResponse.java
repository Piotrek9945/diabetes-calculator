package pl.diabetes.calculator.model.nightscout.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.sql.Timestamp;

@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class ProfileResponse {
    private String _id;
    private String defaultProfile;
    private Timestamp date;
    private JsonNode store;
}
