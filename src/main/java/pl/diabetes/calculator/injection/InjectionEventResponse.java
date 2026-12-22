package pl.diabetes.calculator.injection;


import java.time.LocalDateTime;

/**
 * One insertion (infusion set or sensor) with its date, for clients that analyse glucose over time.
 */
public record InjectionEventResponse(LocalDateTime date, Area area, int index, InjectionType injectionType,
                                     InfusionSetProblem problem) {

    public static InjectionEventResponse of(Injection injection) {
        return new InjectionEventResponse(injection.getDate(), injection.getArea(), injection.getIndex(),
                                          injection.getInjectionType(), injection.getProblem());
    }
}
