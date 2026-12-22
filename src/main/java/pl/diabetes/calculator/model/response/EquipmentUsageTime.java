package pl.diabetes.calculator.model.response;

import lombok.Data;
import pl.diabetes.calculator.model.entity.Equipment;

@Data
public class EquipmentUsageTime {

    private long reservoirUsageTimeInMillis;
    private long cannulaUsageTimeInMillis;
    /** Null until the first sensor is recorded. */
    private Long sensorUsageTimeInMillis;
    /** Time since the current sensor was put on; null when unknown. */
    private Long sensorInsertedAgoInMillis;
    /** Time since the current sensor was restarted; null when it was not restarted. */
    private Long sensorRestartedAgoInMillis;
    /** CGM sensor model, {@code equipment.sensor-name}. */
    private String sensorName;
    /** Manual bolus (U) to fill the needle after a new infusion set, {@code equipment.cannula-prime-bolus-units}. */
    private double cannulaPrimeBolusUnits = 1.0;
    /**
     * Set when the change itself succeeded but a follow-up step did not (sensor restart: the Todoist reminder), e.g.
     * "Nie udało się dodać zadania w Todoist: …". Null otherwise.
     */
    private String warning;

    public EquipmentUsageTime(Equipment equipment, String sensorName) {
        this.reservoirUsageTimeInMillis = System.currentTimeMillis() - equipment.getReservoirLastChangeTimestamp();
        this.cannulaUsageTimeInMillis = System.currentTimeMillis() - equipment.getCannulaLastChangeTimestamp();
        this.sensorUsageTimeInMillis = equipment.getSensorLastChangeTimestamp() == null
                ? null
                : System.currentTimeMillis() - equipment.getSensorLastChangeTimestamp();
        this.sensorInsertedAgoInMillis = ago(equipment.getSensorInsertedTimestamp());
        this.sensorRestartedAgoInMillis = ago(equipment.getSensorRestartedTimestamp());
        this.sensorName = sensorName;
    }

    private static Long ago(Long timestamp) {
        return timestamp == null ? null : System.currentTimeMillis() - timestamp;
    }
}
