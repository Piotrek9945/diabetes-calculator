# Wellbeing check-in ("Samopoczucie") Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** A weekly wellbeing questionnaire in the web app, stored by diabetes-calculator and used by the weekly and
monthly AI reports.

**Architecture:** New JPA entity + REST controller in diabetes-calculator. Check-ins are loaded into `ReportData`
(shared by both reports) and feed a weekly-prompt tag, a day factor/metric ("gorszy dzień") and the monthly
"Samopoczucie" area + tool. A new MUI page in diabetes-calculator-web reads and writes `/wellbeing`.

**Tech Stack:** Java 17, Spring Boot 3.3 (Hibernate 6.5, PostgreSQL, `ddl-auto: update`), JUnit 5 + AssertJ +
Mockito; React 19, MUI, `node --test`.

**Spec:** `docs/superpowers/specs/2026-12-08-wellbeing-design.md`

## Global Constraints

- One check-in per calendar week; `weekStart` is a Monday (Europe/Warsaw, `ReportProperties.zoneId()`).
- WHO-5 items 0-5 (5 items, all required), score = sum × 4 (0-100). Sliders `stress`, `energy`, `sleepQuality`,
  `diabetesBurden` 0-10, all required.
- Distress codes: `HYPO, POWERLESS, MANAGEMENT, EATING, TECH, DOCTORS, PEOPLE`. Tag codes: `SICK, TRAVEL,
  WORKLOAD, POOR_SLEEP, ALCOHOL, PAIN, PERSONAL, REST`. Plain strings, unknown codes → 400.
- Note ≤ 500 chars. Editable weeks: not in the future, not older than 12 weeks.
- User-facing text Polish, identifiers English. No Nightscout write. No diagnosis wording; WHO-5 ≤ 28 → gentle
  "porozmawiaj z lekarzem lub psychologiem".
- Commit in each repo on `master`, push, deploy after tests (workspace CLAUDE.md). No paid AI calls in tests
  (`Live*Test` stay skipped).

## Review Focus

1. Editing an existing week must overwrite, not add a second row (unique `weekStart`) – Task 1 test
   `putTwiceUpdatesSameWeek`.
2. Monday morning: the form must open the previous week, Friday-Sunday the current one – Task 6 test
   `defaultWeek`.
3. A weekly report run on a non-Sunday (manual send) or before the check-in exists must pick the right fallback
   week and say which week it is – Task 3 test `weeklySectionFallsBackToLastWeek`.
4. Worse days in a week without CGM data, or days of weeks with no check-in, must not count as "not worse" –
   Task 2 tests `noCheckinWeekHasNoFeature`.
5. A partially filled form (one WHO-5 item or a slider missing) must not save – Task 1 `rejectsBadInput`, Task 6
   `buildRequest` error.

---

### Task 1: Entity, repository, controller (backend)

**Files:**
- Create: `src/main/java/pl/diabetes/calculator/model/entity/WellbeingCheckin.java`
- Create: `src/main/java/pl/diabetes/calculator/repository/WellbeingCheckinRepository.java`
- Create: `src/main/java/pl/diabetes/calculator/report/health/WellbeingCodes.java`
- Create: `src/main/java/pl/diabetes/calculator/controller/WellbeingController.java`
- Test: `src/test/java/pl/diabetes/calculator/controller/WellbeingControllerTest.java`

**Interfaces:**
- Produces: `WellbeingCheckin` (`@Entity @Table @Data`, unique constraint on `weekStart`): `UUID id`,
  `LocalDate weekStart`, `Integer[] who5` (Postgres `integer[]`), `Integer stress, energy, sleepQuality,
  diabetesBurden`, `List<String> distressSources`, `List<String> tags` (`@JdbcTypeCode(SqlTypes.ARRAY)`),
  `List<LocalDate> worseDays` (same), `String note`, `Instant createdAt`, `Instant updatedAt`;
  `int who5Score()` (`@JsonIgnore`-free derived getter is fine; sum × 4); `LocalDate weekEnd()` = weekStart+6.
- Produces: `WellbeingCheckinRepository extends JpaRepository<WellbeingCheckin, UUID>`:
  `Optional<WellbeingCheckin> findByWeekStart(LocalDate)`,
  `List<WellbeingCheckin> findAllByWeekStartBetweenOrderByWeekStartDesc(LocalDate from, LocalDate to)`.
