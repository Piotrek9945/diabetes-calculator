# Wellbeing check-in ("Samopoczucie") – design

Spans two repos: `diabetes-calculator` (storage, API, reports) and `diabetes-calculator-web` (the tile).

## Intent and why
The owner wants the AI reports (weekly and monthly) to give better advice by knowing how he felt, not only what the
CGM, pump and watch measured. The monthly report already has a "Samopoczucie" area that is always "brak danych"
(`HealthAnalyzer`, "planowany kafelek"), and `docs/raporty.md` plans a `get_notes(period)` tool for it. The data
must be numeric and comparable week to week, so the AI can put it next to glucose, sleep and activity.

Research basis:
- Daily EMA studies in T1D with CGM (FEEL-T1D, MyDay) show two-way, within-person links between glucose and
  mood/stress/energy – the value is in comparing a person's good and bad periods, not in absolute scores.
- ADA Standards recommend routine diabetes distress screening in T1D. T1-DDS/T1-DDAS show that distress comes
  from specific sources (powerlessness, management, hypoglycaemia, eating, doctors, family/friends, negative social
  perception, technology) and a total score misses much of it.
- WHO-5 is a short, validated general wellbeing index (5 items, 0-5, ×4 = 0-100; < 50 poor wellbeing,
  ≤ 28 likely depression – a reason to see a doctor, not a diagnosis).

## Goals, non-goals, anti-goals
- Goal: once a week, in 1-2 minutes, the owner rates the past week; both reports use it.
- Goal: day-level signal without daily input: "which days were worse" ticked in the weekly form.
- Non-goal: daily logging (the owner explicitly does not want it).
- Non-goal: a Nightscout note (explicitly rejected).
- Non-goal: reminders (HA/mail) in this change; can come later.
- Anti-goal: the app or the AI diagnosing depression. A low WHO-5 leads to a gentle "porozmawiaj z lekarzem /
  psychologiem", never a label.
- Anti-goal: a form so long it gets abandoned. Everything except WHO-5 and the four sliders is optional.

## Approaches
- **A. New table + endpoint in diabetes-calculator + "Samopoczucie" tile in the web app (chosen by the owner).**
  Numeric, per week, readable by both reports and their tools.
- B. Nightscout note: rejected – free text only, no trends or comparisons.
- C. Reuse "Pytania z raportu": rejected – AI generates different questions every week, answers are not comparable.

## The questionnaire (one per calendar week, Monday-Sunday)
1. **WHO-5**, recall "w ostatnim tygodniu" (adapted from 2 weeks to match the report; noted to the AI). Standard
   Polish wording of the 5 items, answers 0 "nigdy" … 5 "cały czas". Required. Score = sum × 4 (0-100).
2. **Sliders 0-10** (required, default unset so a value is a real answer): `stress` (stres ogólny),
   `energy` (energia), `sleepQuality` (jakość snu w Twojej ocenie), `diabetesBurden` (jak bardzo cukrzyca
   ciążyła).
3. **Distress sources** (optional multi-select, T1-DDAS domains): `HYPO` strach przed niedocukrzeniem,
   `POWERLESS` poczucie bezsilności / wyczerpania cukrzycą, `MANAGEMENT` zmęczenie liczeniem i pilnowaniem,
   `EATING` jedzenie (myśli o jedzeniu, ograniczanie, poczucie winy), `TECH` sprzęt (pompa, sensor, pętla),
   `DOCTORS` lekarze / opieka, `PEOPLE` bliscy i znajomi (komentarze, brak zrozumienia).
4. **Worse days** (optional): the 7 dates of the week as toggle chips.
5. **Tags** (optional multi-select): `SICK` choroba/infekcja, `TRAVEL` podróż, `WORKLOAD` dużo pracy/terminy,
   `POOR_SLEEP` złe noce, `ALCOHOL` alkohol/impreza, `PAIN` ból, `PERSONAL` problemy osobiste, `REST`
   urlop/odpoczynek.
6. **Note** (optional, ≤ 500 chars).

Codes are plain strings (like `Supplement.kind`), labels live in the web app and in a backend map for the prompt.

