package pl.diabetes.calculator.service;

import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import pl.diabetes.calculator.cache.LastSubmissionCache;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.equivalent.calculator.ExtendedCarbsPlanner;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.entity.MealHistory;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.nightscout.response.Treatment;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MealEditServiceTest {

    private static final LocalDateTime ADDED = LocalDateTime.of(2026, 12, 11, 13, 0);
    private static final Instant ADDED_AT = ADDED.atZone(ZoneId.systemDefault())
                                                 .toInstant();
    private static final Instant WBT_AT = ADDED_AT.plusSeconds(3600);

    private final MealHistoryRepository repository = mock(MealHistoryRepository.class);
    private final NightscoutWriteClient write = mock(NightscoutWriteClient.class);
    private final NightscoutReadClient read = mock(NightscoutReadClient.class);
    private final MealSubmitScheduler scheduler = mock(MealSubmitScheduler.class);
    private final LastSubmissionCache lastSubmission = mock(LastSubmissionCache.class);
    private final MealService mealService = mock(MealService.class);
    private final pl.diabetes.calculator.cache.DuplicateMealGuard guard =
            mock(pl.diabetes.calculator.cache.DuplicateMealGuard.class);
    private final MealEditService service = new MealEditService(repository, write, read,
                                                                new ExtendedCarbsPlanner(new WbtEcarbsProperties()),
                                                                scheduler, lastSubmission, mealService, guard);

    /** 2 portions of a food with 30 g carbs and 320 kcal per portion: 60 g WW, 4 WBT. */
    private static SingleFoodQueryResult dinner() {
        FoodItem item = new FoodItem();
        item.set_id("obiad");
        item.setName("obiad");
        item.setPortion(1);
        item.setUnit("porcja");
        item.setCarbs(30.0);
        item.setEnergy(320);
        return new SingleFoodQueryResult(new FoodQueryResult(CountModifier.NORMAL, 2.0, item, false));
    }

    private MealHistory row(SingleFoodQueryResult food) {
        MealHistory row = new MealHistory(food);
        row.setDate(ADDED);
        row.setNightscoutCarbId("ww-1");
        when(repository.findById(food.getId())).thenReturn(Optional.of(row));
        return row;
    }

    @BeforeEach
    void nightscout() {
        when(write.addCarb(anyInt(), anyInt(), anyString(), any(Instant.class))).thenReturn("ww-2", "ww-3", "ww-4");
    }

    @AfterEach
    void clearMeal() {
        MealCache.clearMeal();
    }

    @Test
    void percentIsAlwaysOfTheAddedPortion() {
        MealHistory row = row(dinner());

        service.setConsumedPercent(row.getId(), 50);
        service.setConsumedPercent(row.getId(), 25);

        assertThat(row.getCount()).isEqualTo(0.5);
        assertThat(row.getCalculatedCarbsInGrams()).isEqualTo(15);
        assertThat(row.getCalculatedFatProteinCarbsInGrams()).isEqualTo(10);
        assertThat(row.getConsumedPercent()).isEqualTo(25);
        assertThat(row.getOriginalCount()).isEqualTo(2.0);
        assertThat(row.getOriginalCarbsInGrams()).isEqualTo(60);
    }

    @SuppressWarnings("unchecked")
    private List<SingleFoodQueryResult> submitted() {
        org.mockito.ArgumentCaptor<List<SingleFoodQueryResult>> captor = org.mockito.ArgumentCaptor.forClass(List.class);
        verify(mealService).submitMeals(captor.capture());
        return captor.getValue();
    }

    @Test
    void raisingThePortionAddsANewMealWithTheDifferenceAndLeavesTheRowAlone() {
        MealHistory row = row(dinner());
        service.setConsumedPercent(row.getId(), 50);
        org.mockito.Mockito.clearInvocations(write);

        service.setConsumedPercent(row.getId(), 100); // 50 % -> 100 %: a new meal of 50 %

        assertThat(row.getConsumedPercent()).isEqualTo(50);
        assertThat(row.getCount()).isEqualTo(1.0);
        verify(write, never()).addCarb(anyInt(), anyInt(), anyString(), any(Instant.class));
        List<SingleFoodQueryResult> added = submitted();
        assertThat(added).hasSize(1);
        assertThat(added.get(0).getCount()).isEqualTo(1.0); // 50 % of the added 2 portions
        verify(guard).reset();
    }

    @Test
    void historyShowsTheValuesAsAddedAndThePercentSeparately() {
        MealHistory row = row(dinner());
        service.setConsumedPercent(row.getId(), 40);
        row.setAddedAt(java.time.Instant.now().minusSeconds(3600)); // within the last 24 h shown
        when(repository.findAllByDateAfterOrderByDateDesc(any())).thenReturn(List.of(row));

        MealEditService.RecentMeal shown = service.getRecent().get(0);

        assertThat(row.getCount()).isEqualTo(0.8); // stored: the percent already applied
        assertThat(shown.count()).isEqualTo(2.0);
        assertThat(shown.carbsInGrams()).isEqualTo(60);
        assertThat(shown.fatProteinCarbsInGrams()).isEqualTo(40);
        assertThat(shown.description()).contains("2");
        assertThat(shown.consumedPercent()).isEqualTo(40);
    }

    @Test
    void historyOfAnUneditedRowShowsItsValues() {
        MealHistory row = row(dinner());

        MealEditService.RecentMeal shown = MealEditService.toRecentMeal(row);

        assertThat(shown.count()).isEqualTo(2.0);
        assertThat(shown.carbsInGrams()).isEqualTo(60);
        assertThat(shown.consumedPercent()).isEqualTo(100);
    }

    @Test
    void theSamePercentChangesNothing() {
        MealHistory row = row(dinner());

        service.setConsumedPercent(row.getId(), 100);

        verify(mealService, never()).submitMeals(any());
        verify(write, never()).addCarb(anyInt(), anyInt(), anyString(), any(Instant.class));
    }

    @Test
    void repeatAddsIdenticalMealsOfThePercentOfTheRow() {
        MealHistory row = row(dinner());
        service.setConsumedPercent(row.getId(), 40);
        MealHistory copyRow = new MealHistory(dinner());
        when(repository.findById(any(UUID.class))).thenAnswer(call -> {
            UUID id = call.getArgument(0);
            return id.equals(row.getId()) ? Optional.of(row) : Optional.of(copyRow);
        });

        service.repeat(row.getId(), 3);

        List<SingleFoodQueryResult> added = submitted();
        assertThat(added).hasSize(3);
        assertThat(added).allSatisfy(food -> assertThat(food.getCount()).isEqualTo(0.8)); // 40 % of 2
        assertThat(added.stream().map(SingleFoodQueryResult::getId).distinct()).hasSize(3);
        assertThat(copyRow.getConsumedPercent()).isEqualTo(40);
        assertThat(copyRow.getOriginalCount()).isEqualTo(2.0);
        assertThat(copyRow.getOriginalCarbsInGrams()).isEqualTo(60);
        verify(guard).reset();
    }

    @Test
    void repeatLastWithNothingToRepeatAddsNothing() {
        when(lastSubmission.getLast()).thenReturn(List.of());

        assertThat(service.repeatLast()).contains("Nie ma ostatniego posiłku");
        verify(mealService, never()).submitMeals(any());
    }

    @Test
    void repeatLastOfSeveralFoodsAddsNothing() {
        when(lastSubmission.getLast()).thenReturn(List.of(dinner(), dinner()));

        assertThat(service.repeatLast()).contains("kilku pozycji");
        verify(mealService, never()).submitMeals(any());
    }

    @Test
    void repeatLastOfAFoodNoLongerInTheHistoryAddsNothing() {
        SingleFoodQueryResult gone = dinner();
        when(lastSubmission.getLast()).thenReturn(List.of(gone));
        when(repository.findById(gone.getId())).thenReturn(Optional.empty());

        assertThat(service.repeatLast()).contains("Nie ma takiego posiłku");
        verify(mealService, never()).submitMeals(any());
    }

    @Test
    void repeatLastAddsTheOneFoodAgainAndReturnsTheReplyOfTheAddedMeal() {
        MealHistory row = row(dinner());
        service.setConsumedPercent(row.getId(), 40);
        SingleFoodQueryResult last = dinner();
        when(lastSubmission.getLast()).thenReturn(List.of(last));
        when(repository.findById(last.getId())).thenReturn(Optional.of(row));
        org.mockito.Mockito.clearInvocations(mealService, guard);
        when(mealService.submitMeals(any())).thenReturn("dodano, dawka 1 j.");

        String reply = service.repeatLast();

        assertThat(reply).isEqualTo("dodano, dawka 1 j.");
        List<SingleFoodQueryResult> added = submitted();
        assertThat(added).hasSize(1);
        assertThat(added.get(0).getCount()).isEqualTo(0.8); // 40 % of 2, like the row now
        verify(guard).reset();
    }

    @Test
    void repeatRejectsTimesOutOfRange() {
        MealHistory row = row(dinner());

        assertThatThrownBy(() -> service.repeat(row.getId(), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.repeat(row.getId(), 21)).isInstanceOf(IllegalArgumentException.class);
        verify(mealService, never()).submitMeals(any());
    }

    @Test
    void countIsRoundedToTwoDecimalPlaces() {
        MealHistory row = row(dinner());

        service.setConsumedPercent(row.getId(), 33);

        assertThat(row.getCount()).isEqualTo(0.66);
        assertThat(row.getCalculatedCarbsInGrams()).isEqualTo(20);
    }

    @Test
    void replacesTheCarbTreatmentAddingTheNewOneFirst() {
        MealHistory row = row(dinner());

        service.setConsumedPercent(row.getId(), 30);

        InOrder order = inOrder(write);
        order.verify(write)
             .addCarb(eq(18), eq(0), contains("obiad"), eq(ADDED_AT.plusMillis(1)));
        order.verify(write)
             .deleteTreatment("ww-1");
        assertThat(row.getNightscoutCarbId()).isEqualTo("ww-2");
    }

    @Test
    void whenTheOldTreatmentCannotBeDeletedTheNewOneIsDeletedAndNothingChanges() {
        MealHistory row = row(dinner());
        doThrow(new IllegalStateException("HTTP 500")).when(write)
                                                       .deleteTreatment("ww-1");

        assertThatThrownBy(() -> service.setConsumedPercent(row.getId(), 30)).isInstanceOf(IllegalStateException.class);

        verify(write).deleteTreatment("ww-2");
        assertThat(row.getCount()).isEqualTo(2.0);
        verify(repository, never()).save(any());
    }

    @Test
    void percentOutOfRangeIsRejected() {
        MealHistory row = row(dinner());

        assertThatThrownBy(() -> service.setConsumedPercent(row.getId(), 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.setConsumedPercent(row.getId(), 301)).isInstanceOf(
                IllegalArgumentException.class);
    }

    @Test
    void unknownFoodIsNotFound() {
        assertThatThrownBy(() -> service.delete(UUID.randomUUID())).isInstanceOf(NoSuchElementException.class);
    }

    @Test
    void openMealGetsTheScaledFood() {
        SingleFoodQueryResult food = dinner();
        food.setNightscoutCarbId("ww-1");
        MealCache.addFood(food);
        MealHistory row = row(food);

        service.setConsumedPercent(row.getId(), 50);

        SingleFoodQueryResult open = MealCache.getMealFoods()
                                              .get(0);
        assertThat(open.getId()).isEqualTo(food.getId());
        assertThat(open.getCount()).isEqualTo(1.0);
        assertThat(open.getNightscoutCarbId()).isEqualTo("ww-2");
        verify(lastSubmission).replace(open);
    }

    @Test
    void closedMealKeepsFeedingTheDoseWithTheScaledFood() {
        SingleFoodQueryResult food = dinner();
        food.setNightscoutCarbId("ww-1");
        MealCache.addFood(food);
        MealCache.closeMeal(); // the meal timer sent the WBT: the food is only in the recent foods now
        MealHistory row = row(food);

        service.setConsumedPercent(row.getId(), 75);

        SingleFoodQueryResult recent = MealCache.getRecentFoods()
                                                .get(0);
        assertThat(recent.getId()).isEqualTo(food.getId());
        assertThat(recent.getCount()).isEqualTo(1.5);
        assertThat(recent.getCarbEquivalent()
                         .getRoundedToIntGrams()).isEqualTo(45);
        assertThat(recent.getNightscoutCarbId()).isEqualTo("ww-2");
        assertThat(row.getCalculatedCarbsInGrams()).isEqualTo(45);
        assertThat(MealCache.getMealFoods()).isEmpty();
        verify(lastSubmission).replace(recent);
    }

    @Test
    void sentWbtIsRecalculatedFromTheMealsRows() {
        MealHistory row = row(dinner());
        row.setNightscoutExtendedCarbsId("wbt-1");
        row.setExtendedCarbsAt(WBT_AT);
        when(repository.findAllByExtendedCarbsAt(WBT_AT)).thenReturn(List.of(row));

        service.setConsumedPercent(row.getId(), 50); // 2 WBT left: half of 20 g, over 2 h + 2 h

        verify(write).addCarb(eq(10), eq(240), contains("obiad"), eq(WBT_AT.plusMillis(1)));
        verify(write).deleteTreatment("wbt-1");
        assertThat(row.getNightscoutExtendedCarbsId()).isEqualTo("ww-3");
        assertThat(row.getExtendedCarbsAt()).isEqualTo(WBT_AT.plusMillis(1));
    }

    @Test
    void wbtBelowTheThresholdIsOnlyDeleted() {
        MealHistory row = row(dinner());
        row.setNightscoutExtendedCarbsId("wbt-1");
        row.setExtendedCarbsAt(WBT_AT);
        when(repository.findAllByExtendedCarbsAt(WBT_AT)).thenReturn(List.of(row));

        service.setConsumedPercent(row.getId(), 10); // 0.4 WBT

        verify(write).deleteTreatment("wbt-1");
        verify(write).addCarb(anyInt(), anyInt(), anyString(), any(Instant.class)); // only the WW
        assertThat(row.getNightscoutExtendedCarbsId()).isNull();
    }

    @Test
    void deleteRemovesTreatmentRowAndOpenMeal() {
        SingleFoodQueryResult food = dinner();
        MealCache.addFood(food);
        MealHistory row = row(food);

        service.delete(row.getId());

        verify(write).deleteTreatment("ww-1");
        verify(repository).delete(row);
        assertThat(MealCache.getMealFoods()).isEmpty();
        verify(scheduler).cancelScheduler();
        verify(lastSubmission).forget(food.getId());
    }

    @Test
    void whenNightscoutRejectsTheDeleteTheFoodStays() {
        MealHistory row = row(dinner());
        doThrow(new IllegalStateException("HTTP 500")).when(write)
                                                       .deleteTreatment("ww-1");

        assertThatThrownBy(() -> service.delete(row.getId())).isInstanceOf(IllegalStateException.class);

        verify(repository, never()).delete(any(MealHistory.class));
    }

    @Test
    void olderRowFindsItsTreatmentByGramsNameAndTime() {
        MealHistory row = row(dinner());
        row.setNightscoutCarbId(null);
        Treatment other = carbTreatment("ww-other", 60, "2 porcje zupa", ADDED_AT.minusSeconds(600));
        Treatment match = carbTreatment("ww-old", 60, "2 porcje obiad", ADDED_AT.minusSeconds(1800));
        when(read.getTreatments(any(), any())).thenReturn(List.of(other, match));

        service.setConsumedPercent(row.getId(), 50);

        verify(write).addCarb(eq(30), eq(0), anyString(), eq(ADDED_AT.minusSeconds(1800).plusMillis(1)));
        verify(write).deleteTreatment("ww-old");
    }

    @Test
    void olderRowWithoutTreatmentChangesOnlyHistoryWithAWarning() {
        MealHistory row = row(dinner());
        row.setNightscoutCarbId(null);
        when(read.getTreatments(any(), any())).thenReturn(List.of());

        MealEditService.EditResult result = service.setConsumedPercent(row.getId(), 50);

        assertThat(result.warnings()).hasSize(1);
        assertThat(row.getCalculatedCarbsInGrams()).isEqualTo(30);
        verify(write, never()).addCarb(anyInt(), anyInt(), anyString(), any(Instant.class));
    }

    private static Treatment carbTreatment(String id, double carbs, String notes, Instant at) {
        Treatment t = new Treatment();
        t.setIdentifier(id);
        t.setEventType("Meal Bolus");
        t.setCarbs((double) carbs);
        t.setNotes(notes);
        t.setDate(at.toEpochMilli());
        return t;
    }

    /**
     * Nightscout API v3 derives the identifier from device, date and event type: a second change with the same date
     * would overwrite the first replacement, and deleting "the old one" would delete the only treatment.
     */
    @Test
    void everyReplacementHasAnotherDate() {
        MealHistory row = row(dinner());

        service.setConsumedPercent(row.getId(), 50);
        service.setConsumedPercent(row.getId(), 35);

        verify(write).addCarb(eq(30), eq(0), anyString(), eq(ADDED_AT.plusMillis(1)));
        verify(write).addCarb(eq(21), eq(0), anyString(), eq(ADDED_AT.plusMillis(2)));
        verify(write).deleteTreatment("ww-1");
        verify(write).deleteTreatment("ww-2");
        assertThat(row.getNightscoutCarbId()).isEqualTo("ww-3");
        assertThat(row.getNightscoutCarbAt()).isEqualTo(ADDED_AT.plusMillis(2));
    }

    @Test
    void whenNightscoutReturnsTheOldIdentifierTheTreatmentIsKept() {
        MealHistory row = row(dinner());
        when(write.addCarb(anyInt(), anyInt(), anyString(), any(Instant.class))).thenReturn("ww-1");

        service.setConsumedPercent(row.getId(), 50);

        verify(write, never()).deleteTreatment(anyString());
        assertThat(row.getNightscoutCarbId()).isEqualTo("ww-1");
    }

    /** 1 kromka chleba (15 g carbs, 80 kcal, 1 g fat, 3 g protein) added as a small, normal or big one. */
    private static MealHistory slice(CountModifier modifier) {
        FoodItem item = new FoodItem();
        item.set_id("chleb");
        item.setName("chleb");
        item.setPortion(1);
        item.setUnit("kromka");
        item.setCarbs(15.0);
        item.setEnergy(80);
        item.setFat(1);
        item.setProtein(3);
        MealHistory row = new MealHistory(new SingleFoodQueryResult(new FoodQueryResult(modifier, 1.0, item, false)));
        row.setDate(java.time.LocalDateTime.of(2026, 12, 21, 20, 0));
        return row;
    }

    /** "1 mała kromka chleba": the kcal follow the size like the carbs (they did not before 21.12.2026). */
    @ParameterizedTest
    @CsvSource({"SMALL, 12, 64", "NORMAL, 15, 80", "BIG, 18, 96"})
    void recentMealEnergyFollowsTheSmallOrBigPortion(CountModifier modifier, int carbs, int kcal) {
        MealEditService.RecentMeal meal = MealEditService.toRecentMeal(slice(modifier));

        assertThat(meal.carbsInGrams()).isEqualTo(carbs);
        assertThat(meal.energyInKcal()).isEqualTo(kcal);
    }
}
