package pl.diabetes.calculator.injection;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.List;

/** Statistics of one site (area + index) over all its infusion sets and sensors. */
@NoArgsConstructor
@Getter
@Setter
public class InjectionResponse {

    private Integer index;
    private Area area;
    /** Mean of the per-set averages over the whole wear time, mg/dL; null when no set has one. */
    private Integer avgGlucose;
    /** Infusion sets put here. */
    private Integer recordCount;
    /** Sensors put here. */
    private Integer sensorCount;
    /** Problems of the infusion sets, e.g. "2 x żyła". */
    private List<String> problems;
    /** Latest insertion (set or sensor). */
    private LocalDateTime lastUsed;
    /** Until when the site is blocked for new insertions; null when it is free. */
    private LocalDateTime blockedUntil;
    /** The insertion that blocks the site longest, e.g. "żyła (360 dni)"; null when the site is free. */
    private String blockReason;
}
