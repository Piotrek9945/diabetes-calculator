package pl.diabetes.calculator.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import pl.diabetes.calculator.cache.DuplicateMealGuard;
import pl.diabetes.calculator.cache.LastSubmissionCache;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.BolusCalculator;
import pl.diabetes.calculator.bolus.MealBolusProperties;
import pl.diabetes.calculator.bolus.MealBolusService;
import pl.diabetes.calculator.bolus.MealsSinceBolus;
import pl.diabetes.calculator.cache.ProfileCache;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.equivalent.calculator.ExtendedCarbsPlanner;
import pl.diabetes.calculator.equivalent.calculator.model.CarbEquivalent;
import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;
import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;
import pl.diabetes.calculator.helpers.Emoji;
import pl.diabetes.calculator.helpers.MealMessage;
import pl.diabetes.calculator.helpers.MessageResponseUtil;
import pl.diabetes.calculator.helpers.NumberUtil;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;


@Slf4j
@Service
@RequiredArgsConstructor
public class MealService {


    private final MealSubmitScheduler mealSubmitScheduler;
    private final ProfileCache profileCache;
    private final LastSubmissionCache lastSubmissionCache;
    private final MealHistoryRepository mealHistoryRepository;
    private final DuplicateMealGuard duplicateMealGuard;
    private final ApplicationEventPublisher eventPublisher;
    private final ExtendedCarbsPlanner extendedCarbsPlanner;
    private final NightscoutWriteClient nightscoutClient;
    private final MealBolusService mealBolusService;
    private final MealsSinceBolus mealsSinceBolus;
    private final MealBolusProperties mealBolusProperties;

    private static String getDuplicateMealMessage(List<SingleFoodQueryResult> results) {
        List<String> foodRows = new ArrayList<>();
        results.forEach(result -> SingleFoodQueryResult.addFoodItemRow(foodRows,
                                                                       result.getCount(),
                                                                       result.getCountModifier(),
                                                                       result.getItem()));
        List<String> response = new ArrayList<>();
        response.add(Emoji.ERROR.getUnicode() + " Pominięto, ten sam posiłek został dodany mniej niż minutę temu:");
        foodRows.forEach(row -> response.add(MessageResponseUtil.DOT + row));
        return String.join(MessageResponseUtil.ENTER, response);
    }

    /** A meal with the given values; fat and protein are optional (WBT uses kcal when given, else fat and protein). */
    public String addCustomMeal(String name, Integer carbs, Integer energy, Integer fat, Integer protein) {
        FoodItem foodItem = new FoodItem();
        if (StringUtils.isBlank(name)) {
            foodItem.setName("dodany ręcznie");
        } else {
            foodItem.setName(name);
        }
        foodItem.setPortion(1);
        foodItem.setUnit(SingleFoodQueryResult.NO_UNIT);
        foodItem.setCarbs(carbs == null ? null : carbs.doubleValue());
        foodItem.setEnergy(energy);
        foodItem.setFat(fat);
        foodItem.setProtein(protein);
        SingleFoodQueryResult result = new SingleFoodQueryResult(new FoodQueryResult(CountModifier.NORMAL, 1.0,
                                                                                     foodItem, false));
        return submitMeals(List.of(result));
    }

    public String submitMeals(List<SingleFoodQueryResult> results) {
        String rejected = overDoseLimit(results);
        if (rejected != null) {
            return rejected;
        }
        if (!duplicateMealGuard.tryRegister(results)) {
            return getDuplicateMealMessage(results);
        }
        List<SingleFoodQueryResult> sent = new ArrayList<>();
        try {
            for (SingleFoodQueryResult result : results) {
                MealHistory history = new MealHistory(result);
                mealHistoryRepository.save(history);
                mealHistoryRepository.flush();
                result.setAddedAt(Instant.now());
                MealCache.addFood(result);
                mealSubmitScheduler.scheduleMeal();
                lastSubmissionCache.addCarb(result);
                if (result.getNightscoutCarbId() != null) {
                    // Kept with the row, so the food can be changed or deleted later ("Wyświetl podany posiłek").
                    history.setNightscoutCarbId(result.getNightscoutCarbId());
                    history.setNightscoutCarbAt(result.getNightscoutCarbAt());
                    mealHistoryRepository.save(history);
                }
                sent.add(result);
                lastSubmissionCache.remember(List.copyOf(sent));
            }
        } catch (RuntimeException e) {
            // The submission failed, so it must not block a retry.
            duplicateMealGuard.reset();
            throw e;
        }
        // The carbs are in Nightscout now, so an error from here on must not read as "not added".
        try {
            eventPublisher.publishEvent(new MealsSubmittedEvent(results));
        } catch (RuntimeException e) {
            log.error("Meal added, but a listener of the meal event failed", e);
        }
        try {
            return reply(MealMessage.ADDED_HEADER, results, true);
        } catch (RuntimeException e) {
            log.error("Meal added, but building the reply failed", e);
            return getAddedWithErrorMessage(results, e);
        }
    }