## Backend (diabetes-calculator)
- Entity `WellbeingCheckin` (table created by `ddl-auto: update`): `id` UUID, `weekStart` LocalDate (Monday,
  unique), `who5` 5 ints, `stress`, `energy`, `sleepQuality`, `diabetesBurden` ints, `distressSources`,
  `worseDays`, `tags` (stored as text lists – builder's choice of mapping), `note`, `createdAt`, `updatedAt`.
  `who5Score()` derived, not stored.
- `WellbeingController` at `/wellbeing`:
  - `GET /wellbeing?weeks=12` – latest weeks, newest first, with `who5Score`.
  - `GET /wellbeing/{weekStart}` – one week or 404.
  - No backend auth: the PIN is checked in the browser only, as for the other pages.
  - `PUT /wellbeing/{weekStart}` – upsert (one entry per week; editing overwrites). Validation → 400 with a Polish
    message: weekStart must be a Monday, not in the future, not older than 12 weeks; WHO-5 items 0-5; sliders
    0-10; worse days inside that week; unknown codes rejected; note ≤ 500.
  - `DELETE /wellbeing/{weekStart}`.
- **Which week a report uses (owner's choice: flexible).** The owner may fill the form before or after the
  Sunday 18:00 report. The weekly report takes the check-in of the week containing the report date if it exists,
  else the newest check-in whose week ended at most 14 days before the report date; the tag always states the
  week's dates and, for an older week, "(poprzedni tydzień – bieżący jeszcze niewypełniony)". None → "nie
  wypełniono". The same rule covers a manual `POST /report/weekly/send` on any weekday.
- **Weekly report**: new first-message tag `<samopoczucie>` – the check-in chosen above plus the previous 3 weeks'
  scores for comparison, with code labels. The existing weekly `get_notes` tool (calculator and Nightscout notes)
  stays as it is. Check-ins are loaded into `ReportData` so `FactorAnalyzer` (shared by both reports) can use
  them. Prompt rules: interpret glucose with it (stress, illness, travel), name a distress source when it
  matches the data (e.g. HYPO + night hypos), respond to a low WHO-5 per the anti-goal, never moralise.
- **Both reports – day level**: worse days become
  - a `DailyHealthTable` metric `gorszyDzien` (1/0, null when the week has no check-in) usable in `compare_days`,
  - a `FactorAnalyzer` factor "gorszy dzień (samopoczucie)" (only days of weeks with a check-in count).
  Check-in tags `SICK`, `ALCOHOL`, `WORKLOAD` do not become day factors (they are per week, not per day).
- **Monthly report**:
  - Area "Samopoczucie" from the check-ins whose week overlaps the period: `NO_DATA` with none; `CONCERN` when
    any week has WHO-5 ≤ 28 or the mean < 50; `ATTENTION` when the mean < 60, mean stress ≥ 7 or a distress
    source ticked in at least half of the weeks; else `GOOD`. Headline e.g. "WHO-5 śr. 64 (4 tyg.), stres 5/10".
    Fewer than 2 weeks → at most `ATTENTION` and "(orientacyjnie)".
  - Tool `get_wellbeing(weeks)` (replaces the planned `get_notes`): all fields of up to 26 weeks.
  - Remove the "jeszcze nie zbierane" data note and prompt line; add the thresholds and the WHO-5 recall caveat to
    the prompt's area rules.
- Docs: arc42 §3/§5/§8 (wellbeing area, factor, metric), `docs/raporty.md` (inputs, tool, remove the gap).

## Web (diabetes-calculator-web)
- Menu button "Samopoczucie 🙂" → `/calc/wellbeing`, page `Wellbeing.jsx` + logic in `wellbeing.js` with tests
  (score, validation, week helpers), same MUI style as `Supplements.jsx`.
- Week selector (‹ ›) defaulting to the current week Friday-Sunday and to the previous week Monday-Thursday
  (so a late check-in is one tap away); loads the existing entry for editing. Header shows the
  dates, e.g. "Tydzień 1–7 grudnia".
- Sections as above; WHO-5 as five rows of 0-5 buttons; sliders unset until touched; "Zapisz" disabled until
  WHO-5 and sliders are filled. PIN before writing, like the other pages.
- After saving: WHO-5 score with a neutral line; at ≤ 28 an extra gentle line suggesting a talk with a doctor or
  psychologist.
- History below: last 12 weeks – week, WHO-5, stress, energy, sleep, burden – tap a row to edit it.

## Left to the builder
List storage mapping, DTO shapes, component split, exact Polish WHO-5 wording (use the official Polish version),
how many weeks the weekly `<samopoczucie>` compares (3 proposed), test layout.
