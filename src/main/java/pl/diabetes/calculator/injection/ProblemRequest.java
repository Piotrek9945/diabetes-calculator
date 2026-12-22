package pl.diabetes.calculator.injection;


/** Free-text problem for the latest insertion of {@code target}; {@code blockDays} null or 0 means no extra block. */
public record ProblemRequest(InjectionType target, String text, Integer blockDays) {
}
