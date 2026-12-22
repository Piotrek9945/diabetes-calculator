package pl.diabetes.calculator.injection;

import java.time.LocalDateTime;
import java.util.List;

/** Infusion set and sensor insertions, as the reports read them. */
public interface InjectionEvents {

    /** One insertion; {@code area} e.g. {@code LEFT_BELLY}, {@code problem} {@code NORMALLY_USED} or e.g. {@code INFUSION_SET_VEIN}, {@code SENSOR_BIG_PAIN}. */
    record InjectionEvent(LocalDateTime date, String area, Integer index, String injectionType, String problem) {

        public boolean infusionSet() {
            return injectionType == null || "INFUSION_SET".equals(injectionType);
        }

        public boolean hasProblem() {
            return problem != null && !"NORMALLY_USED".equals(problem);
        }
    }

    /** The insertions of the last {@code days} days, oldest first. */
    List<InjectionEvent> getEvents(int days);
}
