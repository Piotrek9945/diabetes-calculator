package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.ResponseEntity;
import pl.diabetes.calculator.BaseTest;
import pl.diabetes.calculator.helpers.UnitParser;
import pl.diabetes.calculator.model.entity.Food;
import pl.diabetes.calculator.model.entity.FoodUnit;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class FoodUnitControllerTest extends BaseTest {

    @Autowired
    private FoodUnitController controller;
    @Autowired
    private pl.diabetes.calculator.cache.FoodUnitCache foodUnitCache;
    @Autowired
    private pl.diabetes.calculator.cache.FoodCache foodCache;

    @Test
    void listsTheUnitsWithTheNumberOfFoods() {
        when(foodUnitRepository.findAll()).thenReturn(List.of(new FoodUnit("łyżka", "łyżki", Set.of("łyżek")),
                                                              new FoodUnit("g", "g", Set.of())));
        when(foodRepository.countByUnit()).thenReturn(List.<Object[]>of(new Object[]{"g", 3L}));

        List<FoodUnitController.UnitResponse> units = controller.list();

        assertThat(units).extracting(FoodUnitController.UnitResponse::name, FoodUnitController.UnitResponse::foodCount)
                         .containsExactly(org.assertj.core.groups.Tuple.tuple("g", 3L),
                                          org.assertj.core.groups.Tuple.tuple("łyżka", 0L));
    }

    @Test
    void aUnitUsedByFoodsIsNotDeletedAndTheirNamesAreReturned() {
        when(foodUnitRepository.existsById("kostka")).thenReturn(true);
        when(foodRepository.findByUnit("kostka")).thenReturn(List.of(food("czekolada gorzka"),
                                                                     food("czekolada mleczna")));

        ResponseEntity<?> response = controller.delete("kostka");

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(409);
        FoodUnitController.UnitInUseResponse body = (FoodUnitController.UnitInUseResponse) response.getBody();
        assertThat(body.foods()).containsExactly("czekolada gorzka", "czekolada mleczna");
        assertThat(body.message()).isEqualTo(
                "Jednostka „kostka” jest używana przez: czekolada gorzka, czekolada mleczna");
        verify(foodUnitRepository, never()).deleteById(any());
    }

    @Test
    void anUnusedUnitIsDeleted() {
        when(foodUnitRepository.existsById("kubek")).thenReturn(true);
        when(foodRepository.findByUnit("kubek")).thenReturn(List.of());

        assertThat(controller.delete("kubek")
                             .getStatusCode()
                             .value()).isEqualTo(204);
        verify(foodUnitRepository).deleteById("kubek");
    }

    @Test
    void addsAUnitWithItsFormsInLowercaseWithTheirPolishLetters() {
        when(foodUnitRepository.save(any(FoodUnit.class))).thenAnswer(i -> i.getArgument(0));

        ResponseEntity<?> response = controller.add(new FoodUnitController.UnitRequest(" kubek ", "kubki",
                                                                                        List.of("Kubeczek", " ",
                                                                                                "kubki", "kubków",
                                                                                                "kubkow")));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(201);
        FoodUnitController.UnitResponse body = (FoodUnitController.UnitResponse) response.getBody();
        assertThat(body.name()).isEqualTo("kubek");
        assertThat(body.forms()).containsExactly("kubeczek", "kubków");
    }

    @Test
    void aFormOfAnotherUnitIsRejected() {
        ResponseEntity<?> response = controller.add(new FoodUnitController.UnitRequest("łyża", "łyży",
                                                                                        List.of("łyżek")));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(400);
        assertThat(response.getBody()).isEqualTo("Słowo „łyżek” należy już do jednostki „łyżka”");
    }

    @Test
    void aUnitMustBeOneWord() {
        ResponseEntity<?> response = controller.add(new FoodUnitController.UnitRequest("mała miska", "", null));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(400);
        assertThat(response.getBody()).isEqualTo("Nazwa jednostki musi być jednym słowem: mała miska");
    }

    @Test
    void aUnitHasOnlyLetters() {
        ResponseEntity<?> response = controller.add(new FoodUnitController.UnitRequest("kubek/2", "", null));

        assertThat(response.getBody()).isEqualTo("Nazwa jednostki może zawierać tylko litery: kubek/2");
    }

    @Test
    void renamingAUnitRenamesItInTheFoods() {
        when(foodUnitRepository.findById("paluszek")).thenReturn(Optional.of(new FoodUnit("paluszek", "paluszki",
                                                                                          Set.of())));
        when(foodUnitRepository.save(any(FoodUnit.class))).thenAnswer(i -> i.getArgument(0));

        // the service itself: its transaction needs a real EntityManager
        var service = new pl.diabetes.calculator.service.FoodUnitService(foodUnitRepository, foodRepository,
                                                                         foodUnitCache, foodCache);

        assertThat(service.update("paluszek", "batonik", "batoniki", List.of())).isPresent();
        verify(foodRepository).renameUnit("paluszek", "batonik");
        verify(foodUnitRepository).deleteById("paluszek");
        assertThat(UnitParser.getUnits()).isNotEmpty();
    }

    private static Food food(String name) {
        return Food.create(List.of(name), "kostka", 1, 5, 30, Instant.now());
    }
}
