package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.model.entity.DoctorQuestion;
import pl.diabetes.calculator.repository.DoctorQuestionRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** "Pytania do lekarza": plain notes to take to the doctor, added, listed (newest first), edited and deleted. */
@RestController
@RequestMapping("/doctor-question")
@RequiredArgsConstructor
@Slf4j
public class DoctorQuestionController {

    static final int MAX_QUESTION = 2000;

    private final DoctorQuestionRepository repository;

    public record QuestionRequest(String question) {
    }

    public record QuestionResponse(UUID id, String question, Instant createdAt, Instant updatedAt) {
        static QuestionResponse of(DoctorQuestion q) {
            return new QuestionResponse(q.getId(), q.getQuestion(), q.getCreatedAt(), q.getUpdatedAt());
        }
    }

    @GetMapping
    public List<QuestionResponse> list() {
        return repository.findAllByOrderByCreatedAtDesc()
                         .stream()
                         .map(QuestionResponse::of)
                         .toList();
    }

    @PostMapping
    public ResponseEntity<?> add(@RequestBody(required = false) QuestionRequest request) {
        String error = validate(request);
        if (error != null) {
            return ResponseEntity.badRequest()
                                 .body(error);
        }
        DoctorQuestion q = new DoctorQuestion();
        q.setQuestion(request.question()
                             .trim());
        return ResponseEntity.ok(QuestionResponse.of(repository.save(q)));
    }

    @PutMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable UUID id, @RequestBody(required = false) QuestionRequest request) {
        String error = validate(request);
        if (error != null) {
            return ResponseEntity.badRequest()
                                 .body(error);
        }
        return repository.findById(id)
                         .<ResponseEntity<?>>map(q -> {
                             q.setQuestion(request.question()
                                                  .trim());
                             q.setUpdatedAt(Instant.now());
                             return ResponseEntity.ok(QuestionResponse.of(repository.save(q)));
                         })
                         .orElse(ResponseEntity.notFound()
                                               .build());
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        if (!repository.existsById(id)) {
            return ResponseEntity.notFound()
                                 .build();
        }
        repository.deleteById(id);
        return ResponseEntity.noContent()
                             .build();
    }

    /** @return null when valid, else a Polish message */
    static String validate(QuestionRequest request) {
        if (request == null || request.question() == null || request.question()
                                                                    .isBlank()) {
            return "Pytanie nie może być puste";
        }
        if (request.question()
                   .trim()
                   .length() > MAX_QUESTION) {
            return "Pytanie może mieć najwyżej " + MAX_QUESTION + " znaków";
        }
        return null;
    }
}
