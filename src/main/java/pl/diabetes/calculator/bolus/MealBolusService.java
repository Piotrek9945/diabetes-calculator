package pl.diabetes.calculator.bolus;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.model.entity.MealBolus;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.report.ReportProperties;
import pl.diabetes.calculator.report.metrics.MealImpactAnalyzer;
import pl.diabetes.calculator.repository.MealBolusRepository;

import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

/**
 * The context-aware meal bolus (AD-20): the dose now from the live context ({@link BolusContextService},
 * {@link BolusCalculator}); for each submission it is logged in {@code meal_bolus}. It never fails the submission: on
 * any error there is no proposal and the reply has no dose.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class MealBolusService {

    private final BolusContextService contextService;
    private final MealBolusRepository repository;
    private final MealBolusProperties properties;
    private final ReportProperties reportProperties;

    /**
     * The dose now for the request's foods (they are in Nightscout already), logged in {@code meal_bolus}.
     *
     * @return null when it is switched off, the request has less than 1 g of carbs or there is no proposal
     */
    public BolusProposal proposeAndLog(List<SingleFoodQueryResult> justAdded) {
        double carbs = carbsOf(justAdded);
        if (carbs < 1) { // no WW line in the reply either
            return null;
        }
        try {
            BolusProposal proposal = calculate(justAdded, carbs);
            if (proposal != null) {
                save(justAdded, proposal);
            }
            return properties.isEnabled() ? proposal : null;
        } catch (RuntimeException e) {
            log.warn("Meal bolus proposal failed", e);
            return null;
        }
    }

    /**
     * The dose now (the reminder, the meal view, undo), not logged.
     *
     * @return null when it is switched off or there is no proposal
     */
    public BolusProposal propose() {
        if (!properties.isEnabled()) {
            return null;
        }
        try {
            return calculate(List.of(), 0);
        } catch (RuntimeException e) {
            log.warn("Meal bolus now failed", e);
            return null;
        }
    }

    private BolusProposal calculate(List<SingleFoodQueryResult> justAdded, double carbs) {
        Instant now = Instant.now();
        String window = MealImpactAnalyzer.window(now.atZone(reportProperties.zoneId())
                                                     .getHour());
        return BolusCalculator.propose(contextService.load(now, justAdded), properties, window, carbs);
    }

    private static double carbsOf(List<SingleFoodQueryResult> foods) {
        return foods.stream()
                    .filter(f -> f.getCarbEquivalent() != null)
                    .mapToDouble(f -> f.getCarbEquivalent()
                                       .getGrams())
                    .sum();
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private void save(List<SingleFoodQueryResult> foods, BolusProposal b) {
        try {
            BolusContext c = b.context();
            MealBolus row = new MealBolus();
            row.setCreatedAt(c.at());
            row.setFoods(foods.stream()
                              .map(f -> f.getItem() == null ? "?" : f.getItem()
                                                                     .getName())
                              .collect(Collectors.joining(", ")));
            row.setMealWindow(b.window());
            row.setCarbs(b.carbs());
            row.setCurrentDose(c.carbRatio() == null ? null : round(b.requestCarbs() / c.carbRatio()));
            row.setProposedDose(b.proposedDose());
            row.setFullMealDose(b.fullMealDose());
            row.setFraction(b.fraction());
            row.setMealPart(b.mealPart());
            row.setCorrection(b.correction());
            row.setTrend(b.trend());
            row.setIobPart(b.iobPart());
            row.setSafetyFactor(b.safetyFactor());
            row.setSafetyNote(b.safetyNote());
            row.setBolusIob(c.balance() == null ? null : round(c.balance()
                                                                   .bolusIob()));
            row.setBasalIob(c.basalIob());
            row.setCorrectionIsf(b.correctionIsf());
            row.setAverageIsf(c.averageIsf());
            row.setBg(c.bg());
            row.setDelta15(c.delta15());
            row.setIob(c.iob());
            row.setCob(c.cob());
            row.setIsf(c.isf());
            row.setTargetBg(c.targetBg());
            row.setCarbRatio(c.carbRatio());
            row.setProfilePercent(c.profilePercent());
            row.setSteps(c.stepsLastHour());
            row.setActivityFactor(b.activityFactor());
            row.setMissing(c.missing()
                            .isEmpty() ? null : String.join(", ", c.missing()));
            repository.save(row);
        } catch (RuntimeException e) {
            log.warn("Meal bolus proposal was not logged", e);
        }
    }
}