    /**
     * The rejection reply when the submission's own carbs need more than {@code meal-bolus.max-meal-dose}; null when
     * it may be added (within the limit, no limit, or the IC could not be read).
     */
    private String overDoseLimit(List<SingleFoodQueryResult> results) {
        double limit = mealBolusProperties.getMaxMealDose();
        if (limit <= 0) {
            return null;
        }
        double carbs = results.stream()
                              .filter(r -> r.getCarbEquivalent() != null)
                              .mapToDouble(r -> r.getCarbEquivalent()
                                                 .getGrams())
                              .sum();
        Double ratio;
        try {
            ratio = profileCache.getProfile()
                                .getCurrentInsulinCarbRatio();
        } catch (RuntimeException e) {
            log.warn("Dose limit not checked: no carb ratio", e);
            return null;
        }
        if (ratio == null || ratio <= 0) {
            return null;
        }
        double dose = carbs / ratio;
        if (dose <= limit) {
            return null;
        }
        log.warn("Meal rejected: {} g of carbs = {} IU above the limit {} IU", carbs, dose, limit);
        return Emoji.ERROR.getUnicode() + " Odrzucono: %d g węglowodanów to %s IU, więcej niż limit %s IU. ".formatted(
                NumberUtil.roundToInt(carbs), BolusCalculator.format(dose),
                limit == Math.rint(limit) ? String.valueOf((long) limit) : BolusCalculator.format(limit))
               + "Sprawdź ilość i dodaj ponownie:" + MessageResponseUtil.ENTER
               + String.join(MessageResponseUtil.ENTER, MealMessage.foodRows(results));
    }

    /**
     * The reply in the one style ({@link MealMessage}): the dose now (the balance, AD-20) and, for information, the
     * meals since the last manual bolus.
     *
     * @param justAdded the foods the caller added just now (always listed)
     * @param save      true = the proposal is saved in {@code meal_bolus} (an added meal), false = a read-only view
     */
    private String reply(String header, List<SingleFoodQueryResult> justAdded, boolean save) {
        return reply(header, justAdded, save, null);
    }

    /**
     * @param whenNotDue what to answer instead when the dose is below {@code meal-bolus-reminder.min-dose} (nothing to
     *                   give: no calculation, no list); null = the reply without the dose and its calculation, only
     *                   the list
     */
    private String reply(String header, List<SingleFoodQueryResult> justAdded, boolean save, String whenNotDue) {
        BolusProposal proposal = bolus(justAdded, save);
        List<SingleFoodQueryResult> foods = mealsSinceBolus.list(proposal == null ? null : proposal.context()
                                                                                                .lastManualBolus(),
                                                                 justAdded);
        boolean due = proposal != null && proposal.shownDose() >= mealsSinceBolus.minDose();
        if (!due && whenNotDue != null) {
            return whenNotDue;
        }
        return renderMeals(header, foods, due ? proposal : null, proposal);
    }

    /**
     * Renders the list with the dose of the proposal; {@code due} null = no dose (below the minimum, or none), but a
     * "no bolus now" glucose rule of {@code proposal} is still shown.
     */
    public String renderMeals(String header, List<SingleFoodQueryResult> foods, BolusProposal due,
                              BolusProposal proposal) {
        if (due == null) {
            return MealMessage.render(header, null, null, foods, proposal);
        }
        return MealMessage.render(header, BolusCalculator.format(due.shownDose()), extendedLine(), foods, due);
    }

    /** What AAPS gets for the open meal's WBT; null when the meal sends none. */
    private String extendedLine() {
        List<SingleFoodQueryResult> meal = List.copyOf(MealCache.getMealFoods());
        if (meal.isEmpty()) {
            return null;
        }
        ProteinFatEquivalent proteinFat = ProteinFatEquivalent.combine(meal);
        return extendedCarbsPlanner.plan(proteinFat, CarbEquivalent.combine(meal)
                                                                   .getGrams())
                                   .map(plan -> extendedCarbsLine(plan, proteinFat))
                                   .orElse(null);
    }

