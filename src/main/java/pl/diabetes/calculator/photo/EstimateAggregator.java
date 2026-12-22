package pl.diabetes.calculator.photo;

import org.apache.commons.lang3.StringUtils;
import pl.diabetes.calculator.ai.EstimateAssessor;
import pl.diabetes.calculator.ai.ModelVerdict;
import pl.diabetes.calculator.helpers.Emoji;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.Set;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;

import static pl.diabetes.calculator.helpers.MessageResponseUtil.DOT;
import static pl.diabetes.calculator.helpers.MessageResponseUtil.ENTER;
import static pl.diabetes.calculator.helpers.MessageResponseUtil.SEPARATOR;

/**
 * Combines the models' answers into one result: agreement flag, rounded mean values, safety checks and the message
 * shown to the user. Pure logic, no I/O.
 */
public class EstimateAggregator {

    private static final int MAX_MEAL_NAME_LENGTH = 100;
    private static final Locale POLISH = Locale.forLanguageTag("pl-PL");
    private static final int MAX_QUESTIONS = 3;

    private final AiProperties properties;
    private final EstimateAssessor assessor;

    public EstimateAggregator(AiProperties properties) {
        this.properties = properties;
        this.assessor = new EstimateAssessor(properties);
    }

    /**
     * One model's result: either an estimate or a Polish error message. {@code failedCostUsd} is the cost of a failed
     * call that was still billed (null when unknown or the call is a success).
     */
    public record Outcome(String label, ModelEstimate estimate, String error, Double failedCostUsd, String rawAnswer) {

        public Outcome(String label, ModelEstimate estimate, String error, Double failedCostUsd) {
            this(label, estimate, error, failedCostUsd, null);
        }

        public Outcome(String label, ModelEstimate estimate, String error) {
            this(label, estimate, error, null, null);
        }

        public static Outcome success(ModelEstimate estimate) {
            return new Outcome(estimate.modelLabel(), estimate, null, null, estimate.rawAnswer());
        }

        public static Outcome failure(String label, String error) {
            return new Outcome(label, null, error, null);
        }

        public static Outcome failure(String label, String error, Double billedCostUsd) {
            return new Outcome(label, null, error, billedCostUsd);
        }

        public static Outcome failure(String label, String error, Double billedCostUsd, String rawAnswer) {
            return new Outcome(label, null, error, billedCostUsd, rawAnswer);
        }

        /** Cost of this call in USD, whether it succeeded or not; null when unknown. */
        public Double costUsd() {
            return estimate != null ? estimate.costUsd() : failedCostUsd;
        }
    }

    /** Whether the second-stage models must be asked; see {@link #escalationReason(List)}. */
    public boolean needsEscalation(List<Outcome> firstStage) {
        return escalationReason(firstStage).isPresent();
    }

    /**
     * Why the second-stage models must be asked (Polish, shown to the user), empty when not: some first-stage model
     * was silent, the models' values do not agree, or they are not sure of them (the shared rules of
     * {@link EstimateAssessor}). Also empty when every first-stage model was silent: nothing more is asked then
     * ({@link #allSilent(List)}).
     */
    public Optional<String> escalationReason(List<Outcome> firstStage) {
        EstimateAssessor.StageOneDecision decision = assessor.afterStageOne(verdicts(firstStage), true);
        return decision.next() == EstimateAssessor.Next.ESCALATE ? Optional.of(decision.reason()) : Optional.empty();
    }

    /**
     * The photo model's own confidence as a flag: high and medium green, low red. "Medium" is the usual answer for a
     * photo (about 65% of the calls in the 2026-12-03 benchmark), so it must not count as unsure.
     */
    static AgreementFlag flagOf(ModelEstimate.Confidence confidence) {
        return switch (confidence) {
            case HIGH, MEDIUM -> AgreementFlag.GREEN;
            case LOW -> AgreementFlag.RED;
        };
    }

