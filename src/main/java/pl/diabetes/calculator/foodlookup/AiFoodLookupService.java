package pl.diabetes.calculator.foodlookup;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.ai.EstimateAssessor;
import pl.diabetes.calculator.ai.ModelVerdict;
import pl.diabetes.calculator.photo.AgreementFlag;
import pl.diabetes.calculator.photo.AiProperties;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.ToDoubleFunction;

/**
 * Asks the models of the meal photo estimate ({@code ai.models}) for the nutrition values of one food portion, in two
 * stages, and averages the answers. Stage 1 are the enabled models that are not {@code escalation}, asked in parallel;
 * stage 2 (the {@code escalation} models) only when {@link EstimateAssessor} says so. The flag and the reasons come
 * from the same rules as the meal photo estimate.
 */
@Service
@Slf4j
public class AiFoodLookupService {

    private final List<FoodLookupModel> firstStage;
    private final List<FoodLookupModel> secondStage;
    private final int timeoutSeconds;
    private final EstimateAssessor assessor;
    private final ExecutorService executor = Executors.newCachedThreadPool();

    @Autowired
    public AiFoodLookupService(AiProperties properties) {
        this(createModels(properties, false), createModels(properties, true), properties.getFoodLookupTimeoutSeconds(),
             new EstimateAssessor(properties));
    }

    AiFoodLookupService(List<FoodLookupModel> firstStage, int timeoutSeconds) {
        this(firstStage, List.of(), timeoutSeconds);
    }

    AiFoodLookupService(List<FoodLookupModel> firstStage, List<FoodLookupModel> secondStage, int timeoutSeconds) {
        this(firstStage, secondStage, timeoutSeconds, new EstimateAssessor(new AiProperties()));
    }

    AiFoodLookupService(List<FoodLookupModel> firstStage, List<FoodLookupModel> secondStage, int timeoutSeconds,
                        EstimateAssessor assessor) {
        // only escalation models are enabled: nothing to escalate from, ask them all at once
        boolean onlySecond = firstStage.isEmpty();
        this.firstStage = onlySecond ? secondStage : firstStage;
        this.secondStage = onlySecond ? List.of() : secondStage;
        this.timeoutSeconds = timeoutSeconds;
        this.assessor = assessor;
        log.info("Food lookup models: stage 1 {}, stage 2 {}", labels(this.firstStage), labels(this.secondStage));
    }

    /**
     * @return the mean of the models that know the food (name from the first of them) with the flag and the reason of
     * {@link EstimateAssessor}; an answer with {@code known = false} and the reason when no stage-1 model returned values
     * (stage 2 is not asked then); empty when there are no models or the thread was interrupted
     */
    public Optional<FoodLookupAnswer> lookup(String name, int portion, String unit) {
        return lookup(FoodLookupRequest.fixed(name, unit));
    }