- Produces: `WellbeingCodes.DISTRESS` and `WellbeingCodes.TAGS` – `Map<String,String>` (LinkedHashMap, code →
  Polish label from the spec, e.g. `HYPO` → "strach przed niedocukrzeniem"); `static List<String> labels(List<String>
  codes, Map<String,String> map)`.
- Produces: `WellbeingController` `/wellbeing`: records `CheckinRequest(List<Integer> who5, Integer stress,
  Integer energy, Integer sleepQuality, Integer diabetesBurden, List<String> distressSources, List<String> tags,
  List<LocalDate> worseDays, String note)` and `CheckinResponse(String weekStart, String weekEnd, List<Integer> who5,
  int who5Score, Integer stress, Integer energy, Integer sleepQuality, Integer diabetesBurden,
  List<String> distressSources, List<String> tags, List<String> worseDays, String note)`;
  `static String validate(LocalDate weekStart, CheckinRequest r, LocalDate today)` (null = OK, else Polish message);
  `GET ?weeks=12` (1-52, newest first), `GET /{weekStart}` (404 when none), `PUT /{weekStart}` (200 with response,
  400 with `{"error": msg}` like `SupplementController`), `DELETE /{weekStart}` (204/404). Constructor
  `(WellbeingCheckinRepository repository, ReportProperties properties)`; "today" from `properties.zoneId()`.

- [ ] **Step 1: Write failing tests** in `WellbeingControllerTest` (mocked repository, like `SupplementControllerTest`):
  - `putCreatesCheckin`: PUT 2026-11-30 with who5 `[3,4,2,5,1]`, sliders 5/6/7/4, sources `[HYPO]`,
    worseDays `[2026-12-02]`, note " zmęczony " → 200, `who5Score` 60, note "zmęczony", repository saved once.
  - `putTwiceUpdatesSameWeek`: `findByWeekStart` returns an existing entity → saved entity has the same `id`,
    `createdAt` kept, `updatedAt` set.
  - `rejectsBadInput` (`validate`, today 2026-12-08): weekStart Tuesday; weekStart 2026-12-14 (future);
    2026-09-07 (> 12 weeks); who5 with 4 items; who5 item 6; stress null; energy 11; source `"FOO"`; tag `"BAR"`;
    worse day 2026-12-07 for week 2026-11-30; note of 501 chars → each non-null. Valid request → null.
  - `listsNewestFirst`: GET weeks=12 asks the repository for `[today-12 weeks Monday, current Monday]`.
- [ ] **Step 2: Run** `./gradlew test --tests "*WellbeingControllerTest"` – expect compilation failure.
- [ ] **Step 3: Implement** the entity, repository, codes and controller. Trim note (blank → null); dedupe codes and
  dates; sort worse days.
- [ ] **Step 4: Run** the test – PASS.
- [ ] **Step 5: Commit** `Wellbeing check-in: entity and /wellbeing endpoint`.

### Task 2: Check-ins in ReportData, day factor and daily metric

**Files:**
- Modify: `src/main/java/pl/diabetes/calculator/report/data/ReportData.java` (new last component
  `List<WellbeingCheckin> wellbeing`)
- Modify: `src/main/java/pl/diabetes/calculator/report/data/ReportDataLoader.java` (load check-ins with
  `weekStart` from `endDate - 26 weeks` to `endDate`; constructor gets `WellbeingCheckinRepository`)
- Modify: `src/main/java/pl/diabetes/calculator/report/metrics/FactorAnalyzer.java` (`days()`)
- Modify: `src/main/java/pl/diabetes/calculator/report/health/DailyHealthTable.java` (`METRICS`, `rows()`)
- Modify: `src/test/java/pl/diabetes/calculator/report/ReportFixture.java` (field `wellbeing`, default empty)
- Create: `src/main/java/pl/diabetes/calculator/report/health/WellbeingDays.java`
- Test: `src/test/java/pl/diabetes/calculator/report/metrics/AnalyzersTest.java`,
  `src/test/java/pl/diabetes/calculator/report/health/DailyHealthTableTest.java`

