package pl.diabetes.calculator.model.entity;

import jakarta.persistence.*;
import lombok.Data;

import java.util.UUID;

@Entity
@Table
@Data
public class Equipment {

    @Id
    @GeneratedValue(strategy = GenerationType.AUTO)
    private UUID id;
    private long reservoirLastChangeTimestamp;
    private long cannulaLastChangeTimestamp;
    /** Last new sensor or sensor restart; null until the first one (nullable so the column can be added). */
    private Long sensorLastChangeTimestamp;
    /** When the current sensor was put on (a new sensor, not a restart); null when unknown (nullable so the column can be added). */
    private Long sensorInsertedTimestamp;
    /** When the current sensor was last restarted; null when it was not restarted since it was put on. */
    private Long sensorRestartedTimestamp;
}
