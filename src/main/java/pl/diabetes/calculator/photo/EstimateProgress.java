package pl.diabetes.calculator.photo;

import java.util.List;

/**
 * Reply of {@code GET /meal/photo/estimate/progress}: how far a running photo estimate is, so the app can show
 * "4/6 modeli odpowiedziało, czekam na: claude-opus-5-5".
 *
 * @param total      models asked
 * @param answered   models that answered or failed (a failed or timed-out model does not keep the user waiting)
 * @param waitingFor API model ids still being waited for, e.g. {@code claude-opus-5-5}
 * @param done       the estimate is finished (its reply is on its way to the client)
 */
public record EstimateProgress(int total, int answered, List<String> waitingFor, boolean done) {
}
