package pl.diabetes.calculator.scheduler;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import pl.diabetes.calculator.bolus.BolusContext;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.InsulinBalance;
import pl.diabetes.calculator.bolus.MealBolusProperties;
import pl.diabetes.calculator.bolus.MealBolusService;
import pl.diabetes.calculator.bolus.MealsSinceBolus;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.config.MealBolusReminderProperties;
import pl.diabetes.calculator.config.MealFollowUpProperties;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.entity.MealFollowUpCheck;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.repository.MealFollowUpCheckRepository;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/** Checks 60-120 min after the newest food of a meal of 30+ g, every 15 min, at most one notification per meal. */
class MealFollowUpTest {

    private static final Instant DINNER = Instant.parse("2026-12-17T15:02:00Z");
    private static final long HOUR = Duration.ofMinutes(60).toMillis();
    private static final long QUARTER = Duration.ofMinutes(15).toMillis();

    private final HomeAssistantClient homeAssistant = mock(HomeAssistantClient.class);
    private final MealBolusService mealBolusService = mock(MealBolusService.class);
    private final NightscoutReadClient nightscout = mock(NightscoutReadClient.class);
    private final MealFollowUpCheckRepository repository = mock(MealFollowUpCheckRepository.class);
    private final ScheduledExecutorService executor = mock(ScheduledExecutorService.class);
    private final ScheduledFuture<?> future = mock(ScheduledFuture.class);
    private final MealFollowUpProperties properties = new MealFollowUpProperties();
    private final MutableClock clock = new MutableClock(DINNER);
    private MealFollowUp followUp;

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

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        followUp = new MealFollowUp(new MealsSinceBolus(new MealBolusReminderProperties(), clock), mealBolusService,
                                    nightscout, homeAssistant, properties, new MealBolusProperties(), repository,
                                    executor, clock);
        when(executor.schedule(any(Runnable.class), anyLong(), any(TimeUnit.class))).thenReturn((ScheduledFuture) future);
    }

    private SingleFoodQueryResult food(String name, int carbs) {
        FoodItem item = new FoodItem();
        item.set_id(name);
        item.setName(name);
        item.setPortion(1);
        item.setUnit("szt");
        item.setCarbs((double) carbs);
        item.setEnergy(100);
        SingleFoodQueryResult result = new SingleFoodQueryResult(new FoodQueryResult(CountModifier.NORMAL, 1.0, item, false));
        result.setAddedAt(clock.instant());
        return result;
    }

    private List<Long> scheduledDelays() {
        ArgumentCaptor<Long> delay = ArgumentCaptor.forClass(Long.class);
        verify(executor, atLeast(0)).schedule(any(Runnable.class), delay.capture(), eq(TimeUnit.MILLISECONDS));
        return delay.getAllValues();
    }

    /** 17.12.2026: peanuts at 15:48 and the dinner at 16:02 (40 g together) start the checks an hour after 16:02. */
    @Test
    void aMealOf30GramsSchedulesTheFirstCheckAnHourAfterItsNewestFood() {
        followUp.onMealAdded(List.of(food("orzeszki", 12)));
        clock.advance(Duration.ofMinutes(14));
        followUp.onMealAdded(List.of(food("ziemniaki", 17), food("kotlet", 6), food("buraki", 5)));

        assertThat(scheduledDelays()).containsExactly(HOUR);
    }

    @Test
    void aSmallSnackStartsNothing() {
        followUp.onMealAdded(List.of(food("jabłko", 16)));

        assertThat(scheduledDelays()).isEmpty();
    }

    /** The coffee at 16:58 (3 g) does not move the checks of the 16:02 dinner. */
    @Test
    void aSmallSnackAfterTheMealDoesNotMoveTheChecks() {
        followUp.onMealAdded(List.of(food("pierogi", 40)));
        clock.advance(Duration.ofMinutes(56));
        followUp.onMealAdded(List.of(food("kawa z mlekiem", 3)));

        assertThat(scheduledDelays()).containsExactly(HOUR);
    }

    @Test
    void glucoseTabletsStartNothing() {
        followUp.onMealAdded(List.of(food("tabletka z glukozą", 40)));

        assertThat(scheduledDelays()).isEmpty();
    }

    @Test
    void switchedOffStartsNothing() {
        properties.setEnabled(false);

        followUp.onMealAdded(List.of(food("pierogi", 40)));

        assertThat(scheduledDelays()).isEmpty();
    }

    @Test
    void withoutAReasonToNotifyItChecksEvery15MinutesUntil120() {
        followUp.onMealAdded(List.of(food("pierogi", 40)));
        when(mealBolusService.propose()).thenReturn(null);

        for (int i = 0; i < 5; i++) { // 60, 75, 90, 105, 120 min
            clock.advance(Duration.ofMinutes(i == 0 ? 60 : 15));
            followUp.check();
        }

        assertThat(scheduledDelays()).containsExactly(HOUR, QUARTER, QUARTER, QUARTER, QUARTER);
        verify(homeAssistant, never()).sendNotification(anyString(), anyString(), anyInt());
        verify(repository, times(5)).save(any());
    }

    @Test
    void aRiseTheLoopAlsoSeesNotifiesOnceAndIsLogged() throws Exception {
        followUp.onMealAdded(List.of(food("pierogi", 40)));
        clock.advance(Duration.ofMinutes(60));
        risingAfterTheDinner();

        followUp.check();
        followUp.onMealAdded(List.of(food("kawa z mlekiem", 3))); // no new checks for the same meal

        ArgumentCaptor<String> message = ArgumentCaptor.forClass(String.class);
        verify(homeAssistant).sendNotification(message.capture(), eq(HomeAssistantClient.MEAL_TAG),
                                               eq(HomeAssistantClient.MEAL_TIMEOUT_SECONDS));
        assertThat(message.getValue()).startsWith("📈 Kontrola po posiłku");
        assertThat(scheduledDelays()).containsExactly(HOUR);
        ArgumentCaptor<MealFollowUpCheck> row = ArgumentCaptor.forClass(MealFollowUpCheck.class);
        verify(repository).save(row.capture());
        assertThat(row.getValue().getNotified()).isTrue();
        assertThat(row.getValue().getDose()).isEqualTo(2.6);
        assertThat(row.getValue().getMealAt()).isEqualTo(DINNER);
        assertThat(row.getValue().getEventualBg()).isEqualTo(230.0);
    }

    @Test
    void aNewMealStartsItsOwnChecks() throws Exception {
        followUp.onMealAdded(List.of(food("pierogi", 40)));
        clock.advance(Duration.ofMinutes(60));
        risingAfterTheDinner();
        followUp.check();

        clock.advance(Duration.ofMinutes(60));
        followUp.onMealAdded(List.of(food("kolacja", 50)));

        assertThat(scheduledDelays()).containsExactly(HOUR, HOUR);
    }

    @Test
    void aFailedReadIsLoggedAndTheNextCheckStillRuns() {
        followUp.onMealAdded(List.of(food("pierogi", 40)));
        clock.advance(Duration.ofMinutes(60));
        when(nightscout.getEntries(any(), any())).thenThrow(new IllegalStateException("Nightscout"));

        followUp.check();

        assertThat(scheduledDelays()).containsExactly(HOUR, QUARTER);
    }

    /** BG 162 (+22/15, +41/30 min), the loop expects 230 and misses 2.55 U; the calculator says 4.1 U. */
    private void risingAfterTheDinner() throws Exception {
        Instant now = clock.instant();
        List<GlucoseEntry> glucose = new ArrayList<>();
        glucose.add(new GlucoseEntry(now.minusSeconds(32 * 60).toEpochMilli(), 121, "sgv"));
        glucose.add(new GlucoseEntry(now.minusSeconds(17 * 60).toEpochMilli(), 140, "sgv"));
        glucose.add(new GlucoseEntry(now.minusSeconds(2 * 60).toEpochMilli(), 162, "sgv"));
        when(nightscout.getEntries(any(), any())).thenReturn(glucose);
        JsonNode run = new ObjectMapper().readTree("""
                {"date": %d, "openaps": {"suggested": {"bg": 162, "eventualBG": 230, "insulinReq": 2.55,
                 "COB": 69, "IOB": 7.3, "timestamp": "%s", "reason": "ISF: 19, CR: 5.6"},
                 "iob": {"iob": 7.3, "basaliob": -1.0}}, "pump": {"status": {"status": "Zamknięta pętla"}}}
                """.formatted(now.minusSeconds(120).toEpochMilli(), now.minusSeconds(120)));
        when(nightscout.getDeviceStatuses(any(), any(), anyString())).thenReturn(List.of(run));
        BolusContext c = new BolusContext(now, 162, 22.0, 7.3, 69.0, 19.0, 100.0, 5.6, 100, List.of())
                .withBalance(new InsulinBalance(9.0, 50, 7.0, null), -1.0);
        when(mealBolusService.propose()).thenReturn(
                new BolusProposal("obiad", 50, 0, 9.0, 0.9, 8.1, 3.3, 2.3, 7.0, 1, null, 4.1, c, 1, 4.1, 19.0));
    }
}
