package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.photo.capture.PhotoCaptureRecorder;
import pl.diabetes.calculator.repository.UnexpectedQueryRepository;
import pl.diabetes.calculator.service.MealService;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MealControllerTest {

    private final MealService mealService = mock(MealService.class);
    private final PhotoCaptureRecorder recorder = mock(PhotoCaptureRecorder.class);
    private final pl.diabetes.calculator.service.SnackSignalService snackSignals =
            mock(pl.diabetes.calculator.service.SnackSignalService.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
            new MealController(mealService, mock(pl.diabetes.calculator.service.MealEditService.class), snackSignals,
                                   mock(UnexpectedQueryRepository.class), recorder)).build();

    @Test
    void snackSignalPassesGramsAndKind() throws Exception {
        when(snackSignals.add(10, 2)).thenReturn("✅ Dodano posiłek");

        mvc.perform(post("/meal/snack-signal").param("grams", "10").param("gi", "2"))
           .andExpect(status().isOk());

        verify(snackSignals).add(10, 2);
    }

    @Test
    void customMealPassesFatAndProtein() throws Exception {
        when(mealService.addCustomMeal("soczewica", 34, 211, 8, 15)).thenReturn("added");

        mvc.perform(post("/meal/custom").param("name", "soczewica").param("carbs", "34").param("energy", "211")
                                        .param("fat", "8").param("protein", "15"))
           .andExpect(status().isOk())
           .andExpect(content().string("added"));
    }

    @Test
    void fatAndProteinAreOptional() throws Exception {
        mvc.perform(post("/meal/custom").param("carbs", "20").param("energy", "150")).andExpect(status().isOk());

        verify(mealService).addCustomMeal(null, 20, 150, null, null);
    }

    @Test
    void estimateRequestIdLinksTheMealToItsPhotoEstimate() throws Exception {
        when(mealService.addCustomMeal("zupa", 20, 150, null, null)).thenReturn("added");

        mvc.perform(post("/meal/custom").param("name", "zupa").param("carbs", "20").param("energy", "150")
                                        .param("estimateRequestId", "abc-1"))
           .andExpect(status().isOk());

        verify(recorder).recordConfirmed("abc-1", "zupa", 20, 150, null, null);
    }
}