    private static List<ModelVerdict> verdicts(List<Outcome> outcomes) {
        return outcomes.stream()
                       .map(o -> o.estimate() == null
                               ? ModelVerdict.silent(o.label())
                               : ModelVerdict.answer(o.label(), o.estimate().carbs(), o.estimate().energy(),
                                                     flagOf(o.estimate().confidence())))
                       .toList();
    }

    public PhotoEstimateResponse aggregate(List<Outcome> outcomes) {
        return aggregate(outcomes, null, List.of());
    }

    /**
     * @param escalationReason why the second-stage models were asked ({@link #escalationReason(List)}), null when not
     * @param escalated        labels of the second-stage models asked (may be empty)
     */
    public PhotoEstimateResponse aggregate(List<Outcome> outcomes, String escalationReason, List<String> escalated) {
        return aggregate(outcomes, escalationReason, escalated, false);
    }

    /** True when not a single model has an estimate (all of them failed or timed out). */
    public static boolean allSilent(List<Outcome> outcomes) {
        return !outcomes.isEmpty() && outcomes.stream().allMatch(o -> o.estimate() == null);
    }

    /**
     * @param stageTwoSkipped true when every first-stage model was silent, so the second stage was not asked at all
     */
    public PhotoEstimateResponse aggregate(List<Outcome> outcomes, String escalationReason, List<String> escalated,
                                           boolean stageTwoSkipped) {
        List<ModelEstimate> estimates = outcomes.stream().filter(o -> o.estimate() != null).map(Outcome::estimate).toList();
        List<Outcome> failures = outcomes.stream().filter(o -> o.estimate() == null).toList();

        // every billed call counts, answered or not
        List<Double> costs = outcomes.stream().map(Outcome::costUsd).filter(c -> c != null).toList();
        Double totalCost = costs.isEmpty() ? null : costs.stream().mapToDouble(Double::doubleValue).sum();

        if (estimates.isEmpty()) {
            StringBuilder message = new StringBuilder(Emoji.ERROR.getUnicode() + " Nie udało się oszacować posiłku:" + ENTER);
            failures.forEach(f -> message.append(errorLine(f)));
            if (stageTwoSkipped) {
                message.append("Powód: ").append(EstimateAssessor.silentModels(failures.size(), outcomes.size()))
                       .append(". Nie przechodzę do drugiego etapu analizy.").append(ENTER);
            }
            message.append(costLineOfCosts(costs));
            return PhotoEstimateResponse.rejected(message.toString().strip()).withCostUsd(totalCost);
        }

        List<ModelVerdict> verdicts = verdicts(outcomes);
        EstimateAssessor.Assessment assessment = assessor.assess(verdicts, !escalated.isEmpty());
        AgreementFlag flag = assessment.flag();
        // an outlier that the others outvote counts neither in the values nor in the flag
        List<ModelEstimate> kept = estimates.stream()
                                            .filter(e -> !e.modelLabel().equals(assessment.excluded()))
                                            .toList();
        int carbs = roundedMean(kept, ModelEstimate::carbs);
        int energy = roundedMean(kept, ModelEstimate::energy);
        int fat = roundedMean(kept, ModelEstimate::fat);
        int protein = roundedMean(kept, ModelEstimate::protein);
        List<String> reasons = new ArrayList<>();
        StringBuilder message = new StringBuilder();
        boolean disagree = false;
        if (kept.size() == 1) {
            message.append(flag.icon()).append(" Brak porównania – odpowiedział tylko jeden model").append(ENTER);
            reasons.add("Odpowiedział tylko jeden model, więc nie da się sprawdzić wyniku.");
        } else {
            List<ModelVerdict> answers = verdicts.stream()
                                                 .filter(v -> v.answered() && !v.label().equals(assessment.excluded()))
                                                 .toList();
            EstimateAssessor.Spread carbsSpread = assessor.spread(answers, ModelVerdict::carbs,
                                                                  properties.getCarbsAbsoluteTolerance());
            EstimateAssessor.Spread energySpread = assessor.spread(answers, ModelVerdict::energy,
                                                                   properties.getEnergyAbsoluteTolerance());
            AgreementFlag agreement = carbsSpread.flag().worse(energySpread.flag());
            String carbsDelta = Emoji.WHEAT.getUnicode() + " " + Math.round(carbsSpread.percent()) + "% ("
                    + Math.round(carbsSpread.difference()) + " g)";
            String energyDelta = Emoji.FIRE.getUnicode() + " " + Math.round(energySpread.percent()) + "% ("
                    + Math.round(energySpread.difference()) + " kcal)";
            // one line for the reason text, one dashed line per value under the agreement header
            String spreads = carbsDelta + ", " + energyDelta;
            String spreadLines = ENTER + "- " + carbsDelta + ENTER + "- " + energyDelta + ENTER;
            disagree = agreement == AgreementFlag.RED;
            if (disagree) {
                message.append(flag.icon()).append(" Różnica między modelami za duża:").append(spreadLines);
                message.append(Emoji.WARNING.getUnicode())
                       .append(" Wymaganie jakości niespełnione – sprawdź wartości przed dodaniem")
                       .append(ENTER);
                reasons.add("Modele różnią się o więcej niż " + properties.getYellowMaxPercent() + "% ("
                                    + spreads + ").");
            } else {
                message.append(flag.icon()).append(" Zgodność modeli:").append(spreadLines);
                if (flag == AgreementFlag.RED) {
                    message.append(Emoji.WARNING.getUnicode())
                           .append(" Wymaganie jakości niespełnione – sprawdź wartości przed dodaniem")
                           .append(ENTER);
                }
            }
        }
        if (assessment.reasonText() != null) {
            message.append("Powód: ").append(assessment.reasonText()).append(ENTER);
        }
        // both stages were asked and at least 2 of those models gave no answer: the user must confirm
        boolean tooManySilent = !escalated.isEmpty() && failures.size() >= 2;
        String silentReason = EstimateAssessor.silentModels(failures.size(), outcomes.size());
        if (!escalated.isEmpty()) {
            message.append(Emoji.REPEAT.getUnicode()).append(" ")
                   .append(StringUtils.defaultIfBlank(escalationReason, "Modele podstawowe różniły się"))
                   .append(" – dopytano: ").append(String.join(", ", escalated)).append(ENTER);
        }

        ModelEstimate representative = closestTo(kept, carbs);
        message.append(ENTER).append(Emoji.NOTEPAD.getUnicode()).append(" Lista składników");
        if (kept.size() > 1) {
            message.append(" (wg ").append(representative.modelLabel()).append(")");
        }
        message.append(":").append(ENTER);
        for (ModelEstimate.Item item : representative.items()) {
            message.append(DOT).append(item.name()).append(" (").append(nutrients(item.carbs(), item.fat(),
                                                                                    item.protein(), item.energy()))
                   .append(")").append(ENTER);
        }

        message.append(SEPARATOR).append(Emoji.EQUALITY_SIGN.getUnicode()).append(" Suma");
        if (kept.size() > 1) {
            message.append(" (średnia modeli)");
        }
        message.append(":").append(ENTER)
               .append(Emoji.WHEAT.getUnicode()).append(" ").append(carbs).append(" g").append(ENTER)
               .append(Emoji.BUTTER.getUnicode()).append(" ").append(fat).append(" g").append(ENTER)
               .append(Emoji.EGG.getUnicode()).append(" ").append(protein).append(" g").append(ENTER)
               .append(Emoji.FIRE.getUnicode()).append(" ").append(energy).append(" kcal").append(ENTER);

        // On disagreement each model's difference from the average shows which one is off.
        boolean showDeviation = disagree;
        double carbsMean = kept.stream().mapToInt(ModelEstimate::carbs).average().orElse(0);
        double energyMean = kept.stream().mapToInt(ModelEstimate::energy).average().orElse(0);
        ModelEstimate furthest = kept.size() > 2
                ? kept.stream().max(Comparator.comparingDouble(e -> Math.abs(e.carbs() - carbsMean))).orElseThrow()
                : null;
        // three empty lines between the sum and the models
        message.append(ENTER).append(ENTER).append(ENTER);
        message.append(SEPARATOR).append(Emoji.ROBOT.getUnicode())
               .append(showDeviation ? " Modele (różnica od średniej):" : " Modele:").append(ENTER);
        for (ModelEstimate estimate : estimates) {
            message.append(DOT).append(estimate.modelLabel()).append(": ").append(Emoji.WHEAT.getUnicode()).append(" ")
                   .append(estimate.carbs()).append(" g");
            if (showDeviation) {
                message.append(deviation(estimate.carbs(), carbsMean));
            }
            message.append(", ").append(Emoji.FIRE.getUnicode()).append(" ").append(estimate.energy()).append(" kcal");
            if (showDeviation) {
                message.append(deviation(estimate.energy(), energyMean));
                if (estimate == furthest) {
                    message.append(" – najdalej od średniej");
                }
            }
            if (kept.size() < estimates.size() && !kept.contains(estimate)) {
                message.append(" – pominięty (odstający)");
            } else if (estimate.confidence() == ModelEstimate.Confidence.LOW) {
                message.append(" (niska pewność)");
                reasons.add(estimate.modelLabel() + " ocenia swoją pewność jako niską.");
            }
            message.append(ENTER);
        }

        if (carbs > properties.getMaxCarbs()) {
            reasons.add("Bardzo dużo węglowodanów: " + carbs + " g (limit " + properties.getMaxCarbs() + " g).");
        }
        if (energy > properties.getMaxEnergy()) {
            reasons.add("Bardzo dużo energii: " + energy + " kcal (limit " + properties.getMaxEnergy() + " kcal).");
        }
        for (String reason : reasons) {
            message.append(Emoji.WARNING.getUnicode()).append(" ").append(reason).append(ENTER);
        }
        for (ModelEstimate estimate : estimates) {
            if (StringUtils.isNotBlank(estimate.remarks())) {
                message.append(Emoji.WARNING.getUnicode()).append(" ").append(estimate.modelLabel()).append(": ")
                       .append(estimate.remarks()).append(ENTER);
            }
        }
        failures.forEach(f -> message.append(errorLine(f)));
        message.append(costLineOfCosts(costs));

        String mealName = StringUtils.abbreviate(representative.items()
                                                               .stream()
                                                               .map(ModelEstimate.Item::name)
                                                               .collect(Collectors.joining(", ")), MAX_MEAL_NAME_LENGTH);
        List<String> confirmReasons = new ArrayList<>(reasons);
        if (tooManySilent) {
            confirmReasons.add(silentReason);
        }
        return new PhotoEstimateResponse(flag, true, !confirmReasons.isEmpty(),
                                         confirmReasons.isEmpty() ? null : String.join("\n", confirmReasons),
                                         message.toString().strip(), mealName, carbs, energy, fat, protein,
                                         // the models agree and are sure: a question would only delay a result that is already good
                                         flag == AgreementFlag.GREEN ? List.of() : questions(estimates), null,
                                         null).withCostUsd(totalCost);
    }

