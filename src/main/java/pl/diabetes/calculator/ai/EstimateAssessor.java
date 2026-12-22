package pl.diabetes.calculator.ai;

import pl.diabetes.calculator.photo.AgreementFlag;
import pl.diabetes.calculator.photo.AiProperties;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * The one set of rules behind the agreement flag and the two model stages, shared by the meal photo estimate and the
 * AI food lookup ("Dodaj posiłek"). Pure logic, no I/O. A silent model is one that gave no usable answer (failed, timed
 * out, unrealistic answer or "I do not know this food").
 *
 * <p>After stage 1: all models silent → stop (stage 2 is not asked); some silent, or the flag is not green → stage 2.
 * The final flag is the worst of: the spread between the models' values (carbs and kcal), their own confidence (a
 * majority of the answering models), and silence (one answer only → yellow; stage 2 asked and 2+ silent → red).
 *
 * <p>With 3+ answers and a spread that is not green, the model furthest from the median is left out of the spread, the
 * confidence and the values, whether or not the rest then agree: three models that agree outvote one that answered
 * for something else (e.g. a whole apple instead of a bite).
 */
public class EstimateAssessor {

    private static final int MIN_SILENT_FOR_RED = 2;

    private final AiProperties properties;

    public EstimateAssessor(AiProperties properties) {
        this.properties = properties;
    }

    /**
     * Spread of one value across models: the largest deviation of any answer from the mean, |value / mean - 1|, in
     * percent. {@code difference} is max - min.
     */
    public record Spread(double percent, double difference, AgreementFlag flag) {
    }

    public enum Next {STOP, ESCALATE, DONE}

    /**
     * @param reason why stage 2 is asked (ESCALATE) or why nothing more is asked (STOP: shown after "Powód: "); else null
     */
    public record StageOneDecision(Next next, String reason) {
    }

    /**
     * @param reasons  what makes the flag not green, in the order delta, confidence, silence, then a note on the
     *                 outlier left out; empty when green and nothing was left out
     * @param excluded label of the outlier model left out of the values and the flag, null when none
     */
    public record Assessment(AgreementFlag flag, List<String> reasons, String excluded) {

        /** "Δ 20%; (2/4) modele bez odpowiedzi", null when there is nothing to say. */
        public String reasonText() {
            return reasons.isEmpty() ? null : String.join("; ", reasons);
        }
    }

    public StageOneDecision afterStageOne(List<ModelVerdict> stageOne, boolean stageTwoConfigured) {
        long answered = stageOne.stream().filter(ModelVerdict::answered).count();
        if (!stageOne.isEmpty() && answered == 0) {
            return new StageOneDecision(Next.STOP, silentModels(stageOne.size(), stageOne.size())
                    + (stageTwoConfigured ? ". Nie przechodzę do drugiego etapu analizy." : ""));
        }
        if (answered < stageOne.size()) {
            return new StageOneDecision(Next.ESCALATE, "Nie wszystkie modele podstawowe odpowiedziały");
        }
        List<ModelVerdict> answers = withoutOutlier(stageOne.stream().filter(ModelVerdict::answered).toList());
        if (answers.size() >= 2 && deltaFlag(answers) != AgreementFlag.GREEN) {
            return new StageOneDecision(Next.ESCALATE, "Modele podstawowe różniły się");
        }
        if (confidenceFlag(answers) != AgreementFlag.GREEN) {
            return new StageOneDecision(Next.ESCALATE, "Niska pewność: "
                    + String.join(", ", answers.stream().filter(a -> a.confidence() != AgreementFlag.GREEN)
                                               .map(ModelVerdict::label).toList()));
        }
        // a single configured model has nothing to be compared with
        return answers.size() == 1 ? new StageOneDecision(Next.ESCALATE, "Odpowiedział tylko jeden model")
                                   : new StageOneDecision(Next.DONE, null);
    }

    /**
     * @param all           every asked model of all asked stages
     * @param stageTwoAsked whether the second stage was asked
     */
    public Assessment assess(List<ModelVerdict> all, boolean stageTwoAsked) {
        List<ModelVerdict> allAnswers = all.stream().filter(ModelVerdict::answered).toList();
        ModelVerdict outlier = outlier(allAnswers);
        List<ModelVerdict> answers = outlier == null ? allAnswers
                : allAnswers.stream().filter(a -> a != outlier).toList();
        int silent = all.size() - allAnswers.size();
        AgreementFlag flag = AgreementFlag.GREEN;
        List<String> reasons = new ArrayList<>();

        if (answers.size() >= 2) {
            AgreementFlag delta = deltaFlag(answers);
            if (delta != AgreementFlag.GREEN) {
                flag = flag.worse(delta);
                reasons.add(AgreementFlag.DELTA + " " + Math.round(decisiveSpread(answers).percent()) + "%");
            }
        }
        AgreementFlag confidence = confidenceFlag(answers);
        if (confidence != AgreementFlag.GREEN) {
            flag = flag.worse(confidence);
            reasons.add("niska pewność modeli (" + String.join(", ", answers.stream()
                    .filter(a -> a.confidence() != AgreementFlag.GREEN)
                    .map(a -> a.label() + " " + a.confidence().icon()).toList()) + ")");
        }
        if (stageTwoAsked && silent >= MIN_SILENT_FOR_RED) {
            flag = flag.worse(AgreementFlag.RED);
            reasons.add(silentModels(silent, all.size()));
        } else if (answers.size() == 1) {
            flag = flag.worse(AgreementFlag.YELLOW);
            reasons.add(silent > 0 ? silentModels(silent, all.size()) : "odpowiedział tylko jeden model");
        }
        if (outlier != null) {
            reasons.add("pominięto odstający model: " + outlier.label());
        }
        return new Assessment(flag, List.copyOf(reasons), outlier == null ? null : outlier.label());
    }

