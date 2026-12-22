package pl.diabetes.calculator.model.nightscout.response;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import lombok.Data;

/**
 * A Nightscout treatment as AndroidAPS 4.0 and this backend write it (checked on real data 2026-12-04):
 * <ul>
 *     <li>{@code Temp Basal}: {@code rate} (absolute U/h), {@code percent}, {@code durationInMilliseconds},
 *     {@code type} {@code NORMAL} or {@code PUMP_SUSPEND} (rate 0)</li>
 *     <li>{@code Correction Bolus}: {@code insulin}, {@code type} {@code SMB} or {@code NORMAL}</li>
 *     <li>{@code Meal Bolus}: either {@code insulin} (AAPS bolus) or {@code carbs} (AAPS carbs, or this backend:
 *     carbs with {@code duration} 0 and WBT as extended carbs with {@code duration} &gt; 0; {@code notes} lists the
 *     foods)</li>
 *     <li>{@code Carb Correction}: {@code carbs}, optional {@code duration} (extended carbs); from a Quick Wizard
 *     button {@code notes} is the button's name (e.g. {@code tabletka z glukozą 3 gramy})</li>
 *     <li>{@code Profile Switch}: {@code profile}, {@code percentage}, {@code duration} (0 = permanent),
 *     {@code timeshift} (hours), {@code profileJson} (the whole profile AAPS switched to, as a JSON string) and
 *     {@code icfg} (insulin: {@code insulinLabel}, {@code insulinEndTime} and {@code insulinPeakTime} in ms,
 *     {@code concentration})</li>
 *     <li>{@code Temporary Target}: {@code targetBottom}, {@code targetTop}, {@code units} {@code mg/dl},
 *     {@code duration} (minutes) and {@code durationInMilliseconds}, {@code reason} (e.g. {@code Hypo},
 *     {@code Eating Soon}, {@code Activity}); a cancel has a short duration ending at {@code endmills}. This backend
 *     writes Hypo targets too ({@code HypoTempTargetScheduler})</li>
 *     <li>{@code Site Change}, {@code Insulin Change}, {@code Sensor Change}/{@code Sensor Start}, {@code Note},
 *     {@code Exercise}, {@code OpenAPS Offline}</li>
 * </ul>
 */
@Data
@JsonIgnoreProperties(ignoreUnknown = true)
public class Treatment {
    /** API v3 identifier. */
    private String identifier;
    private String eventType;
    /** Epoch milliseconds. */
    private Long date;
    private Double insulin;
    private Double carbs;
    /** Minutes. */
    private Double duration;
    private Long durationInMilliseconds;
    private Double rate;
    private Integer percent;
    private Integer percentage;
    private String type;
    private String notes;
    private String reason;
    private Double targetBottom;
    private Double targetTop;
    private String profile;
    private String app;
    private String enteredBy;
    private Boolean isValid;
    /** Profile Switch: the profile AAPS switched to (JSON text with basal, carbratio, sens, targets, iCfg). */
    private String profileJson;
    /** Profile Switch: the insulin AAPS uses (label, end time = DIA and peak time in ms, concentration). */
    private com.fasterxml.jackson.databind.JsonNode icfg;
    /** Profile Switch: hours the profile is shifted by. */
    private Integer timeshift;

    /** Duration in milliseconds from {@code durationInMilliseconds}, else {@code duration} minutes, else 0. */
    public long durationMillis() {
        if (durationInMilliseconds != null && durationInMilliseconds > 0) {
            return durationInMilliseconds;
        }
        return duration == null ? 0 : Math.round(duration * 60_000);
    }

    public boolean valid() {
        return isValid == null || isValid;
    }

    public boolean is(String eventType) {
        return eventType.equalsIgnoreCase(this.eventType);
    }

    public boolean isSmb() {
        return "SMB".equalsIgnoreCase(type);
    }
}