    /**
     * The models' questions to the user, without blanks and repeats, at most {@value MAX_QUESTIONS}. Models do not see
     * each other's questions, so the same question comes back worded differently ("Czy sos jest słodki?" and "Czy
     * ten sos jest słodzony?"); questions with mostly the same key words count as repeats, the first one is kept.
     */
    static List<String> questions(List<ModelEstimate> estimates) {
        List<String> unique = new ArrayList<>();
        List<Set<String>> keys = new ArrayList<>();
        for (ModelEstimate estimate : estimates) {
            String question = StringUtils.strip(estimate.question());
            if (StringUtils.isEmpty(question)) {
                continue;
            }
            Set<String> key = keyWords(question);
            if (keys.stream().noneMatch(known -> sameQuestion(known, key))) {
                unique.add(question);
                keys.add(key);
            }
        }
        return unique.stream().limit(MAX_QUESTIONS).toList();
    }

    private static final Set<String> QUESTION_FILLERS = Set.of("czy", "jest", "sa", "to", "ten", "ta", "te", "na", "w", "z",
                                                               "i", "a", "do", "po", "od", "sie", "nie", "tak", "jaki",
                                                               "jaka", "jakie", "ile", "co", "czym", "jakim");

    /** Lowercase words without diacritics and filler words, cut to 4 letters so Polish endings do not matter. */
    private static Set<String> keyWords(String question) {
        String plain = Normalizer.normalize(question.toLowerCase(POLISH).replace('ł', 'l'), Normalizer.Form.NFD)
                                 .replaceAll("\\p{M}", "");
        Set<String> words = new LinkedHashSet<>();
        for (String word : plain.split("[^a-z0-9]+")) {
            if (!word.isEmpty() && !QUESTION_FILLERS.contains(word)) {
                words.add(StringUtils.left(word, 4));
            }
        }
        return words;
    }

