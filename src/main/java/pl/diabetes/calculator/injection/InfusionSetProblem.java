package pl.diabetes.calculator.injection;

import lombok.Getter;

/**
 * A problem with an insertion, marked on the latest insertion of {@link #target} (an infusion set or a sensor).
 * Stored by name. {@link #label} is the Polish text shown in the history and sent as the Nightscout note.
 */
@Getter
public enum InfusionSetProblem {
    NORMALLY_USED("OK", null, 0),
    INFUSION_SET_SMALL_PAIN("Zakładając wkłucie poczułem mały ból", InjectionType.INFUSION_SET, 0),
    INFUSION_SET_BIG_PAIN("Zakładając wkłucie poczułem duży ból", InjectionType.INFUSION_SET, 180),
    INFUSION_SET_VEIN("Zakładając wkłucie trafiłem w żyłę", InjectionType.INFUSION_SET, 360),
    SENSOR_SMALL_PAIN("Zakładając sensor poczułem mały ból", InjectionType.SENSOR, 0),
    SENSOR_BIG_PAIN("Zakładając sensor poczułem duży ból", InjectionType.SENSOR, 180),
    SENSOR_VEIN("Zakładając sensor trafiłem w żyłę", InjectionType.SENSOR, 360),
    /** Free text typed by the owner; the text and the block days live on the {@code Injection}. */
    CUSTOM("Inny problem", null, 0);

    private final String label;
    /** Which insertion the problem belongs to; null for {@link #NORMALLY_USED} and {@link #CUSTOM}. */
    private final InjectionType target;
    /** How long the site stays blocked, in days; 0 keeps the insertion's normal block. */
    private final int blockDays;

    InfusionSetProblem(String label, InjectionType target, int blockDays) {
        this.label = label;
        this.target = target;
        this.blockDays = blockDays;
    }

    /** By name, case-insensitive; the old {@code VEIN} is {@link #INFUSION_SET_VEIN}. */
    public static InfusionSetProblem getEnum(String value) {
        String name = value.trim()
                           .toUpperCase();
        if (name.equals("VEIN")) {
            return INFUSION_SET_VEIN;
        }
        try {
            return InfusionSetProblem.valueOf(name);
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Nieznany problem: " + value);
        }
    }
}
