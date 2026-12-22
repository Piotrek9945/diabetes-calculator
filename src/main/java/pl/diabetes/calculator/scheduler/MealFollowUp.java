package pl.diabetes.calculator.scheduler;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import pl.diabetes.calculator.bolus.BolusContext;
import pl.diabetes.calculator.bolus.BolusContextService;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.MealBolusProperties;
import pl.diabetes.calculator.bolus.MealBolusService;
import pl.diabetes.calculator.bolus.MealFollowUpRule;
import pl.diabetes.calculator.bolus.MealsSinceBolus;
import pl.diabetes.calculator.client.HomeAssistantClient;
import pl.diabetes.calculator.client.NightscoutReadClient;
import pl.diabetes.calculator.config.MealFollowUpProperties;
import pl.diabetes.calculator.helpers.MealMessage;
import pl.diabetes.calculator.model.entity.MealFollowUpCheck;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.GlucoseEntry;
import pl.diabetes.calculator.report.data.LoopState;
import pl.diabetes.calculator.repository.MealFollowUpCheckRepository;
import pl.diabetes.calculator.service.MealsSubmittedEvent;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The check after a big meal (AD-23): when glucose keeps rising 1-2 h after a meal of at least
 * {@code meal-follow-up.min-meal-carbs} and the loop also sees insulin missing, Home Assistant gets a notification
 * (watch and phone) with an extra dose ({@link MealFollowUpRule}). The loop gives at most one SMB per 5 min, so after a
 * meal the calculator under-dosed (the second meal of 17.12.2026: 0 U, then 17.5 U of SMB and 199 mg/dl) it catches up
 * slowly; the check gives the missing part at once.
 * <p>
 * A meal: foods added less than {@code meal-gap} apart; a small snack after it (coffee) neither moves its checks nor
 * starts its own. The checks run every {@code interval} from {@code from} to {@code until} after the meal's newest
 * food; the first notification ends them, a new meal starts its own. Every check is logged in {@code meal_follow_up}.
 * The meals are kept in memory only: a restart forgets the checks of the meals before it.
 */
@Component
@Slf4j
public class MealFollowUp {

    private final MealsSinceBolus mealsSinceBolus;
    private final MealBolusService mealBolusService;
    private final NightscoutReadClient nightscout;
    private final HomeAssistantClient homeAssistant;
    private final MealFollowUpProperties properties;
    private final MealBolusProperties bolusProperties;
    private final MealFollowUpCheckRepository repository;
    private final ScheduledExecutorService executor;
    private final Clock clock;

    /** Foods of the last hours (not glucose tablets) with their carbs, oldest first. */
    private final List<Eaten> recent = new ArrayList<>();
    /** The newest food of the newest big meal; the checks are timed from it. */
    private Instant mealAt;
    private boolean notified;
    private ScheduledFuture<?> pending;

    private record Eaten(Instant at, double grams) {
    }

    @Autowired
    public MealFollowUp(MealsSinceBolus mealsSinceBolus, MealBolusService mealBolusService,
                        NightscoutReadClient nightscout, HomeAssistantClient homeAssistant,
                        MealFollowUpProperties properties, MealBolusProperties bolusProperties,
                        MealFollowUpCheckRepository repository) {
        this(mealsSinceBolus, mealBolusService, nightscout, homeAssistant, properties, bolusProperties, repository,
             Executors.newSingleThreadScheduledExecutor(r -> {
                 Thread thread = new Thread(r, "meal-follow-up");
                 thread.setDaemon(true);
                 return thread;
             }), Clock.systemUTC());
    }

    MealFollowUp(MealsSinceBolus mealsSinceBolus, MealBolusService mealBolusService, NightscoutReadClient nightscout,
                 HomeAssistantClient homeAssistant, MealFollowUpProperties properties,
                 MealBolusProperties bolusProperties, MealFollowUpCheckRepository repository,
                 ScheduledExecutorService executor, Clock clock) {
        this.mealsSinceBolus = mealsSinceBolus;
        this.mealBolusService = mealBolusService;
        this.nightscout = nightscout;
        this.homeAssistant = homeAssistant;
        this.properties = properties;
        this.bolusProperties = bolusProperties;
        this.repository = repository;
        this.executor = executor;
        this.clock = clock;
    }

    @EventListener
    public void onMealsSubmitted(MealsSubmittedEvent event) {
        onMealAdded(event.foods());
    }

