# Voice note to Nightscout Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** `POST /note` (plain-text body) adds a Nightscout `Note` treatment and returns a Polish sentence for Home Assistant to speak.

**Architecture:** A new `NoteController` cleans the text and calls the existing `NightscoutWriteClient.addNote(String)`
(throws `IllegalStateException` when Nightscout rejects). Always HTTP 200 with a spoken reply, like `/food/query`.
Home Assistant YAML is handed to the user, not committed (HA config is not in this repo).

**Tech Stack:** Java 17, Spring Boot 3.3, JUnit 5, Mockito, MockMvc standalone.

**Spec:** `docs/superpowers/specs/2026-12-08-voice-note-design.md`

## Global Constraints

- User-facing replies in Polish; identifiers in English.
- Replies (exact): success `Dodano notatkę: <text>`; blank `Pusta notatka, nic nie dodano.`; Nightscout failure `Nie udało się dodać notatki: <exception message>`.
- Do not touch `POST /profile` (PostgreSQL profile notes).
- Never put tokens or webhook URLs in docs or commits.

## Review Focus

- Polish diacritics in the body (`Zjadłem żółty ser`) must reach Nightscout intact when sent as `text/plain; charset=UTF-8` — test in Task 1.
- Voice transcription adds a trailing `.` and surrounding spaces — stripped once (`" Ból głowy. "` → `Ból głowy`) — test in Task 1.
- Text that is only `.` or whitespace counts as blank; Nightscout must not be called — test in Task 1.
- Missing body (HA sends nothing) → blank reply, not a 400 — test in Task 1.
- Nightscout rejection must not be reported as success — test in Task 1.

---

### Task 1: `POST /note` endpoint

**Files:**
- Create: `src/main/java/pl/diabetes/calculator/controller/NoteController.java`
- Test: `src/test/java/pl/diabetes/calculator/controller/NoteControllerTest.java`
- Modify: `docs/arc42/03-context-and-scope.md` (Nightscout row: "Write carb treatments" → "Write carb and note treatments"; Home Assistant row: add "Voice commands call `POST /food/query` and `POST /note`")
- Modify: `docs/arc42/06-runtime-view.md` (new block after "Undo": **Add note (`POST /note`)** — clean text, post `Note` treatment, reply spoken by HA; failures return 200 with the error sentence)

**Interfaces:**
- Consumes: `NightscoutWriteClient.addNote(String notes)` (existing; throws `IllegalStateException`).
- Produces: `NoteController(NightscoutWriteClient)`, `@PostMapping("/note") ResponseEntity<String> addNote(@RequestBody(required = false) String note)`.

- [ ] **Step 1: Write the failing tests** — MockMvc standalone with `mock(NightscoutWriteClient.class)`, requests use `contentType("text/plain;charset=UTF-8")` and `.characterEncoding("UTF-8")`:
  - `addsNoteToNightscout`: body `Zjadłem żółty ser` → 200, body `Dodano notatkę: Zjadłem żółty ser`, `verify(client).addNote("Zjadłem żółty ser")`.
  - `stripsSpacesAndOneTrailingDot`: body `" Ból głowy. "` → `verify(client).addNote("Ból głowy")`.
  - `blankNoteIsNotSent`: bodies `"   "` and `"."` → 200, `Pusta notatka, nic nie dodano.`, `verifyNoInteractions(client)`.
  - `missingBodyIsBlank`: no body → 200, `Pusta notatka, nic nie dodano.`.
  - `nightscoutFailureIsSpoken`: `doThrow(new IllegalStateException("Nie udało się dodać notatki w Nightscout: 401"))` → 200, body `Nie udało się dodać notatki: Nie udało się dodać notatki w Nightscout: 401`.
  - Read response text via `andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8)` so diacritics compare correctly.

- [ ] **Step 2: Run** `./gradlew test --tests "*NoteControllerTest"` — expected: compilation FAIL (`NoteController` missing).

- [ ] **Step 3: Implement `NoteController`** — `@RestController`, `@RequiredArgsConstructor`, `@Slf4j`; responses with `produces = "text/plain;charset=UTF-8"`. Clean = trim, remove one trailing `.`, trim again. Log the note at info; log the failure at error.

- [ ] **Step 4: Run** `./gradlew test` — expected: all PASS.

- [ ] **Step 5: Update the two arc42 files** as listed under Files.

- [ ] **Step 6: Commit** — `git add` the controller, test, and docs; message `Voice note: POST /note adds a Nightscout note`.

### Task 2: Home Assistant configuration (handed to the user, not committed)

- [ ] **Step 1:** Ask the user how "Dodaj posiłek" is wired (custom sentence file + `intent_script` + `rest_command`, or an automation with a `conversation` trigger) and write the note equivalent in the same style: sentence `Dodaj notatkę {content}` (wildcard slot), `rest_command` POST to `<calculator base URL>/note` with `content_type: "text/plain; charset=UTF-8"` and `payload: "{{ content }}"`, speech = response text.
- [ ] **Step 2:** After the user OKs deploy, run `script/build_and_deploy.cmd`, then one live test sentence by the user.
