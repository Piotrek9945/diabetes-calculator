package pl.diabetes.calculator.injection;

/** Problem text of the latest infusion set and the latest sensor; null when it has none. */
public record CurrentProblemsResponse(String infusionSet, String sensor) {
}