    /** The dose now; null = no dose in the reply. */
    private BolusProposal bolus(List<SingleFoodQueryResult> justAdded, boolean save) {
        try {
            return save ? mealBolusService.proposeAndLog(justAdded) : mealBolusService.propose();
        } catch (RuntimeException e) {
            log.warn("Meal bolus proposal skipped", e);
            return null;
        }
    }

    private String getAddedWithErrorMessage(List<SingleFoodQueryResult> results, RuntimeException e) {
        String error = e.getMessage() != null ? e.getMessage() : e.getClass()
                                                                    .getSimpleName();
        return MealMessage.ADDED_WITH_ERROR_PREFIX + ", ale wystąpił błąd: " + error + MessageResponseUtil.ENTER
               + MessageResponseUtil.ENTER + String.join(MessageResponseUtil.ENTER, MealMessage.foodRows(results));
    }

    /**
     * The dose to give now with the meals since the last manual bolus (read-only, nothing is logged); empty when the
     * dose is below {@code meal-bolus-reminder.min-dose}.
     */
    public String getMealList() {
        return reply(MealMessage.STATE_HEADER, List.of(), false, "");
    }

    /**
     * What {@link #undoLastMeal()} would undo now, as the reply's rows ("• 2 kromki chleb", then its WW / WBT lines);
     * empty when there is nothing to undo (no submission, or its meal was already sent). Changes nothing.
     */
    public List<String> lastMealPreview() {
        List<SingleFoodQueryResult> foods = lastSubmissionCache.getLast()
                                                               .stream()
                                                               .filter(food -> MealCache.containsFood(food.getId()))
                                                               .toList();
        return MealMessage.foodRows(foods);
    }

    /**
     * Undoes the last submission (all foods of one query or custom meal) that is still in the open meal: soft-deletes
     * each food's carb entry in Nightscout (AAPS invalidates it too), then removes its history row and its place in the
     * meal. Once the meal timer has sent the WBT the foods are part of that entry, so undo is refused. A food whose
     * Nightscout delete fails stays, so undo can be repeated. When the meal is left empty, its WBT timer is stopped, so
     * the next food starts a new meal with a full 30 minutes.
     */
    public String undoLastMeal() {
        List<SingleFoodQueryResult> foods = lastSubmissionCache.getLast()
                                                               .stream()
                                                               .filter(food -> MealCache.containsFood(food.getId()))
                                                               .toList();
        if (foods.isEmpty()) {
            return Emoji.ERROR.getUnicode() + " Nie ma posiłku do cofnięcia";
        }
        List<SingleFoodQueryResult> undone = new ArrayList<>();
        String error = null;
        for (SingleFoodQueryResult food : foods) {
            if (food.getNightscoutCarbId() != null) {
                try {
                    nightscoutClient.deleteTreatment(food.getNightscoutCarbId());
                } catch (RuntimeException e) {
                    log.error("Undo failed: the carb entry {} was not deleted from Nightscout", food.getNightscoutCarbId(), e);
                    error = e.getMessage();
                    continue;
                }
            }
            lastSubmissionCache.forget(food.getId());
            mealHistoryRepository.deleteById(food.getId());
            MealCache.removeFoodById(food.getId());
            undone.add(food);
        }
        if (!undone.isEmpty()) {
            duplicateMealGuard.reset();
        }
        if (MealCache.getMealFoods()
                     .isEmpty()) {
            mealSubmitScheduler.cancelScheduler();
        }
        if (undone.isEmpty()) {
            return Emoji.ERROR.getUnicode() + " Nie cofnięto posiłku: " + error;
        }
        String header = Emoji.UNDO.getUnicode() + " Usunięto:" + MessageResponseUtil.ENTER
                        + String.join(MessageResponseUtil.ENTER, MealMessage.foodRows(undone));
        if (error != null) {
            header += MessageResponseUtil.ENTER + MessageResponseUtil.ENTER + Emoji.ERROR.getUnicode()
                      + " Nie cofnięto reszty (spróbuj ponownie): " + error;
        }
        return header;
    }

    /** What AAPS gets for the meal's WBT, e.g. "〰 Rozłożone 21 g (50% z 4,1 WBT), od +60 min przez 360 min". */
    static String extendedCarbsLine(ExtendedCarbsPlan plan, ProteinFatEquivalent equivalent) {
        return "%s Rozłożone %d g (%d%% z %s WBT), od +%d min przez %d min".formatted(
                Emoji.EXTENDED_BOLUS.getUnicode(), plan.grams(), plan.percent(),
                NumberUtil.roundDoubleToOneDecimalPlace(equivalent.getEquivalent()), plan.startDelay()
                                                                                         .toMinutes(),
                plan.durationMinutes());
    }
}
