package pl.diabetes.calculator.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Pump and CGM equipment ({@code equipment.*} in application.yml). */
@Data
@Component
@ConfigurationProperties(prefix = "equipment")
public class EquipmentProperties {

    /** CGM sensor model, used in the "Zrestartowano sensor …" Nightscout note. */
    private String sensorName = "Dexcom G6";

    /**
     * Insulin (U) the user is told to bolus by hand after adding an infusion set, to fill the needle
     * ({@code equipment.cannula-prime-bolus-units}).
     */
    private double cannulaPrimeBolusUnits = 1.0;
}
