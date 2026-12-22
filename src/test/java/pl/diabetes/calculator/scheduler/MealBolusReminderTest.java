package pl.diabetes.calculator.scheduler;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.bolus.BolusContext;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.InsulinBalance;
import pl.diabetes.calculator.bolus.MealBolusService;
import pl.diabetes.calculator.bolus.MealsSinceBolus;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.config.MealBolusReminderProperties;
import pl.diabetes.calculator.helpers.MealMessage;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.service.MealService;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** One check 5 min after the newest meal; repeats only while a glucose rule blocks the dose (AD-20, rule (a)). */
class MealBolusReminderTest {

    private static final Instant MEAL = Instant.parse("2026-12-14T19:36:16Z");
    private static final long FIVE_MIN_DELAY = Duration.ofMinutes(5).toMillis();
    /** The repeat interval equals the delay now, so a repeat is the second schedule call of that length. */
    private static final long FIVE_MIN = Duration.ofMinutes(5).toMillis();

    private final HomeAssistantClient homeAssistant = mock(HomeAssistantClient.class);
    private final MealService mealService = mock(MealService.class);
    private final MealBolusService mealBolusService = mock(MealBolusService.class);
    private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
    private final MealBolusReminderProperties properties = new MealBolusReminderProperties();
    private final ScheduledFuture<?> future = mock(ScheduledFuture.class);
    private final MutableClock clock = new MutableClock(MEAL);
    private MealBolusReminder reminder;

    /** A clock the tests move forward. */
    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("UTC");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    private static SingleFoodQueryResult food(String name, Instant addedAt) {
        FoodItem item = new FoodItem();
        item.set_id(name);
        item.setName(name);
        item.setPortion(1);
        item.setUnit("szt");
        item.setCarbs(37.0);
        item.setEnergy(300);
        SingleFoodQueryResult result = new SingleFoodQueryResult(new FoodQueryResult(CountModifier.NORMAL, 1.0, item, false));
        result.setAddedAt(addedAt);
        return result;
    }

    /** A proposal now with this dose; {@code noBolusNow} = the glucose rule zeroes it. */
    private static BolusProposal proposal(double dose, boolean noBolusNow, Instant lastManualBolus) {
        return proposal(dose, noBolusNow, lastManualBolus, 5.9, 0);
    }

    /** As above with the meal part and the insulin on board taken off it (the correction and trend are in the dose). */
    private static BolusProposal proposal(double dose, boolean noBolusNow, Instant lastManualBolus, double mealPart,
                                          double iobPart) {
        BolusContext c = new BolusContext(MEAL, 150, 0.0, 0.0, 0.0, 33.0, 100.0, 5.6, 100, List.of())
                .withBalance(new InsulinBalance(6.6, 37, 0, lastManualBolus), 0.0);
        return new BolusProposal("kolacja", 37, 0, 6.6, 0.9, mealPart, 1.5, 0, iobPart, noBolusNow ? 0 : 1,
                                 noBolusNow ? "BG 75 i spada: najpierw zjedz" : null, noBolusNow ? 0 : dose, c, 1, dose,
                                 33.0);
    }

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        reminder = new MealBolusReminder(new MealsSinceBolus(properties, clock), homeAssistant, mealService,
                                         mealBolusService, properties, executor, clock);
        when(executor.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenReturn((ScheduledFuture) future);
        when(mealService.renderMeals(any(), any(), any(), any())).thenReturn("LISTA");
    }

    @AfterEach
    void clearMeal() {
        MealCache.clearMeal();
    }

    private SingleFoodQueryResult addMeal(String name) {
        SingleFoodQueryResult f = food(name, clock.instant());
        MealCache.addFood(f);
        reminder.onMealAdded(List.of(f));
        return f;
    }

    /** The watch's snack signal: the owner has no time for a bolus then; the loop covers it (docs §8.5). */
    @Test
    void noCheckForASnackSignalAlone() {
        addMeal(pl.diabetes.calculator.service.SnackSignalService.name(10, null));

        verifyNoInteractions(executor);
    }

    @Test
    void aSnackSignalWithAnotherFoodStillChecks() {
        SingleFoodQueryResult signal = food(pl.diabetes.calculator.service.SnackSignalService.name(10, null), clock.instant());
        SingleFoodQueryResult shake = food("koktajl", clock.instant());
        reminder.onMealAdded(List.of(signal, shake));

        verify(executor).schedule(any(Runnable.class), eq(FIVE_MIN_DELAY), eq(TimeUnit.MILLISECONDS));
    }

    @Test
    void checksThreeMinutesAfterTheMeal() {
        addMeal("koktajl");

        verify(executor).schedule(any(Runnable.class), eq(FIVE_MIN_DELAY), eq(TimeUnit.MILLISECONDS));
    }

    @Test
    void notifiesWithTheDoseNowAndTheMealsSinceTheLastBolus() {
        SingleFoodQueryResult shake = addMeal("koktajl");
        clock.advance(Duration.ofMinutes(5));
        BolusProposal now = proposal(4.2, false, null);
        when(mealBolusService.propose()).thenReturn(now);

        reminder.check();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SingleFoodQueryResult>> foods = ArgumentCaptor.forClass(List.class);
        verify(mealService).renderMeals(eq(MealMessage.REMINDER_HEADER), foods.capture(), eq(now), eq(now));
        assertThat(foods.getValue()).containsExactly(shake);
        verify(homeAssistant).sendNotification("LISTA", "meal_list", 1800);
    }

