package pl.diabetes.calculator.foodlookup;

import pl.diabetes.calculator.photo.AgreementFlag;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import pl.diabetes.calculator.BaseTest;
import pl.diabetes.calculator.cache.DuplicateMealGuard;
import pl.diabetes.calculator.cache.ProfileCache;
import pl.diabetes.calculator.controller.FoodQueryController;
import pl.diabetes.calculator.model.FoodQueryBuilder;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.model.request.QueryRequest;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.service.FoodService;
import pl.diabetes.calculator.service.MealService;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FoodProposalTest extends BaseTest {

    @Autowired
    FoodQueryController controller;
    @Autowired
    DuplicateMealGuard duplicateMealGuard;
    @Autowired
    FoodService foodService;
    @Autowired
    pl.diabetes.calculator.service.FoodUnitService foodUnitService;
    @Autowired
    FoodProposalService foodProposalService;
    @Autowired
    FoodQueryBuilder foodQueryBuilder;
    @Autowired
    MealService mealService;
    @Autowired
    ProfileCache profileCache;

    @BeforeEach
    void setUp() {
        duplicateMealGuard.reset();
        foodProposalService.reject();
        pl.diabetes.calculator.cache.MealCache.clearMeal();
        when(foodRepository.save(any(Food.class))).thenAnswer(invocation -> invocation.getArgument(0));
    }

    private String query(String text) {
        return controller.queryFoodAndAddToMeal(new QueryRequest(text))
                         .getBody();
    }

    private static FoodLookupRequest named(String name) {
        return org.mockito.ArgumentMatchers.argThat(r -> r != null && name.equals(r.name()));
    }

    private static Optional<FoodLookupAnswer> answer(String name, double carbs, double protein, double fat,
                                                     double energy, double grams) {
        return Optional.of(new FoodLookupAnswer("G3.6 Flash + G3.5 Lite", true, name, carbs, protein, fat, energy,
                                                grams));
    }

    @Test
    void unknownFoodWithUnitIsProposedInMealReplyFormat() {
        when(aiFoodLookupService.lookup(named("tofu wędzonego"))).thenReturn(answer("tofu wędzone", 2, 16, 9, 150, 100));

        String reply = query("150 g tofu wędzonego");

        assertThat(reply).startsWith("❓ Nowy posiłek:\r\n150 g tofu wędzonego\r\n💉 Dawka ")
                         .contains("🥩 WBT: ")
                         .endsWith("\r\nCzy dodać do bazy?");
        verify(foodRepository, never()).save(any());
    }

    @Test
    void aNewUnitProposedByAiIsAddedOnConfirm() {
        when(aiFoodLookupService.lookup(org.mockito.ArgumentMatchers.<FoodLookupRequest>argThat(
                r -> r != null && r.unit() == null && r.countGiven() && r.units()
                                                                         .contains("łyżka") && "dwa kubki kakao".equals(
                        r.query())))).thenReturn(Optional.of(
                new FoodLookupAnswer("A", true, "kakao", 20, 7, 5, 150, 250).withUnit("kubek", true, "kubki",
                                                                                     List.of("kubków"))));
        when(foodUnitRepository.save(any(pl.diabetes.calculator.model.entity.FoodUnit.class))).thenAnswer(
                invocation -> invocation.getArgument(0));
        java.util.List<pl.diabetes.calculator.model.entity.FoodUnit> withMug = new java.util.ArrayList<>(
                pl.diabetes.calculator.helpers.DefaultFoodUnits.all());
        withMug.add(new pl.diabetes.calculator.model.entity.FoodUnit("kubek", "kubki", java.util.Set.of("kubków")));
        when(pl.diabetes.calculator.cache.MockedFoodUnitCacheConfig.REPOSITORY.findAll(
                any(org.springframework.data.domain.Sort.class))).thenReturn(withMug);

        String proposal = query("dwa kubki kakao");

        assertThat(proposal).contains("\r\n2 kubki kakao\r\n")
                            .contains("Nowa jednostka: kubek (kubki)")
                            .endsWith("Czy dodać do bazy?");
        ArgumentCaptor<pl.diabetes.calculator.model.entity.FoodUnit> unit = ArgumentCaptor.forClass(
                pl.diabetes.calculator.model.entity.FoodUnit.class);
        try {
            String reply = controller.confirmPendingFood()
                                     .getBody();
            verify(foodUnitRepository).save(unit.capture());
            assertThat(unit.getValue()
                           .getName()).isEqualTo("kubek");
            assertThat(unit.getValue()
                           .getForms()).containsExactly("kubków");
            ArgumentCaptor<Food> saved = ArgumentCaptor.forClass(Food.class);
            verify(foodRepository).save(saved.capture());
            assertThat(saved.getValue()
                            .getUnit()).isEqualTo("kubek");
            assertThat(reply).startsWith("✅ Dodano posiłek")
                             .contains("• 2 kubki kakao");
        } finally {
            pl.diabetes.calculator.cache.MockedFoodUnitCacheConfig.reset();
        }
    }

    @Test
    void confirmSavesFoodInTheFoodDbAndAddsItToTheMeal() {
        when(aiFoodLookupService.lookup(named("chleba orkiszowego"))).thenReturn(answer("chleb orkiszowy", 15.4, 3,
                                                                                            1, 85, 40));
        String proposal = query("2 kromki chleba orkiszowego");
        assertThat(proposal).startsWith("❓ Nowy posiłek:\r\n2 kromki chleba orkiszowego\r\n")
                            .contains("🌾 WW: 3.1")
                            .endsWith("""
                                              \r
                                              -----\r
                                              Wartości odżywcze w 100 g:\r
                                              Węglowodany: 39 g\r
                                              Białko: 8 g\r
                                              Tłuszcz: 3 g\r
                                              Energia: 213 kcal\r
                                              -----\r
                                              Czy dodać do bazy?""");
        assertThat(proposal.indexOf("-----")).isGreaterThan(proposal.indexOf("WW:"));

        String reply = controller.confirmPendingFood()
                                 .getBody();

        ArgumentCaptor<Food> saved = ArgumentCaptor.forClass(Food.class);
        verify(foodRepository).save(saved.capture());
        assertThat(saved.getValue()).extracting(Food::getNames, Food::getUnit, Food::getPortion, Food::getCarbs,
                                                Food::getEnergy, Food::getFat, Food::getProtein)
                                    .containsExactly(List.of("chleb orkiszowy"), "kromka", 1, 15.4, 85, 0, 0);
        assertThat(reply).startsWith("✅ Dodano posiłek\r\nPodaj: 💉 ")
                         .contains("• 2 kromki chleba orkiszowego\r\n🌾 WW: 3.1");
        assertThat(controller.confirmPendingFood()
                             .getBody()).isEmpty();
    }

    @Test
    void aTinyFoodIsSavedPerOnePieceWithOneDecimalOfCarbs() {
        when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(answer("pałeczka", 0.49, 0.05, 0.02, 2.66, 0.7));
        query("hummus");
        controller.confirmPendingFood();

        ArgumentCaptor<Food> saved = ArgumentCaptor.forClass(Food.class);
        verify(foodRepository).save(saved.capture());
        assertThat(saved.getValue()).extracting(Food::getPortion, Food::getCarbs, Food::getEnergy)
                                    .containsExactly(1, 0.5, 3);
    }

    @Test
    void wholeCarbsAreWrittenWithoutADecimalPoint() throws Exception {
        com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        FoodItem item = new FoodItem();
        item.setCarbs(15.0);
        assertThat(mapper.writeValueAsString(pl.diabetes.calculator.model.response.FoodResponse.of(item)))
                .contains("\"carbs\":15,");
        item.setCarbs(0.5);
        assertThat(mapper.writeValueAsString(pl.diabetes.calculator.model.response.FoodResponse.of(item)))
                .contains("\"carbs\":0.5,");
    }

    @Test
    void foodWithoutCountIsProposedAsOneUnit() {
        when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(answer("hummus", 3, 2, 5, 65, 30));

        assertThat(query("hummus")).startsWith("❓ Nowy posiłek:\r\n1 sztuka hummusu\r\n");
    }

    @Test
    void silentModelsGiveTheNotFoundReplyWithTheReason() {
        when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(Optional.of(
                new FoodLookupAnswer("", false, null, 0, 0, 0, 0, 0, AgreementFlag.RED,
                                     "(2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy.")));

        assertThat(query("hummus")).isEqualTo("❓ Nie znaleziono posiłku w bazie danych\r\n"
                                              + "Powód: (2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy.");
    }

    @Test
    void notGreenFlagShowsTheReasonBeforeTheQuestion() {
        when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(Optional.of(
                new FoodLookupAnswer("A + B", true, "hummus", 3, 2, 5, 65, 30, AgreementFlag.RED,
                                     "(2/4) modele bez odpowiedzi")));

        assertThat(query("hummus")).endsWith("Powód: (2/4) modele bez odpowiedzi\r\nCzy dodać do bazy?");
    }

    @Test
    void notGreenFlagGoesRightAfterTheQuestionMark() {
        for (AgreementFlag flag : List.of(AgreementFlag.YELLOW, AgreementFlag.RED)) {
            when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(
                    Optional.of(new FoodLookupAnswer("A + B", true, "hummus", 3, 2, 5, 65, 30, flag)));

            assertThat(query("hummus")).startsWith("❓" + flag.icon() + " Nowy posiłek:\r\n1 sztuka hummusu\r\n");
        }
    }

    @Test
    void rejectForgetsTheFoodAndSaysSo() {
        when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(answer("hummus", 3, 2, 5, 65, 30));
        query("hummus");

        assertThat(controller.rejectPendingFood()
                             .getBody()).isEqualTo("Odrzucono posiłek");
        assertThat(controller.rejectPendingFood()
                             .getBody()).isEmpty();
        assertThat(controller.confirmPendingFood()
                             .getBody()).isEmpty();
        verify(foodRepository, never()).save(any());
    }

    @Test
    void foodUnknownToAiIsStillNotFound() {
        when(aiFoodLookupService.lookup(any(FoodLookupRequest.class))).thenReturn(Optional.empty());

        assertThat(query("abrakadabra")).isEqualTo("❓ Nie znaleziono posiłku w bazie danych");
        assertThat(controller.confirmPendingFood()
                             .getBody()).isEmpty();
    }

    @Test
    void severalFoodsAreNotLookedUp() {
        String reply = query("3 łyżki śmietany i 150 g tofu wędzonego");

        verify(aiFoodLookupService, never()).lookup(any(), anyInt(), any());
        assertThat(reply).doesNotContain("Nowy posiłek");
    }

    @Test
    void failedSaveKeepsTheProposalForAnotherYes() {
        when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(answer("hummus", 3, 2, 5, 65, 30));
        query("hummus");
        doThrow(new IllegalStateException("connection refused")).when(foodRepository)
                                                                .save(any(Food.class));

        assertThat(controller.confirmPendingFood()
                             .getBody()).isEqualTo("❌ Nie udało się dodać posiłku do bazy");

        Mockito.doAnswer(invocation -> invocation.getArgument(0))
               .when(foodRepository)
               .save(any(Food.class));
        assertThat(controller.confirmPendingFood()
                             .getBody()).startsWith("✅ Dodano posiłek\r\nPodaj: 💉 ").contains("• 1 sztuka hummusu");
    }

    @Test
    void proposalExpiresAfterTenMinutes() {
        MutableClock clock = new MutableClock(Instant.parse("2026-12-09T12:00:00Z"));
        FoodProposalService service = new FoodProposalService(foodQueryBuilder, aiFoodLookupService,
                                                              foodService, mealService, foodUnitService,
                                                              profileCache, clock);
        when(aiFoodLookupService.lookup(named("hummus"))).thenReturn(answer("hummus", 3, 2, 5, 65, 30));
        assertThat(service.propose("hummus")).isPresent();

        clock.now = clock.now.plus(FoodProposalService.TTL)
                             .plusSeconds(1);

        assertThat(service.confirm()).isEmpty();
        verify(foodRepository, never()).save(any());
    }

    @Test
    void queryNameIsAddedAsAliasOnlyWhenSearchWouldNotFindTheAiName() {
        FoodItem item = new FoodItem();
        item.setName("chleb orkiszowy");

        assertThat(FoodProposalService.dbNames(item, "chleba orkiszowy")).containsExactly("chleb orkiszowy");
        assertThat(FoodProposalService.dbNames(item, "pieczywo")).containsExactly("chleb orkiszowy", "pieczywo");
    }

    @Test
    void slashInTheAiNameIsPartOfTheName() {
        FoodItem item = new FoodItem();
        item.setName("sok jabłkowy/sok z jabłek");

        assertThat(FoodProposalService.dbNames(item, "napój")).containsExactly("sok jabłkowy/sok z jabłek", "napój");
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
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
}
