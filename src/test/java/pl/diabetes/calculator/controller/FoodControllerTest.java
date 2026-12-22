package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.model.nightscout.response.FoodItem;
import pl.diabetes.calculator.service.FoodService;

import java.util.List;
import java.util.Optional;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Adding, changing, reading and deleting a food of the food DB (web UI). */
class FoodControllerTest {

    private static final String UUID_ID = "0364061f-8065-56f9-ad04-79f36e4e062d";
    private static final String BODY = """
            {"names": ["hummus", "pasta z ciecierzycy"], "unit": "g", "portion": 100, "carbs": 14, "energy": 166}""";
    private static final List<String> NAMES = List.of("hummus", "pasta z ciecierzycy");

    private final FoodService foodService = mock(FoodService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new FoodQueryController(null, null, null, null, null, foodService)).build();

    private static FoodItem hummus() {
        FoodItem item = new FoodItem();
        item.set_id(UUID_ID);
        item.setName("hummus");
        item.setNames(NAMES);
        item.setUnit("g");
        item.setPortion(100);
        item.setCarbs(14.0);
        item.setEnergy(166);
        return item;
    }

    @Test
    void addsFoodAndReturnsItWithItsId() throws Exception {
        when(foodService.add(NAMES, "g", 100, 14.0, 166)).thenReturn(hummus());

        mvc.perform(post("/food").contentType(MediaType.APPLICATION_JSON)
                                 .content(BODY))
           .andExpect(status().isCreated())
           .andExpect(jsonPath("$._id").value(UUID_ID))
           .andExpect(jsonPath("$.names[1]").value("pasta z ciecierzycy"))
           .andExpect(jsonPath("$.name").doesNotExist());
    }

    @Test
    void wrongValueIsBadRequestWithThePolishReason() throws Exception {
        when(foodService.add(any(), any(), any(), any(), any())).thenThrow(
                new IllegalArgumentException("Podaj nazwę posiłku"));

        mvc.perform(post("/food").contentType(MediaType.APPLICATION_JSON)
                                 .content(BODY))
           .andExpect(status().isBadRequest())
           .andExpect(content().string("Podaj nazwę posiłku"));
    }

    @Test
    void changesFood() throws Exception {
        when(foodService.update(UUID_ID, NAMES, "g", 100, 14.0, 166)).thenReturn(Optional.of(hummus()));

        mvc.perform(put("/food/" + UUID_ID).contentType(MediaType.APPLICATION_JSON)
                                           .content(BODY))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.carbs").value(14));
    }

    @Test
    void changingUnknownFoodIsNotFound() throws Exception {
        when(foodService.update(any(), any(), any(), any(), any(), any())).thenReturn(Optional.empty());

        mvc.perform(put("/food/nope").contentType(MediaType.APPLICATION_JSON)
                                     .content(BODY))
           .andExpect(status().isNotFound());
    }

    @Test
    void readsOneFood() throws Exception {
        when(foodService.get(UUID_ID)).thenReturn(Optional.of(hummus()));
        when(foodService.get("nope")).thenReturn(Optional.empty());

        mvc.perform(get("/food/" + UUID_ID))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$._id").value(UUID_ID));
        mvc.perform(get("/food/nope"))
           .andExpect(status().isNotFound());
    }

    @Test
    void servesTheNumberOfMealsWithTheFood() throws Exception {
        when(foodService.mealCount(UUID_ID)).thenReturn(42L);

        mvc.perform(get("/food/" + UUID_ID + "/meals/count"))
           .andExpect(status().isOk())
           .andExpect(jsonPath("$.count").value(42));
    }

    @Test
    void deletesFood() throws Exception {
        when(foodService.delete(UUID_ID)).thenReturn(true);

        mvc.perform(delete("/food/" + UUID_ID))
           .andExpect(status().isNoContent());

        verify(foodService).delete(UUID_ID);
    }

    @Test
    void deletingUnknownFoodIsNotFound() throws Exception {
        mvc.perform(delete("/food/nope"))
           .andExpect(status().isNotFound());
    }
}