**Interfaces:**
- Consumes: `WellbeingCheckin` (Task 1).
- Produces: `ReportData.wellbeing()`; `WellbeingDays.worseDay(List<WellbeingCheckin> checkins, LocalDate day)` →
  `Boolean` (null when no check-in covers the day, else whether the day is in `worseDays`).
- Produces: factor key `"gorszyDzien"` with values `"tak"`/`"nie"` (label "gorszy dzień (samopoczucie)" wherever
  factor names are described, incl. `get_factor_effects` tool descriptions in `ReportTools` and
  `HealthReportTools`); `DailyHealthTable.METRICS` entry `"gorszyDzien"` → "gorszy dzień wg tygodniowej ankiety
  samopoczucia (1 tak, 0 nie; brak = tydzień niewypełniony)".

- [ ] **Step 1: Write failing tests:** `worseDayFactor` – fixture with a check-in for a week whose 2 days are worse →
  those days have `gorszyDzien=tak`, the other 5 `nie`; `noCheckinWeekHasNoFeature` – days outside covered weeks
  have no `gorszyDzien` key; `DailyHealthTableTest.worseDayMetric` – row values 1/0/absent the same way.
- [ ] **Step 2: Run** `./gradlew test --tests "*AnalyzersTest" --tests "*DailyHealthTableTest"` – FAIL.
- [ ] **Step 3: Implement**; update every `new ReportData(` (loader, fixture) and the loader's log line.
- [ ] **Step 4: Run** full `./gradlew test` – PASS.
- [ ] **Step 5: Commit** `Reports: worse days from the wellbeing check-in as day factor and metric`.

### Task 3: Weekly report `<samopoczucie>`

**Files:**
- Create: `src/main/java/pl/diabetes/calculator/report/WellbeingSection.java`
- Modify: `src/main/java/pl/diabetes/calculator/report/WeeklyReportService.java` (`firstMessage` gets a third
  parameter `List<WellbeingCheckin> wellbeing`; caller passes `built.data().wellbeing()`)
- Modify: `src/main/java/pl/diabetes/calculator/report/agent/ReportPrompt.java` (`SYSTEM` rules)
- Test: `src/test/java/pl/diabetes/calculator/report/WellbeingSectionTest.java`, `WeeklyReportServiceTest.java`

**Interfaces:**
- Produces: `WellbeingSection.chosen(List<WellbeingCheckin> all, LocalDate reportDate)` →
  `Optional<WellbeingCheckin>`: the check-in whose week contains `reportDate`, else the newest with
  `weekEnd >= reportDate - 14 days` and `weekStart < reportDate`'s Monday.
