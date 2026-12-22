package pl.diabetes.calculator.injection;


import java.time.LocalDateTime;
import java.util.UUID;

/** A problem of one insertion at a site; {@code blockDays} is how long that insertion blocks the site. */
public record SiteProblemResponse(UUID id, LocalDateTime date, InjectionType injectionType, String problem,
                                  int blockDays) {

    public static SiteProblemResponse of(Injection injection) {
        return new SiteProblemResponse(injection.getId(), injection.getDate(), injection.getInjectionType(),
                                       InjectionSelector.problemDescription(injection),
                                       InjectionSelector.blockDaysOf(injection));
    }
}