    /** At least 60% of the key words of the shorter question appear in the other one. */
    private static boolean sameQuestion(Set<String> a, Set<String> b) {
        if (a.isEmpty() || b.isEmpty()) {
            return a.equals(b);
        }
        long common = a.stream().filter(b::contains).count();
        return common >= Math.ceil(Math.min(a.size(), b.size()) * 0.6);
    }

    private static int roundedMean(List<ModelEstimate> estimates, ToIntFunction<ModelEstimate> value) {
        return (int) Math.round(estimates.stream().mapToInt(value).average().orElse(0));
    }

    /** The model whose carbs are closest to the mean; its food list is shown (lists of different models don't match). */
    private static ModelEstimate closestTo(List<ModelEstimate> estimates, int carbs) {
        return estimates.stream().min(Comparator.comparingInt(e -> Math.abs(e.carbs() - carbs))).orElseThrow();
    }

    /** " (+25%)" style difference of a value from the models' mean; empty when the mean is 0. */
    private static String deviation(int value, double mean) {
        if (mean == 0) {
            return "";
        }
        long percent = Math.round((value - mean) * 100 / mean);
        return " (" + (percent > 0 ? "+" : "") + percent + "%)";
    }

    /**
     * "💰 Koszt zapytania: ~0,016 zł (2 modele)" for the answered models' calls, see {@link #costLineOfCosts(List)}.
     */
    static String costLine(List<ModelEstimate> estimates) {
        return costLineOfCosts(estimates.stream().map(ModelEstimate::costUsd).filter(c -> c != null).toList());
    }

