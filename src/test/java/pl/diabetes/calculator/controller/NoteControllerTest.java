package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import pl.diabetes.calculator.client.NightscoutWriteClient;

import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class NoteControllerTest {

    private final NightscoutWriteClient client = mock(NightscoutWriteClient.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new NoteController(client)).build();

    @Test
    void addsNoteToNightscout() throws Exception {
        assertThat(send("Zjadłem żółty ser")).isEqualTo("Dodano notatkę: Zjadłem żółty ser");
        verify(client).addNote("Zjadłem żółty ser");
    }

    @Test
    void stripsSpacesAndOneTrailingDot() throws Exception {
        send(" Ból głowy. ");
        verify(client).addNote("Ból głowy");
    }

    @Test
    void blankNoteIsNotSent() throws Exception {
        assertThat(send("   ")).isEqualTo("Pusta notatka, nic nie dodano.");
        assertThat(send(".")).isEqualTo("Pusta notatka, nic nie dodano.");
        verifyNoInteractions(client);
    }

    @Test
    void missingBodyIsBlank() throws Exception {
        assertThat(body(post("/note"))).isEqualTo("Pusta notatka, nic nie dodano.");
        verifyNoInteractions(client);
    }

    @Test
    void nightscoutFailureIsSpoken() throws Exception {
        doThrow(new IllegalStateException("Nie udało się dodać notatki w Nightscout: 401"))
                .when(client).addNote("Test");

        assertThat(send("Test"))
                .isEqualTo("Nie udało się dodać notatki: Nie udało się dodać notatki w Nightscout: 401");
    }

    private String send(String note) throws Exception {
        return body(post("/note").contentType("text/plain;charset=UTF-8")
                                 .content(note.getBytes(StandardCharsets.UTF_8)));
    }

    private String body(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request)
                  .andExpect(status().isOk())
                  .andReturn()
                  .getResponse()
                  .getContentAsString(StandardCharsets.UTF_8);
    }
}