    /** 14.12.2026: the 1.3 U the reply asked for, given 20 s before the food by the pump clock. */
    @Test
    void noReminderWhenTheBalanceIsCoveredWhateverTheOrderOfBolusAndFood() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(5));
        when(mealBolusService.propose()).thenReturn(proposal(0.0, false, MEAL.minusSeconds(20)));

        reminder.check();

        verifyNoInteractions(homeAssistant);
        verify(executor, times(1)).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)); // no repeat
    }

    @Test
    void aGlucoseRuleRepeatsTheCheckAndTheReminderComesOnceTheDoseIsThere() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(5));
        when(mealBolusService.propose()).thenReturn(proposal(3.0, true, null));

        reminder.check();

        verifyNoInteractions(homeAssistant);
        verify(executor, times(2)).schedule(any(Runnable.class), eq(FIVE_MIN), eq(TimeUnit.MILLISECONDS));

        clock.advance(Duration.ofMinutes(5));
        when(mealBolusService.propose()).thenReturn(proposal(2.5, false, null));
        reminder.check();

        verify(homeAssistant).sendNotification("LISTA", "meal_list", 1800);
    }

    @Test
    void theRepeatsEndAnHourAfterTheMeal() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(58));
        when(mealBolusService.propose()).thenReturn(proposal(3.0, true, null));

        reminder.check();

        verify(executor, times(1)).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)); // only the first check
    }

    @Test
    void nightscoutNotReadRepeatsTheCheck() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(5));
        when(mealBolusService.propose()).thenReturn(null);

        reminder.check();

        verifyNoInteractions(homeAssistant);
        verify(executor, times(2)).schedule(any(Runnable.class), eq(FIVE_MIN), eq(TimeUnit.MILLISECONDS));
    }

    /** Review I-3: treatments not read but a loop run known: a real dose-0 proposal, still to be checked again. */
    @Test
    void treatmentsNotReadWithALoopRunRepeatsTheCheck() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(5));
        BolusContext noTreatments = new BolusContext(MEAL, 150, 0.0, 2.0, 0.0, 33.0, 100.0, 5.6, 100,
                                                     List.of("zabiegi"));
        when(mealBolusService.propose()).thenReturn(pl.diabetes.calculator.bolus.BolusCalculator.propose(
                noTreatments, new pl.diabetes.calculator.bolus.MealBolusProperties(), "kolacja", 0));

        reminder.check();

        verifyNoInteractions(homeAssistant);
        verify(executor, times(2)).schedule(any(Runnable.class), eq(FIVE_MIN), eq(TimeUnit.MILLISECONDS));
    }

    @Test
    void notifiesWhenTheDoseEqualsTheMinimumButNotBelow() {
        addMeal("koktajl");
        when(mealBolusService.propose()).thenReturn(proposal(0.4, false, null));
        reminder.check();
        verifyNoInteractions(homeAssistant);

        when(mealBolusService.propose()).thenReturn(proposal(0.5, false, null));
        reminder.check();
        verify(homeAssistant).sendNotification("LISTA", "meal_list", 1800);
    }

    /** 17.12.2026: the proposed dose was given, then trend and correction grew the dose now by 3 IU. */
    @Test
    void noReminderWhenOnlyTheCorrectionAndTheTrendAreMissing() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(5));
        when(mealBolusService.propose()).thenReturn(proposal(3.0, false, null, 5.6, 5.4));

        reminder.check();

        verifyNoInteractions(homeAssistant);
        verify(executor, times(1)).schedule(any(Runnable.class), anyLong(), any(TimeUnit.class)); // no repeat
    }

    @Test
    void notifiesWhenTheMealsCarbsAreNotCovered() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(5));
        when(mealBolusService.propose()).thenReturn(proposal(3.0, false, null, 5.6, 2.0));

        reminder.check();

        verify(homeAssistant).sendNotification("LISTA", "meal_list", 1800);
    }

    @Test
    void aNewMealRestartsTheTimer() {
        addMeal("koktajl");
        addMeal("chleb");

        verify(future).cancel(false);
        verify(executor, times(2)).schedule(any(Runnable.class), eq(FIVE_MIN_DELAY), eq(TimeUnit.MILLISECONDS));
    }

    @Test
    void glucoseTabletsStartNoTimer() {
        addMeal("tabletka z glukozą");

        verifyNoInteractions(executor);
    }

    @Test
    void foodsBeforeTheLastManualBolusAreNotListed() {
        addMeal("koktajl");
        clock.advance(Duration.ofMinutes(10));
        SingleFoodQueryResult bread = addMeal("chleb");
        clock.advance(Duration.ofMinutes(5));
        when(mealBolusService.propose()).thenReturn(proposal(1.0, false, MEAL.plus(Duration.ofMinutes(5))));

        reminder.check();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<SingleFoodQueryResult>> foods = ArgumentCaptor.forClass(List.class);
        verify(mealService).renderMeals(any(), foods.capture(), any(), any());
        assertThat(foods.getValue()).containsExactly(bread);
    }

    @Test
    void disabledReminderSchedulesNothing() {
        properties.setEnabled(false);

        addMeal("koktajl");

        verifyNoInteractions(executor);
    }
}