    synchronized void onMealAdded(List<SingleFoodQueryResult> added) {
        if (!properties.isEnabled()) {
            return;
        }
        Instant now = clock.instant();
        for (SingleFoodQueryResult food : added) {
            if (!mealsSinceBolus.isIgnored(food) && food.getCarbEquivalent() != null
                && food.getCarbEquivalent()
                       .getGrams() > 0) {
                recent.add(new Eaten(food.getAddedAt() == null ? now : food.getAddedAt(), food.getCarbEquivalent()
                                                                                              .getGrams()));
            }
        }
        Instant keepFrom = now.minus(properties.getUntil())
                              .minus(properties.getMealGap());
        recent.removeIf(e -> e.at()
                              .isBefore(keepFrom));
        Instant newest = newestBigMeal();
        if (newest != null && !newest.equals(mealAt)) {
            mealAt = newest;
            notified = false;
            schedule(Math.max(0, Duration.between(now, mealAt.plus(properties.getFrom()))
                                         .toMillis()));
        }
    }

    /** The newest food of the newest meal (foods less than {@code mealGap} apart) of at least {@code minMealCarbs}. */
    private Instant newestBigMeal() {
        Instant result = null;
        Instant previous = null;
        double grams = 0;
        Instant last = null;
        for (Eaten e : recent) {
            if (previous != null && Duration.between(previous, e.at())
                                            .compareTo(properties.getMealGap()) >= 0) {
                grams = 0;
            }
            grams += e.grams();
            last = e.at();
            if (grams >= properties.getMinMealCarbs()) {
                result = last;
            }
            previous = e.at();
        }
        return result;
    }

    private void schedule(long delayMillis) {
        if (pending != null) {
            pending.cancel(false);
        }
        pending = executor.schedule(this::check, delayMillis, TimeUnit.MILLISECONDS);
    }

    synchronized void check() {
        if (notified || mealAt == null) {
            return;
        }
        Instant now = clock.instant();
        try {
            BolusProposal proposal = mealBolusService.propose();
            List<GlucoseEntry> glucose = nightscout.getEntries(now.minus(properties.getNoLowWithin()),
                                                               now.plusSeconds(60));
            LoopState loop = BolusContextService.newestRun(nightscout.getDeviceStatuses(
                    now.minus(Duration.ofMinutes(bolusProperties.getMaxLoopAgeMinutes())), now.plusSeconds(60),
                    LoopState.FIELDS));
            MealFollowUpRule.Decision decision = MealFollowUpRule.decide(proposal, glucose, loop, properties, now);
            save(now, proposal, loop, decision);
            log.info("Kontrola po posiłku ({} min po posiłku): {}", Duration.between(mealAt, now)
                                                                           .toMinutes(), decision.reason());
            if (decision.send()) {
                homeAssistant.sendNotification(MealMessage.followUp(proposal, decision, loop),
                                               HomeAssistantClient.MEAL_TAG, HomeAssistantClient.MEAL_TIMEOUT_SECONDS);
                notified = true;
                return;
            }
        } catch (RuntimeException e) {
            log.error("Kontrola po posiłku nie powiodła się", e);
        }
        long interval = properties.getInterval()
                                  .toMillis();
        if (!now.plusMillis(interval)
                .isAfter(mealAt.plus(properties.getUntil()))) {
            schedule(interval);
        }
    }

    private void save(Instant now, BolusProposal proposal, LoopState loop, MealFollowUpRule.Decision decision) {
        try {
            MealFollowUpCheck row = new MealFollowUpCheck();
            row.setCreatedAt(now);
            row.setMealAt(mealAt);
            if (proposal != null) {
                BolusContext c = proposal.context();
                row.setBg(c.bg());
                row.setDelta15(c.delta15());
                row.setCarbsInAction(c.balance() == null ? null : Math.round(c.balance()
                                                                              .carbs() * 10) / 10.0);
                row.setProposedDose(proposal.proposedDose());
            }
            row.setRise30(decision.rise30());
            row.setLowestBg(decision.lowestBg());
            if (loop != null) {
                row.setEventualBg(loop.eventualBg());
                row.setInsulinReq(loop.insulinReq());
            }
            row.setDose(decision.dose());
            row.setNotified(decision.send());
            row.setDecision(decision.reason());
            repository.save(row);
        } catch (RuntimeException e) {
            log.warn("Kontrola po posiłku nie została zapisana", e);
        }
    }

    @PreDestroy
    void shutdown() {
        executor.shutdownNow();
    }
}
