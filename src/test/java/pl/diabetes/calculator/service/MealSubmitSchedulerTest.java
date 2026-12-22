package pl.diabetes.calculator.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.equivalent.calculator.ExtendedCarbsPlanner;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Instant;
import java.util.List;
import pl.diabetes.calculator.model.entity.MealHistory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MealSubmitSchedulerTest {

    private static final Instant FIRST_FOOD = Instant.parse("2026-12-09T20:39:00Z");

    private final NightscoutWriteClient client = mock(NightscoutWriteClient.class);
    private final MealHistoryRepository history = mock(MealHistoryRepository.class);
    private final MealSubmitScheduler scheduler = new MealSubmitScheduler(client, history,
                                                                          new ExtendedCarbsPlanner(
                                                                                  new WbtEcarbsProperties()));

    /** One portion with the given carbs and kcal: WBT = (kcal − 4·carbs) / 100. */
    private static SingleFoodQueryResult food(String name, int carbs, int energy, Instant addedAt) {
        FoodItem item = new FoodItem();
        item.set_id(name);
        item.setName(name);
        item.setPortion(1);
        item.setUnit("porcja");
        item.setCarbs((double) carbs);
        item.setEnergy(energy);
        SingleFoodQueryResult result = new SingleFoodQueryResult(new FoodQueryResult(CountModifier.NORMAL, 1.0, item,
                                                                                     false));
        result.setAddedAt(addedAt);
        return result;
    }

    @AfterEach
    void clearMeal() {
        MealCache.clearMeal();
    }

    @Test
    void sendsAMealDependentPartOfTheWbtStartingAnHourAfterTheFirstFood() {
        MealCache.addFood(food("zupa", 30, 320, FIRST_FOOD));                    // 2 WBT
        MealCache.addFood(food("kotlet", 50, 400, FIRST_FOOD.plusSeconds(900))); // 2 WBT

        scheduler.submitMeal();

        // 4 WBT with 80 g carbs: 0.5 + 0.05 × 2 = 60%
        verify(client).addCarb(eq(24), eq(360), contains("zupa"), eq(FIRST_FOOD.plusSeconds(3600)));
        verify(client).addCarb(anyInt(), anyInt(), contains("〰 eCarbs 60% z 4,0 WBT"), any(Instant.class));
        assertThat(MealCache.getMealFoods()).isEmpty();
    }

    @Test
    void mealBelowOneWbtGetsANoteInsteadOfCarbs() {
        MealCache.addFood(food("jabłko", 20, 160, FIRST_FOOD)); // 0.8 WBT

        scheduler.submitMeal();

        verify(client, never()).addCarb(anyInt(), anyInt(), anyString(), any(Instant.class));
        verify(client).addNote(contains("jabłko"));
        assertThat(MealCache.getMealFoods()).isEmpty();
    }

    @Test
    void keepsTheWbtTreatmentOnTheMealsRowsWithoutResavingThem() {
        SingleFoodQueryResult zupa = food("zupa", 30, 320, FIRST_FOOD);
        SingleFoodQueryResult kotlet = food("kotlet", 50, 400, FIRST_FOOD.plusSeconds(900));
        MealCache.addFood(zupa);
        MealCache.addFood(kotlet);
        MealHistory row = new MealHistory(zupa);
        row.setConsumedPercent(50);
        when(history.findAllById(List.of(zupa.getId(), kotlet.getId()))).thenReturn(List.of(row));
        when(client.addCarb(anyInt(), anyInt(), anyString(), any(Instant.class))).thenReturn("wbt-1");

        scheduler.submitMeal();

        assertThat(row.getNightscoutExtendedCarbsId()).isEqualTo("wbt-1");
        assertThat(row.getExtendedCarbsAt()).isEqualTo(FIRST_FOOD.plusSeconds(3600));
        assertThat(row.getConsumedPercent()).isEqualTo(50);
        verify(history).saveAll(List.of(row));
        verify(history, never()).save(any());
    }
}