- Produces: `WellbeingSection.weekly(List<WellbeingCheckin> all, LocalDate reportDate)` → `Map<String,Object>`:
  `tydzien` ("2026-11-30 – 2026-12-06"), `uwaga` ("poprzedni tydzień – bieżący jeszcze niewypełniony" when not
  the report's week), `who5` (score), `who5Pytania` (5 items), `stres`, `energia`, `jakoscSnu`,
  `obciazenieCukrzyca`, `zrodlaStresuCukrzycowego` (labels), `wydarzenia` (labels), `gorszeDni` (dates with
  weekday), `notatka`, `poprzednie` (up to 3 earlier check-ins: `tydzien`, `who5`, `stres`, `energia`,
  `jakoscSnu`, `obciazenieCukrzyca`). With no check-in: `{"status": "nie wypełniono"}`.
- Prompt rules (Polish, in `SYSTEM`): `<samopoczucie>` is the owner's weekly self-rating; WHO-5 recall is one
  week (adapted, original two); use it to interpret glucose (stress, illness, travel); tie a distress source to data
  when it matches (e.g. HYPO with night hypos); check worse days with `get_factor_effects`/day data; WHO-5 ≤ 28 or
  a drop ≥ 10 points vs previous weeks → one gentle sentence suggesting a talk with a doctor or psychologist, no
  diagnosis, no moralising; "nie wypełniono" → at most one sentence.

- [ ] **Step 1: Write failing tests** (`WellbeingSectionTest`): `weeklySectionUsesReportWeek` (report date Sunday
  2026-12-06, check-in for 2026-11-30 → `tydzien` "2026-11-30 – 2026-12-06", no `uwaga`);
  `weeklySectionFallsBackToLastWeek` (report date Wednesday 2026-12-09, check-ins 11-30 and 11-23 → 11-30 with
  `uwaga`, `poprzednie` has 11-23); `olderThanTwoWeeksIsNotUsed` (only 11-09 for report 12-06 → "nie wypełniono").
  `WeeklyReportServiceTest`: first message contains `<samopoczucie>`.
- [ ] **Step 2: Run** `./gradlew test --tests "*WellbeingSectionTest" --tests "*WeeklyReportServiceTest"` – FAIL.
- [ ] **Step 3: Implement**; update existing `firstMessage` test calls with `List.of()`.
- [ ] **Step 4: Run** `./gradlew test` – PASS.
- [ ] **Step 5: Commit** `Weekly report: wellbeing check-in in the prompt`.

### Task 4: Monthly report area, tool and prompt

**Files:**
- Create: `src/main/java/pl/diabetes/calculator/report/health/WellbeingAnalyzer.java`
- Modify: `HealthSummary.java` (component `WellbeingAnalyzer.Wellbeing wellbeing` after `checks`),
  `HealthAnalyzer.java` (scorecard area, remove the "jeszcze nie zbierane" note), `HealthReportTools.java`
  (`get_wellbeing`), `HealthReportPrompt.java` (replace lines 123-125 with the rules; add thresholds)
- Test: `src/test/java/pl/diabetes/calculator/report/health/HealthAnalyzersTest.java`,
  `MonthlyHealthReportServiceTest.java`

**Interfaces:**
- Consumes: `data.report().wellbeing()` (Task 2), `WellbeingCodes` (Task 1).
- Produces: `WellbeingAnalyzer.analyze(HealthData)` → `record Wellbeing(AreaStatus status, int weeks,
  Integer who5Mean, Integer who5Min, Double stressMean, Double energyMean, Double sleepQualityMean,
  Double burdenMean, List<String> frequentSources, boolean indicative)` over check-ins whose week overlaps
  `period.from()..period.to()`. Status: no weeks → `NO_DATA`; any WHO-5 ≤ 28 or mean < 50 → `CONCERN`; mean < 60,
  stress mean ≥ 7 or a source in ≥ half the weeks → `ATTENTION`; else `GOOD`; `weeks < 2` caps at `ATTENTION`
  and sets `indicative`. `frequentSources` = labels of sources in ≥ half the weeks.
- Scorecard headline: `"WHO-5 śr. %d (%d tyg.), stres %.0f/10"` + `" (orientacyjnie)"`; `NO_DATA` → "ankieta
  niewypełniona".
- Tool `get_wellbeing` – input `weeks` (enum 4, 12, 26) → all fields of those check-ins (labels, not codes),
  newest first.

- [ ] **Step 1: Write failing tests:** `wellbeingStatus` table: [] → NO_DATA; [80,70] → GOOD; [55,60] mean 57 →
  ATTENTION; [80,24] → CONCERN; [40] → ATTENTION + indicative; [80,80] with HYPO both weeks → ATTENTION and
  `frequentSources` ["strach przed niedocukrzeniem"]. `MonthlyHealthReportServiceTest`: summary JSON contains the
  "Samopoczucie" area with status from the check-ins; data notes no longer mention "jeszcze nie zbierane".
- [ ] **Step 2: Run** `./gradlew test --tests "*HealthAnalyzersTest" --tests "*MonthlyHealthReportServiceTest"` – FAIL.
- [ ] **Step 3: Implement.** Check that `HealthAnalysisSchemaTest` and the tool count notes (`docs/raporty.md` says
  "8 tools") are updated.
- [ ] **Step 4: Run** `./gradlew test` – PASS.
- [ ] **Step 5: Commit** `Monthly report: Samopoczucie area and get_wellbeing tool`.

### Task 5: Backend docs, push, deploy

**Files:** `docs/arc42/03-context-and-scope.md`, `05-building-block-view.md`, `08-crosscutting-concepts.md`
(wellbeing area rule replacing "always no data", factor list, metric, tool list), `docs/raporty.md` (inputs table,
memory table, `get_wellbeing` instead of the planned `get_notes`, remove the gap item 1).

- [ ] **Step 1:** Update the docs; `./gradlew test` – PASS.
- [ ] **Step 2: Commit** `Docs: wellbeing check-in`, `git push`.
- [ ] **Step 3: Deploy** `script\build_and_deploy.cmd`; verify
  `GET http://mini-pc.tailad259a.ts.net:8080/diabetes-calculator/wellbeing?weeks=12` → `200 []`, and
  `/report/weekly/preview` still 200. Check the table exists via psql (`\d wellbeing_checkin`).

### Task 6: Web page "Samopoczucie" (diabetes-calculator-web)

**Files:**
- Create: `src/wellbeing.js`, `src/wellbeing.test.js`, `src/hooks/Wellbeing.js`, `src/Wellbeing.jsx`
- Modify: `src/Menu.jsx` (button "Samopoczucie 🙂" after "Suplementy"), `src/App.jsx` (route
  `/calc/wellbeing`), `package.json` (`test` script lists `src/wellbeing.test.js`)

**Interfaces:**
- Consumes: `/diabetes-calculator/wellbeing` (Task 1 shapes).
- Produces (`wellbeing.js`): `WHO5_QUESTIONS` (official Polish WHO-5 items, "W ostatnim tygodniu…"),
  `WHO5_ANSWERS` (0 "nigdy" … 5 "cały czas"), `SLIDERS` ([{key, label}] for the 4 sliders), `DISTRESS`, `TAGS`
  ([{code, label}] matching the backend), `mondayOf(date: string) → string`, `defaultWeek(now: Date) → string`
  (Mon-Thu → previous Monday, Fri-Sun → current Monday), `weekDays(weekStart) → [{date, label}]` (e.g. "pon 30.11"),
  `formatWeek(weekStart) → "7–13 grudnia"` / "28 grudnia – 3 stycznia", `who5Score(items) → number|null`,
  `emptyForm()`, `formFromCheckin(c)`, `buildRequest(form) → {request, error}`,
  `who5Message(score) → string` (≤ 28: gentle doctor/psychologist line; else neutral).
- Hooks (`hooks/Wellbeing.js`): `useWellbeingList(weeks)` (via `useJsonList`), `useWellbeingActions()` →
  `{save(weekStart, request), remove(weekStart), loading, error, clearError}` like `useSupplementActions`.

- [ ] **Step 1: Write failing tests** (`wellbeing.test.js`): `defaultWeek` – Mon 2026-12-07 08:00 → "2026-11-30",
  Thu 2026-12-10 → "2026-11-30", Fri 2026-12-11 → "2026-12-07", Sun 2026-12-13 23:00 → "2026-12-07";
  `formatWeek("2026-11-30")` → "30 listopada – 6 grudnia", `formatWeek("2026-12-07")` → "7–13 grudnia",
  `formatWeek("2026-12-28")` → "28 grudnia – 3 stycznia"; `who5Score([3,4,2,5,1])`
  = 60, with a null item → null; `buildRequest` – missing WHO-5 item → error "Odpowiedz na wszystkie 5 pytań",
  missing slider → error naming it, full form → request with trimmed note and blank note → null;
  `who5Message(28)` contains "lekarzem", `who5Message(60)` does not.
- [ ] **Step 2: Run** `npm test` – FAIL.
- [ ] **Step 3: Implement** `wellbeing.js`, then the hooks and `Wellbeing.jsx`: week header with ‹ › (no future
  weeks, max 12 back), loads the week's entry from the list; WHO-5 as five rows of 0-5 toggle buttons; four MUI
  `Slider`s shown as "–" until touched; chips for sources, worse days (from `weekDays`) and tags; note field;
  "Zapisz" disabled while `buildRequest` returns an error; after save show score + `who5Message`; history table
  (week, WHO-5, stres, energia, sen, cukrzyca), tap a row to open that week; delete with `ConfirmDialog`. The PIN is
  app-wide (`PinGate`), nothing extra.
- [ ] **Step 4: Run** `npm test` and `npm run lint` and `npm run build` – PASS.
- [ ] **Step 5: Commit** `Samopoczucie: weekly wellbeing check-in page`, push.
- [ ] **Step 6: Deploy** with `script\copy_to_be_deployed.cmd`; check the deployed page loads
  (`http://mini-pc.tailad259a.ts.net:8080/...` as the other web pages) and a GET of `/wellbeing` from it works.