    /**
     * Like {@link #lookup(String, int, String)}; when the request leaves the unit to the models, the unit most of them
     * chose wins (a unit of the food DB before a new one) and the answers for other units count as silent. Stage 2 is
     * asked for that unit.
     */
    public Optional<FoodLookupAnswer> lookup(FoodLookupRequest request) {
        if (firstStage.isEmpty()) {
            return Optional.empty();
        }
        String name = request.name();
        List<Attempt> attempts;
        boolean secondStageAsked = false;
        try {
            attempts = new ArrayList<>(ask(firstStage, request));
            if (!request.unitGiven()) {
                String unit = chosenUnit(attempts);
                if (unit != null) {
                    attempts = new ArrayList<>(onlyUnit(attempts, unit));
                    request = request.withUnit(unit);
                }
            }
            EstimateAssessor.StageOneDecision decision = assessor.afterStageOne(verdicts(attempts),
                                                                                !secondStage.isEmpty());
            if (decision.next() == EstimateAssessor.Next.STOP) {
                String reason = decision.reason() + failureDetails(attempts);
                log.info("Food lookup '{}': {}", name, reason);
                return Optional.of(new FoodLookupAnswer("", false, null, 0, 0, 0, 0, 0, AgreementFlag.RED, reason));
            }
            if (decision.next() == EstimateAssessor.Next.ESCALATE && !secondStage.isEmpty()) {
                log.info("Food lookup '{}': stage 2 ({}), asking also {}", name, decision.reason(), labels(secondStage));
                secondStageAsked = true;
                attempts.addAll(onlyUnit(ask(secondStage, request), request.unit()));
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
        EstimateAssessor.Assessment assessment = assessor.assess(verdicts(attempts), secondStageAsked);
        // an outlier that the others outvote counts neither in the values nor in the flag
        List<FoodLookupAnswer> known = attempts.stream().map(Attempt::answer)
                                               .filter(a -> a != null && !a.modelLabel().equals(assessment.excluded()))
                                               .toList();
        log.info("Food lookup '{}': flag {}, reasons {}, left out {}", name, assessment.flag(), assessment.reasons(),
                 assessment.excluded());
        FoodLookupAnswer first = known.get(0);
        return Optional.of(new FoodLookupAnswer(String.join(" + ", known.stream().map(FoodLookupAnswer::modelLabel).toList()),
                                                true,
                                                first.name(),
                                                mean(known, FoodLookupAnswer::carbs),
                                                mean(known, FoodLookupAnswer::protein),
                                                mean(known, FoodLookupAnswer::fat),
                                                mean(known, FoodLookupAnswer::energy),
                                                mean(known, FoodLookupAnswer::portionGrams),
                                                assessment.flag(),
                                                assessment.reasonText(),
                                                first.unit(),
                                                first.newUnit(),
                                                first.unitPlural(),
                                                first.unitForms()));
    }

    /** The unit most answers are for; on a tie a unit of the food DB before a new one, then the first. */
    static String chosenUnit(List<Attempt> attempts) {
        Map<String, Integer> votes = new LinkedHashMap<>();
        Map<String, Boolean> isNew = new LinkedHashMap<>();
        for (Attempt attempt : attempts) {
            FoodLookupAnswer answer = attempt.answer();
            if (answer != null && answer.unit() != null) {
                votes.merge(answer.unit(), 1, Integer::sum);
                isNew.putIfAbsent(answer.unit(), answer.newUnit());
            }
        }
        return votes.entrySet()
                    .stream()
                    .sorted(Comparator.comparing((Map.Entry<String, Integer> e) -> -e.getValue())
                                      .thenComparing(e -> isNew.get(e.getKey())))
                    .map(Map.Entry::getKey)
                    .findFirst()
                    .orElse(null);
    }

    /** The attempts with an answer for another unit become silent (their numbers are for another portion). */
    private static List<Attempt> onlyUnit(List<Attempt> attempts, String unit) {
        return attempts.stream()
                       .map(a -> a.answer() == null || a.answer().unit() == null || a.answer().unit().equals(unit) ? a
                               : new Attempt(a.label(), null))
                       .toList();
    }

    /**
     * One asked model: its answer, or null when it was silent (failed, timed out or does not know the food); the
     * failure says why it was silent, null when it was not asked.
     */
    record Attempt(String label, FoodLookupAnswer answer, String failure) {

        Attempt(String label, FoodLookupAnswer answer) {
            this(label, answer, null);
        }
    }

    /** "\r\nSzczegóły: G3.6 Flash: nierealna waga porcji: 0.7 g; ..." for the silent models that said why; else "". */
    static String failureDetails(List<Attempt> attempts) {
        List<String> failures = attempts.stream()
                                        .filter(a -> a.answer() == null && a.failure() != null)
                                        .map(a -> a.label() + ": " + a.failure())
                                        .toList();
        return failures.isEmpty() ? "" : "\r\nSzczegóły: " + String.join("; ", failures);
    }

    private static List<ModelVerdict> verdicts(List<Attempt> attempts) {
        return attempts.stream()
                       .map(a -> a.answer() == null
                               ? ModelVerdict.silent(a.label())
                               : ModelVerdict.answer(a.label(), a.answer().carbs(), a.answer().energy(),
                                                     a.answer().flag()))
                       .toList();
    }

    /** Asks these models in parallel and waits for them, at most the timeout; one attempt per model, in order. */
    private List<Attempt> ask(List<FoodLookupModel> models, FoodLookupRequest request) throws InterruptedException {
        String name = request.name();
        String unit = request.unit() == null ? "?" : request.unit();
        int portion = FoodLookupRequest.portion(request.unit());
        List<Future<FoodLookupAnswer>> futures = models.stream()
                                                       .map(model -> executor.submit(() -> model.lookup(request)))
                                                       .toList();
        List<Attempt> attempts = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds + 1L);
        for (int i = 0; i < futures.size(); i++) {
            String label = models.get(i).label();
            FoodLookupAnswer known = null;
            String failure = null;
            try {
                FoodLookupAnswer answer = futures.get(i).get(Math.max(0, deadline - System.nanoTime()),
                                                             TimeUnit.NANOSECONDS);
                log.info("Food lookup '{}' ({} {}): {}", name, portion, unit, answer);
                known = answer.known() ? answer : null;
                if (known == null) {
                    failure = "nie rozpoznał jedzenia";
                }
            } catch (ExecutionException e) {
                // only our own messages are fit for the user; anything else is technical
                failure = e.getCause() instanceof FoodLookupException ? e.getCause().getMessage() : "błąd";
                log.warn("Food lookup '{}' by {} failed: {}", name, label, e.getCause().getMessage());
            } catch (TimeoutException e) {
                futures.get(i).cancel(true);
                failure = "przekroczono czas";
                log.warn("Food lookup '{}' by {} timed out", name, label);
            }
            attempts.add(new Attempt(label, known, failure));
        }
        return attempts;
    }

    private static List<String> labels(List<FoodLookupModel> models) {
        return models.stream().map(FoodLookupModel::label).toList();
    }

    private static double mean(List<FoodLookupAnswer> answers, ToDoubleFunction<FoodLookupAnswer> value) {
        return answers.stream().mapToDouble(value).average().orElse(0);
    }

    /** The enabled models with a key: the {@code escalation} ones (stage 2) or the others (stage 1). */
    static List<FoodLookupModel> createModels(AiProperties properties, boolean escalation) {
        List<FoodLookupModel> models = new ArrayList<>();
        for (AiProperties.Model model : properties.getModels()) {
            if (!model.isEnabled() || model.isEscalation() != escalation) {
                continue;
            }
            if (StringUtils.isBlank(model.getLabel())) {
                model.setLabel(model.getModel());
            }
            int timeout = properties.getFoodLookupTimeoutSeconds();
            switch (StringUtils.defaultString(model.getProvider()).toLowerCase()) {
                case "claude" -> {
                    if (StringUtils.isBlank(properties.getAnthropicApiKey())) {
                        log.warn("Food lookup: no ANTHROPIC_API_KEY, skipping {}", model.getLabel());
                    } else {
                        models.add(new ClaudeFoodLookup(properties.getAnthropicApiKey(), model, timeout));
                    }
                }
                case "gemini" -> {
                    if (StringUtils.isBlank(properties.getGeminiApiKey())) {
                        log.warn("Food lookup: no GEMINI_API_KEY, skipping {}", model.getLabel());
                    } else {
                        models.add(new GeminiFoodLookup(properties.getGeminiBaseUrl(), properties.getGeminiApiKey(),
                                                        model, timeout));
                    }
                }
                default -> throw new IllegalStateException("Unknown ai.models provider: " + model.getProvider());
            }
        }
        return models;
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