    /**
     * "💰 Koszt zapytania: ~0,016 zł (2 modele)": the summed cost of the given calls (USD), in złoty at the fixed rate;
     * empty when the list is empty. The calls are all billed calls of the request, failed ones included.
     */
    static String costLineOfCosts(List<Double> costs) {
        if (costs.isEmpty()) {
            return "";
        }
        double pln = costs.stream().mapToDouble(Double::doubleValue).sum() * AiProperties.USD_TO_PLN;
        String amount = String.format(POLISH, pln < 1 ? "%.3f" : "%.2f", pln);
        return Emoji.MONEY.getUnicode() + " Koszt zapytania: ~" + amount + " zł (" + models(costs.size()) + ")" + ENTER;
    }

    /** "1 model", "2 modele", "5 modeli" (Polish plural). */
    private static String models(int count) {
        int lastTwo = count % 100;
        int last = count % 10;
        if (count == 1) {
            return "1 model";
        }
        return count + (last >= 2 && last <= 4 && (lastTwo < 12 || lastTwo > 14) ? " modele" : " modeli");
    }

    private static String nutrients(int carbs, int fat, int protein, int energy) {
        return Emoji.WHEAT.getUnicode() + " " + carbs + " g, " + Emoji.BUTTER.getUnicode() + " " + fat + " g, "
                + Emoji.EGG.getUnicode() + " " + protein + " g, " + Emoji.FIRE.getUnicode() + " " + energy + " kcal";
    }

    private static String errorLine(Outcome failure) {
        return Emoji.ERROR.getUnicode() + " " + failure.label() + ": " + failure.error() + ENTER;
    }
}
