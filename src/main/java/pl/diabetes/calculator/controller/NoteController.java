package pl.diabetes.calculator.controller;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pl.diabetes.calculator.client.NightscoutWriteClient;

/**
 * Voice note ("Dodaj notatkę …" in Home Assistant): the plain-text body becomes a Nightscout "Note" treatment.
 * Always 200 with a Polish sentence, which Home Assistant speaks back, like {@code POST /food/query}.
 */
@RestController
@RequiredArgsConstructor
@Slf4j
public class NoteController {

    static final String BLANK_NOTE = "Pusta notatka, nic nie dodano.";

    private final NightscoutWriteClient nightscoutWriteClient;

    @PostMapping(value = "/note", produces = "text/plain;charset=UTF-8")
    public ResponseEntity<String> addNote(@RequestBody(required = false) String note) {
        String text = clean(note);
        if (text.isEmpty()) {
            return ResponseEntity.ok(BLANK_NOTE);
        }
        log.info("Incoming note: '{}'", text);
        try {
            nightscoutWriteClient.addNote(text);
        } catch (IllegalStateException e) {
            log.error(e.getMessage());
            return ResponseEntity.ok("Nie udało się dodać notatki: " + e.getMessage());
        }
        return ResponseEntity.ok("Dodano notatkę: " + text);
    }

    /** Voice transcription adds surrounding spaces and a trailing dot. */
    private static String clean(String note) {
        if (note == null) {
            return "";
        }
        String text = note.trim();
        if (text.endsWith(".")) {
            text = text.substring(0, text.length() - 1).trim();
        }
        return text;
    }
}