    /**
     * The one model to leave out, or null: with 3+ answers whose spread is not green, the model furthest from the
     * median (carbs and kcal, each in units of its absolute tolerance). It is left out even when the rest still
     * disagree; when everyone agrees nobody is left out.
     */
    public ModelVerdict outlier(List<ModelVerdict> answers) {
        if (answers.size() < 3 || deltaFlag(answers) == AgreementFlag.GREEN) {
            return null;
        }
        double medianCarbs = median(answers.stream().mapToDouble(ModelVerdict::carbs).sorted().toArray());
        double medianEnergy = median(answers.stream().mapToDouble(ModelVerdict::energy).sorted().toArray());
        return answers.stream().max(java.util.Comparator.comparingDouble(a -> Math.max(
                Math.abs(a.carbs() - medianCarbs) / Math.max(1, properties.getCarbsAbsoluteTolerance()),
                Math.abs(a.energy() - medianEnergy) / Math.max(1, properties.getEnergyAbsoluteTolerance())))).orElseThrow();
    }

    /** The answers without {@link #outlier(List)}. */
    public List<ModelVerdict> withoutOutlier(List<ModelVerdict> answers) {
        ModelVerdict outlier = outlier(answers);
        return outlier == null ? answers : answers.stream().filter(a -> a != outlier).toList();
    }

    private static double median(double[] sorted) {
        int n = sorted.length;
        return n == 0 ? 0 : n % 2 == 1 ? sorted[n / 2] : (sorted[n / 2 - 1] + sorted[n / 2]) / 2;
    }

    /** The worse of the carbs spread and the kcal spread; GREEN for fewer than two answers. */
    public AgreementFlag deltaFlag(List<ModelVerdict> answers) {
        return answers.size() < 2 ? AgreementFlag.GREEN : decisiveSpread(answers).flag();
    }

    /** The spread of the value that decides the delta flag (on a tie the larger percent). */
    public Spread decisiveSpread(List<ModelVerdict> answers) {
        Spread carbs = spread(answers, ModelVerdict::carbs, properties.getCarbsAbsoluteTolerance());
        Spread energy = spread(answers, ModelVerdict::energy, properties.getEnergyAbsoluteTolerance());
        if (carbs.flag() != energy.flag()) {
            return carbs.flag().ordinal() > energy.flag().ordinal() ? carbs : energy;
        }
        return carbs.percent() >= energy.percent() ? carbs : energy;
    }

    public Spread spread(List<ModelVerdict> answers, ToDoubleFunction<ModelVerdict> value, double absoluteTolerance) {
        double min = answers.stream().mapToDouble(value).min().orElse(0);
        double max = answers.stream().mapToDouble(value).max().orElse(0);
        double mean = answers.stream().mapToDouble(value).average().orElse(0);
        // the largest |value / mean - 1| of any answer, in percent
        double percent = mean == 0 ? 0 : answers.stream().mapToDouble(value)
                                                .map(v -> Math.abs(v / mean - 1) * 100.0).max().orElse(0);
        AgreementFlag flag;
        if (max - min <= absoluteTolerance || percent <= properties.getGreenMaxPercent()) {
            flag = AgreementFlag.GREEN;
        } else if (percent <= properties.getYellowMaxPercent()) {
            flag = AgreementFlag.YELLOW;
        } else {
            flag = AgreementFlag.RED;
        }
        return new Spread(percent, max - min, flag);
    }

    /**
     * The models' own confidence: not green when at least half of the answering models are not green, then the worst of
     * those. One unsure model out of four does not spoil the result; with two models it is the worse one.
     */
    public AgreementFlag confidenceFlag(List<ModelVerdict> answers) {
        List<AgreementFlag> unsure = answers.stream().map(ModelVerdict::confidence)
                                            .filter(c -> c != null && c != AgreementFlag.GREEN).toList();
        if (answers.isEmpty() || unsure.size() * 2 < answers.size()) {
            return AgreementFlag.GREEN;
        }
        return unsure.stream().reduce(AgreementFlag.GREEN, AgreementFlag::worse);
    }

    /** "(2/4) modele bez odpowiedzi" */
    public static String silentModels(int silent, int asked) {
        return "(" + silent + "/" + asked + ") modele bez odpowiedzi";
    }
}
