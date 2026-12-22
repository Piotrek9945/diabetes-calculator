package pl.diabetes.calculator.injection;


/** A ready-made problem: its name for PATCH /{problem}, Polish text, insertion type and block days ({@code totalBlockDays}: how long the site is blocked in the end, the normal 30/90 days included). */
public record ProblemTemplateResponse(String name, String label, InjectionType target, int blockDays,
                                      int totalBlockDays) {

    public static ProblemTemplateResponse of(InfusionSetProblem problem) {
        return new ProblemTemplateResponse(problem.name(), problem.getLabel(), problem.getTarget(),
                                           problem.getBlockDays(),
                                           Math.max(problem.getBlockDays(),
                                                    InjectionSelector.normalBlockDays(problem.getTarget())));
    }
}
