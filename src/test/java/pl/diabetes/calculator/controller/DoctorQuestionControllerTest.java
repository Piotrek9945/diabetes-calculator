package pl.diabetes.calculator.controller;

import org.junit.jupiter.api.Test;
import pl.diabetes.calculator.model.entity.DoctorQuestion;
import pl.diabetes.calculator.repository.DoctorQuestionRepository;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class DoctorQuestionControllerTest {

    private final DoctorQuestionRepository repository = mock(DoctorQuestionRepository.class);
    private final DoctorQuestionController controller = new DoctorQuestionController(repository);

    DoctorQuestionControllerTest() {
        when(repository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void addTrimsAndSaves() {
        var response = controller.add(new DoctorQuestionController.QuestionRequest("  Czy zmienić bazę?  "));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(200);
        assertThat(((DoctorQuestionController.QuestionResponse) response.getBody()).question()).isEqualTo(
                "Czy zmienić bazę?");
    }

    @Test
    void addRejectsBlankAndTooLong() {
        assertThat(controller.add(new DoctorQuestionController.QuestionRequest("  ")).getStatusCode()
                                                                                       .value()).isEqualTo(400);
        assertThat(controller.add(null)
                             .getStatusCode()
                             .value()).isEqualTo(400);
        var tooLong = new DoctorQuestionController.QuestionRequest("x".repeat(2001));
        assertThat(controller.add(tooLong)
                             .getStatusCode()
                             .value()).isEqualTo(400);
        verify(repository, never()).save(any());
    }

    @Test
    void updateChangesTextAndMarksUpdated() {
        UUID id = UUID.randomUUID();
        DoctorQuestion existing = new DoctorQuestion();
        existing.setId(id);
        existing.setQuestion("stare");
        when(repository.findById(id)).thenReturn(Optional.of(existing));

        var response = controller.update(id, new DoctorQuestionController.QuestionRequest("nowe"));

        assertThat(response.getStatusCode()
                           .value()).isEqualTo(200);
        assertThat(existing.getQuestion()).isEqualTo("nowe");
        assertThat(existing.getUpdatedAt()).isNotNull();
    }

    @Test
    void updateAndDeleteOfUnknownIdAre404() {
        UUID id = UUID.randomUUID();
        when(repository.findById(id)).thenReturn(Optional.empty());
        when(repository.existsById(id)).thenReturn(false);

        assertThat(controller.update(id, new DoctorQuestionController.QuestionRequest("x"))
                             .getStatusCode()
                             .value()).isEqualTo(404);
        assertThat(controller.delete(id)
                             .getStatusCode()
                             .value()).isEqualTo(404);
    }

    @Test
    void deleteRemoves() {
        UUID id = UUID.randomUUID();
        when(repository.existsById(id)).thenReturn(true);

        assertThat(controller.delete(id)
                             .getStatusCode()
                             .value()).isEqualTo(204);
        verify(repository).deleteById(id);
    }
}
