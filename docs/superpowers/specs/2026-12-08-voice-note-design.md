# Voice note to Nightscout – design

## Intent
Say "Dodaj notatkę <treść>" to Home Assistant; the text appears as a Note treatment on the Nightscout chart,
routed through diabetes-calculator like "Dodaj posiłek" (`POST /food/query`).

## Goals / non-goals
- Goal: one voice sentence → one Nightscout `Note` treatment, HA speaks a Polish confirmation or failure.
- Non-goal: saving to PostgreSQL profile notes (`POST /profile`), which stay a separate web-UI feature.
- Anti-goal: a failed Nightscout write that HA reports as success.

## Approaches
1. **New `POST /note` endpoint calling the existing `NightscoutWriteClient.addNote()`** (chosen): reuses the
   tested Nightscout write; same shape as the meal voice flow.
2. Reuse `POST /profile`: rejected, it only writes to PostgreSQL.
3. HA posts straight to Nightscout: rejected, the user wants it through diabetes-calculator (one token, one place).

## Design
- `POST /note`, body: plain text. Trim; drop one trailing "." (voice transcription adds it).
- Blank → 200 with "Pusta notatka, nic nie dodano." (HA speaks the body, like `/food/query`).
- Success → 200 "Dodano notatkę: <text>". Nightscout rejection (`IllegalStateException`) → 200 with
  "Nie udało się dodać notatki: <reason>", logged as error. 200 throughout so HA always speaks the reply
  (consistent with `/food/query`).
- New `NoteController` calling `NightscoutWriteClient` directly (no service layer: no logic besides cleanup).
- HA: custom sentence `Dodaj notatkę {content}`, `rest_command` POST text/plain, `intent_script` speaking the response.
  YAML is delivered to the user (HA config is not in this repo).
- Docs: arc42 §3 (Nightscout writes notes; HA calls `/note`), §5/§6 as applicable.
