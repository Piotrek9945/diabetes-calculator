package pl.diabetes.calculator.injection;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.exception.ExceptionHandlerAdvice;

import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class InjectionSiteControllerTest {

    private final InjectionSiteService service = mock(InjectionSiteService.class);
    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(new InjectionSiteController(service, mock(InjectionStatisticService.class),
                                                                          mock(InjectionEventService.class),
                                                                          mock(BlockedIndexService.class)))
                             .setControllerAdvice(new ExceptionHandlerAdvice())
                             .build();
    }

    @Test
    void homeAssistantPathsWork() throws Exception {
        when(service.determineLocation(Area.LEFT_BELLY)).thenReturn(Optional.of(5));

        mvc.perform(get("/injection-site/LEFT_BELLY")).andExpect(status().isOk()).andExpect(jsonPath("$.index").value(5));
        // the old application's root, with and without the slash the proxy may add
        mvc.perform(patch("/injection-site")).andExpect(status().isCreated());
        mvc.perform(patch("/injection-site/")).andExpect(status().isCreated());
    }

    @Test
    void failuresAreNotReportedAsSuccess() throws Exception {
        when(service.getCurrentProblems()).thenThrow(new IllegalStateException("no database"));

        mvc.perform(get("/injection-site/current-problems")).andExpect(status().isInternalServerError());
        mvc.perform(get("/injection-site/history/LEFT_BELLY/abc/problems")).andExpect(status().isBadRequest());
        mvc.perform(get("/injection-site/NOWHERE")).andExpect(status().isBadRequest());
        verify(service).getCurrentProblems();
    }
}
