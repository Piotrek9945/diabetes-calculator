package pl.diabetes.calculator.service;

import pl.diabetes.calculator.bolus.BolusCalculator;
import pl.diabetes.calculator.bolus.BolusContext;
import pl.diabetes.calculator.bolus.BolusProposal;
import pl.diabetes.calculator.bolus.MealBolusProperties;
import pl.diabetes.calculator.bolus.InsulinBalance;
import pl.diabetes.calculator.bolus.MealsSinceBolus;
import pl.diabetes.calculator.config.MealBolusReminderProperties;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.cache.DuplicateMealGuard;
import pl.diabetes.calculator.cache.LastSubmissionCache;
import pl.diabetes.calculator.cache.MealCache;
import pl.diabetes.calculator.cache.ProfileCache;
import pl.diabetes.calculator.client.NightscoutWriteClient;
import pl.diabetes.calculator.config.WbtEcarbsProperties;
import pl.diabetes.calculator.equivalent.calculator.ExtendedCarbsPlanner;
import pl.diabetes.calculator.equivalent.calculator.model.ExtendedCarbsPlan;
import pl.diabetes.calculator.equivalent.calculator.model.ProteinFatEquivalent;
import pl.diabetes.calculator.model.CountModifier;
import pl.diabetes.calculator.model.FoodQueryResult;
import pl.diabetes.calculator.model.Profile;
import pl.diabetes.calculator.model.food.query.result.SingleFoodQueryResult;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.repository.MealHistoryRepository;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class MealServiceTest {

    private final ProfileCache profileCache = mock(ProfileCache.class);
    private final LastSubmissionCache carbTasks = mock(LastSubmissionCache.class);
    private final MealSubmitScheduler mealTimer = mock(MealSubmitScheduler.class);
    private final DuplicateMealGuard guard = mock(DuplicateMealGuard.class);
    private final MealHistoryRepository history = mock(MealHistoryRepository.class);
    private final NightscoutWriteClient nightscout = mock(NightscoutWriteClient.class);
    private final pl.diabetes.calculator.bolus.MealBolusService mealBolus =
            mock(pl.diabetes.calculator.bolus.MealBolusService.class);
    private final MealsSinceBolus mealsSinceBolus =
            org.mockito.Mockito.spy(new MealsSinceBolus(new MealBolusReminderProperties()));
    private final MealService service = new MealService(mealTimer, profileCache, carbTasks,
                                                        history, guard,
                                                        mock(org.springframework.context.ApplicationEventPublisher.class),
                                                        new ExtendedCarbsPlanner(new WbtEcarbsProperties()),
                                                        nightscout, mealBolus, mealsSinceBolus,
                                                        new MealBolusProperties());

    private static SingleFoodQueryResult bread() {
        return bread(2.0);
    }

    private static SingleFoodQueryResult bread(double slices) {
        FoodItem item = new FoodItem();
        item.set_id("1");
        item.setName("chleb");
        item.setPortion(1);
        item.setUnit("kromka");
        item.setCarbs(30.0);
        item.setEnergy(150);
        return new SingleFoodQueryResult(new FoodQueryResult(CountModifier.NORMAL, slices, item, false));
    }

    /** IC 10, ISF 40, target 103; the balance holds {@code grams} of carbs and {@code bolusIob}. */
    private static BolusProposal proposal(int bg, double delta15, double grams, double bolusIob,
                                          java.time.Instant lastManualBolus) {
        BolusContext context = new BolusContext(java.time.Instant.EPOCH, bg, delta15, 0.0, 0.0, 40.0, 103.0, 10.0,
                                                100, List.of())
                .withBalance(new InsulinBalance(grams / 10, grams, bolusIob, lastManualBolus), 0.0);
        return BolusCalculator.propose(context, new MealBolusProperties(), "obiad", 60);
    }

    @BeforeEach
    void profile() {
        Profile profile = mock(Profile.class);
        when(profile.getCurrentInsulinCarbRatio()).thenReturn(10.0);
        when(profileCache.getProfile()).thenReturn(profile);
    }

    @AfterEach
    void clearMeal() {
        MealCache.clearMeal();
    }

    /** 20.12.2026: a typo gave 4714 g of pizza and 742 IU; a meal above meal-bolus.max-meal-dose is not added. */
    @Test
    void mealAboveTheDoseLimitIsRejectedBeforeAnythingIsSaved() {
        when(guard.tryRegister(any())).thenReturn(true);

        String reply = service.submitMeals(List.of(bread(11))); // 330 g, IC 10 = 33 IU

        assertThat(reply).startsWith("❌ Odrzucono: 330 g węglowodanów to " + BolusCalculator.format(33.0)
                                     + " IU, więcej niż limit 30 IU. Sprawdź ilość i dodaj ponownie:\r\n• 11 ")
                         .contains("chleb");
        verifyNoInteractions(history, carbTasks, mealTimer, mealBolus, guard);
    }

    @Test
    void mealAtTheDoseLimitIsAdded() {
        when(guard.tryRegister(any())).thenReturn(true);

        String reply = service.submitMeals(List.of(bread(10))); // 300 g, IC 10 = 30 IU

        assertThat(reply).startsWith("✅ Dodano posiłek");
    }

    @Test
    void errorAfterCarbsAreScheduledIsAWarningWithMealDetails() {
        when(guard.tryRegister(any())).thenReturn(true);
        org.mockito.Mockito.doThrow(new IllegalStateException("brak listy")).when(mealsSinceBolus).list(any(), any());
        SingleFoodQueryResult bread = bread();

        String reply = service.submitMeals(List.of(bread));

        verify(carbTasks).addCarb(bread);
        assertThat(reply).startsWith("⚠️ Dodano posiłek, ale wystąpił błąd: brak listy\r\n\r\n• 2 kromki chleba\r\n")
                         .contains("🌾 WW: ")
                         .doesNotContain("Podaj:");
    }

    @Test
    void replyDoseIsTheBalanceWithItsCalculationBelowWwAndWbt() {
        when(guard.tryRegister(any())).thenReturn(true);
        BolusProposal proposal = proposal(87, 6.0, 60, 0, null);
        when(mealBolus.proposeAndLog(any())).thenReturn(proposal);

        String reply = service.submitMeals(List.of(bread()));

        String dose = BolusCalculator.format(proposal.proposedDose());
        assertThat(reply).startsWith("✅ Dodano posiłek\r\nPodaj: 💉 " + dose + " IU\r\n")
                         .contains("\r\n\r\nLista posiłków od ostatniego bolusa:\r\n• 2 kromki chleba\r\n🌾 WW: ")
                         .endsWith("\r\n\r\n🧪 Sposób obliczenia: " + dose + " IU = węglowodany "
                                   + BolusCalculator.format(6.0) + " × 90% − korekta " + BolusCalculator.format(0.4)
                                   + " + trend " + BolusCalculator.format(0.3) + " (BG 87 (+6/15 min))");
    }

    @Test
    void theListShowsTheFoodsSinceTheLastManualBolusForInformation() {
        when(guard.tryRegister(any())).thenReturn(true);
        SingleFoodQueryResult beforeBolus = bread();
        beforeBolus.setAddedAt(java.time.Instant.now().minusSeconds(40 * 60));
        MealCache.addFood(beforeBolus);
        SingleFoodQueryResult afterBolus = bread();
        afterBolus.setAddedAt(java.time.Instant.now().minusSeconds(20 * 60));
        MealCache.addFood(afterBolus);
        when(mealBolus.proposeAndLog(any())).thenReturn(proposal(150, 0.0, 180, 3.0,
                                                                 java.time.Instant.now().minusSeconds(30 * 60)));

        String reply = service.submitMeals(List.of(bread()));

        assertThat(reply.split("• 2 kromki chleba", -1)).hasSize(3); // the one after the bolus and the new one
    }

    /** 14.12.2026: the bolus came 20 s before the food by the pump clock; the food just added is still listed. */
    @Test
    void theFoodJustAddedIsListedEvenRightAfterABolus() {
        when(guard.tryRegister(any())).thenReturn(true);
        when(mealBolus.proposeAndLog(any())).thenReturn(proposal(150, 0.0, 60, 6.6,
                                                                 java.time.Instant.now().minusSeconds(20)));

        String reply = service.submitMeals(List.of(bread()));

        assertThat(reply).contains("• 2 kromki chleba").doesNotContain("Podaj");
    }

    @Test
    void addReplyBelowTheMinimumDoseHasOnlyTheList() {
        when(guard.tryRegister(any())).thenReturn(true);
        when(mealBolus.proposeAndLog(any())).thenReturn(proposal(103, 0.0, 60, 5.2, null)); // 5.4 − 5.2 = 0.2

        String reply = service.submitMeals(List.of(bread()));

        assertThat(reply).startsWith("✅ Dodano posiłek\r\nLista posiłków od ostatniego bolusa:\r\n• 2 kromki chleba")
                         .doesNotContain("Podaj").doesNotContain("Sposób obliczenia");
    }

    @Test
    void glucoseRuleKeepsTheUsualDoseAndWarnsBelowIt() {
        when(guard.tryRegister(any())).thenReturn(true);
        BolusProposal proposal = proposal(62, -2.0, 60, 0, null);
        when(mealBolus.proposeAndLog(any())).thenReturn(proposal);

        String reply = service.submitMeals(List.of(bread()));

        assertThat(proposal.proposedDose()).isZero();
        assertThat(proposal.doseIgnoringSafety()).isGreaterThan(0.5);
        String usual = BolusCalculator.format(proposal.doseIgnoringSafety());
        assertThat(reply).startsWith("✅ Dodano posiłek\r\nPodaj: 💉 " + usual + " IU\r\n⚠️ BG 62")
                         .contains("zostaw pętli\r\n\r\nLista posiłków od ostatniego bolusa:")
                         .contains("🧪 Sposób obliczenia: " + usual + " IU = ")
                         .doesNotContain("IU – BG");
    }

    @Test
    void mealViewIsEmptyBelowTheMinimumDoseAndFullAboveIt() {
        MealCache.addFood(bread());
        when(mealBolus.propose()).thenReturn(proposal(103, 0.0, 60, 0, null));

        assertThat(service.getMealList()).startsWith("🍽️ Posiłki bez bolusa\r\nPodaj: 💉 5")
                                         .contains("Lista posiłków od ostatniego bolusa:");

        when(mealBolus.propose()).thenReturn(proposal(103, 0.0, 60, 5.2, null));

        assertThat(service.getMealList()).isEmpty();
    }

    @Test
    void withoutAProposalTheReplyHasNoDose() {
        when(guard.tryRegister(any())).thenReturn(true);
        when(mealBolus.proposeAndLog(any())).thenThrow(new RuntimeException("x"));

        String reply = service.submitMeals(List.of(bread()));

        assertThat(reply).contains("• 2 kromki chleba")
                         .doesNotContain("Podaj")
                         .doesNotContain("Sposób obliczenia");
    }

    private static SingleFoodQueryResult sent(String nightscoutId) {
        SingleFoodQueryResult food = bread();
        food.setNightscoutCarbId(nightscoutId);
        MealCache.addFood(food);
        return food;
    }

    @Test
    void submissionIsRememberedWholeForUndo() {
        when(guard.tryRegister(any())).thenReturn(true);
        SingleFoodQueryResult bread = bread();
        SingleFoodQueryResult other = bread();

        service.submitMeals(List.of(bread, other));

        verify(carbTasks).addCarb(bread);
        verify(carbTasks).addCarb(other);
        verify(carbTasks).remember(List.of(bread));
        verify(carbTasks).remember(List.of(bread, other)); // a failure mid-way still leaves the sent ones undoable
    }

    @Test
    void undoRemovesAllFoodsOfTheLastSubmissionFromNightscoutAndTheMeal() {
        SingleFoodQueryResult earlier = sent("ns-0");
        SingleFoodQueryResult bread = sent("ns-1");
        SingleFoodQueryResult yogurt = sent("ns-2");
        when(carbTasks.getLast()).thenReturn(List.of(bread, yogurt));

        String reply = service.undoLastMeal();

        verify(nightscout).deleteTreatment("ns-1");
        verify(nightscout).deleteTreatment("ns-2");
        verify(history).deleteById(bread.getId());
        verify(history).deleteById(yogurt.getId());
        verify(guard).reset();
        verify(mealTimer, never()).cancelScheduler(); // the earlier food still waits for its WBT
        assertThat(MealCache.getMealFoods()).containsExactly(earlier);
        assertThat(reply).startsWith("↺ Usunięto:")
                         .doesNotContain("Nie cofnięto");
    }

    @Test
    void previewShowsWhatUndoWouldRemoveWithoutChangingAnything() {
        SingleFoodQueryResult bread = sent("ns-1");
        when(carbTasks.getLast()).thenReturn(List.of(bread));

        List<String> preview = service.lastMealPreview();

        assertThat(preview.get(0)).isEqualTo("• 2 kromki chleba");
        verifyNoInteractions(nightscout, history);
        assertThat(MealCache.getMealFoods()).contains(bread);
    }

    @Test
    void previewIsEmptyOnceTheMealWasSent() {
        SingleFoodQueryResult bread = bread(); // not in MealCache
        when(carbTasks.getLast()).thenReturn(List.of(bread));

        assertThat(service.lastMealPreview()).isEmpty();
    }

    @Test
    void undoThatEmptiesTheMealStopsItsWbtTimer() {
        SingleFoodQueryResult bread = sent("ns-1");
        when(carbTasks.getLast()).thenReturn(List.of(bread));

        String reply = service.undoLastMeal();

        assertThat(reply).startsWith("↺ Usunięto:\r\n• 2 kromki chleba")
                         .doesNotContain("——————————")
                         .doesNotContain("Brak posiłków od ostatniego bolusa");

        verify(mealTimer).cancelScheduler();
        assertThat(MealCache.getMealFoods()).isEmpty();
    }

    @Test
    void undoWithoutNightscoutEntryOnlyRemovesTheFoodLocally() {
        SingleFoodQueryResult bread = sent(null);
        when(carbTasks.getLast()).thenReturn(List.of(bread));

        String reply = service.undoLastMeal();

        verifyNoInteractions(nightscout);
        verify(history).deleteById(bread.getId());
        assertThat(MealCache.getMealFoods()).isEmpty();
        assertThat(reply).startsWith("↺ Usunięto:");
    }

    @Test
    void undoIsRefusedOnceTheMealWasSent() {
        SingleFoodQueryResult bread = bread(); // not in MealCache: the meal timer has sent the WBT and cleared it
        bread.setNightscoutCarbId("ns-1");
        when(carbTasks.getLast()).thenReturn(List.of(bread));

        String reply = service.undoLastMeal();

        verifyNoInteractions(nightscout, history);
        assertThat(reply).isEqualTo("❌ Nie ma posiłku do cofnięcia");
    }

    @Test
    void failedNightscoutDeleteKeepsThatFoodSoUndoCanBeRetried() {
        SingleFoodQueryResult bread = sent("ns-1");
        SingleFoodQueryResult yogurt = sent("ns-2");
        when(carbTasks.getLast()).thenReturn(List.of(bread, yogurt));
        doThrow(new IllegalStateException("Nie udało się usunąć posiłku z Nightscout: HTTP 500 ")).when(nightscout)
                                                                                                .deleteTreatment("ns-2");

        String reply = service.undoLastMeal();

        verify(carbTasks).forget(bread.getId());
        verify(carbTasks, never()).forget(yogurt.getId());
        verify(history, never()).deleteById(yogurt.getId());
        verify(mealTimer, never()).cancelScheduler();
        assertThat(MealCache.getMealFoods()).containsExactly(yogurt);
        assertThat(reply).startsWith("↺ Usunięto:")
                         .contains("❌ Nie cofnięto reszty (spróbuj ponownie): Nie udało się usunąć posiłku z Nightscout: HTTP 500");
    }

    @Test
    void undoFailingForEveryFoodRemovesNothing() {
        SingleFoodQueryResult bread = sent("ns-1");
        when(carbTasks.getLast()).thenReturn(List.of(bread));
        doThrow(new IllegalStateException("brak połączenia")).when(nightscout)
                                                             .deleteTreatment("ns-1");

        String reply = service.undoLastMeal();

        verifyNoInteractions(history);
        verify(guard, never()).reset();
        assertThat(MealCache.getMealFoods()).containsExactly(bread);
        assertThat(reply).isEqualTo("❌ Nie cofnięto posiłku: brak połączenia");
    }

    @Test
    void extendedCarbsLineShowsWhatAapsGets() {
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.forLanguageTag("pl-PL"));
        try {
            String line = MealService.extendedCarbsLine(new ExtendedCarbsPlan(21, Duration.ofMinutes(60), 360, 50, 4.1),
                                                        new ProteinFatEquivalent(4.1));

            assertThat(line).isEqualTo("〰 Rozłożone 21 g (50% z 4,1 WBT), od +60 min przez 360 min");
        } finally {
            Locale.setDefault(previous);
        }
    }
}
