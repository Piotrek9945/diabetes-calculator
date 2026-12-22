package pl.diabetes.calculator.config;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Hypo temporary target started after an AndroidAPS Quick Wizard button ({@code hypo-tt.*} in application.yml, used
 * by {@code scheduler.HypoTempTargetScheduler}).
 */
@Data
@Component
@ConfigurationProperties(prefix = "hypo-tt")
public class HypoTempTargetProperties {

    private boolean enabled = true;
    /**
     * Quick Wizard button names (matched case-insensitively as a part of the carbs treatment's notes, where AAPS puts
     * the button name) that start the target.
     */
    private List<String> triggerNotes = new ArrayList<>();
    private int targetMgdl = 160;
    private int durationMinutes = 120;
    /** AAPS reason text; "Hypo" is what AAPS itself writes for its Hypo preset. */
    private String reason = "Hypo";
    /** Only carbs entered within this time are acted on (no late target after a restart or an outage). */
    private Duration lookback = Duration.ofMinutes(10);
}
