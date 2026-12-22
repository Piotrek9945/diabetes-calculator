# Watch sync status Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Show, in the phone app's "Statystyki" → "Inne" tab, per source (phone, Home Assistant) the last sync time and the last day with hourly steps.

**Architecture:** `wearable_daily` gets three nullable columns recording who wrote what and when; a new `GET /wearable-daily/status` aggregates them; Home Assistant additionally fills missing hourly steps into phone-written hours; the mobile app renders the status as a card in a new last tab.

**Tech Stack:** Java 17, Spring Boot 3.3, JPA (`ddl-auto: update`), JUnit/MockMvc; Kotlin, Compose Material3, kotlinx.serialization.

**Spec:** `docs/superpowers/specs/2026-12-21-watch-sync-status-design.md`

## Global Constraints

- UI texts Polish, in the mobile app's `ui/Texts.kt`; code identifiers English.
- Repos: backend `diabetes-calculator` (Tasks 1-3), `diabetes-calculator-mobile` (Task 4). Commit per task in its own repo; never repeat secrets.
- Columns nullable (schema via `ddl-auto: update`); "no data" is never 0.
- Stale threshold: sync older than 2 days, or no hourly steps within the last 2 days, is a warning.
- "Hourly steps" = a day's hours have `steps` values and `!ActivityByHour.flatSteps(row)`.

## Review Focus

- Empty table / no rows at all: status returns both sources with null fields, no exception (Task 2 test).
- Old rows (no new columns set): phone source inferred from `activeMinutes`, last phone sync falls back to max `updated_at` (Task 2 test).
- Phone hours with heart rate only and HA steps available: steps are filled, heart rate untouched (Task 3 test).
- Flat (evenly spread) steps do not count as hourly steps (Task 2 test).
- Status request fails (backend down): "Inne" tab shows an error card with retry, other tabs unaffected (Task 4 test).

---

### Task 1: Record source and sync time on write

**Files:**
- Modify: `src/main/java/pl/diabetes/calculator/model/entity/WearableDaily.java`
- Modify: `src/main/java/pl/diabetes/calculator/controller/WearableDailyController.java` (`save`)
- Modify: `src/main/java/pl/diabetes/calculator/service/HomeAssistantWearableSync.java` (`sync`, `fill`)
- Test: `src/test/java/pl/diabetes/calculator/controller/WearableDailyControllerTest.java`, `src/test/java/pl/diabetes/calculator/service/HomeAssistantWearableSyncTest.java`

**Interfaces:**
- Produces: `WearableDaily` fields `Instant phoneSyncedAt`, `Instant homeAssistantSyncedAt`, `String hoursSource` (values `"PHONE"`, `"HOME_ASSISTANT"`).

- [ ] **Step 1: Failing tests.** Controller: after `POST` with hours, the saved row has `phoneSyncedAt != null` and `hoursSource == "PHONE"`; a POST without hours leaves an earlier `hoursSource` unchanged. HA: `sync` on an empty row filling hours sets `homeAssistantSyncedAt != null` and `hoursSource == "HOME_ASSISTANT"`; a `sync` that fills nothing still sets `homeAssistantSyncedAt` on an existing row but not `updatedAt`.
- [ ] **Step 2:** Run `gradlew.bat test --tests "*WearableDailyControllerTest" --tests "*HomeAssistantWearableSyncTest"`; expect FAIL (missing fields).
- [ ] **Step 3:** Add the three fields to the entity; in `save` set `phoneSyncedAt = Instant.now()` for every processed day and `hoursSource = "PHONE"` when hours are written; in `HomeAssistantWearableSync.sync` set `homeAssistantSyncedAt = Instant.now()` and save even when nothing was filled (only if the row already exists or something was filled), and `fill` sets `hoursSource = "HOME_ASSISTANT"` when it writes hours.
- [ ] **Step 4:** Rerun the same command; expect PASS.
- [ ] **Step 5:** Commit `git add -A && git commit -m "Record sync source and time on wearable_daily"`.

### Task 2: Status endpoint

**Files:**
- Create: `src/main/java/pl/diabetes/calculator/service/WearableStatusService.java`
- Modify: `src/main/java/pl/diabetes/calculator/controller/WearableDailyController.java`
- Test: `src/test/java/pl/diabetes/calculator/service/WearableStatusServiceTest.java`, `WearableDailyControllerTest.java`

**Interfaces:**
- Consumes: Task 1 fields; `ActivityByHour.flatSteps(WearableDaily)`, `WearableHour.parse(String)`.
- Produces: `record WearableSourceStatus(String source, Instant lastSync, LocalDate lastHourlyStepsDate)`; `WearableStatusService.status(List<WearableDaily> rows): List<WearableSourceStatus>` returning exactly two entries in order `"PHONE"`, `"HOME_ASSISTANT"`; `GET /wearable-daily/status` returns that list (reads the last 60 days via `findAllByDateBetweenOrderByDateAsc`).

- [ ] **Step 1: Failing tests** (service, plain JUnit): (a) empty list → both entries with null `lastSync` and null `lastHourlyStepsDate`; (b) row with `hoursSource="HOME_ASSISTANT"` and non-flat steps → HA `lastHourlyStepsDate` is its date, phone's is not; (c) old row (`hoursSource == null`) with an hour having `activeMinutes` → counted as PHONE and phone `lastSync` falls back to its `updatedAt`; (d) 12+ hours with identical steps → not counted; (e) `lastSync` is the max of the relevant column over rows. Controller test: `GET /wearable-daily/status` → 200 with two array items.
- [ ] **Step 2:** Run `gradlew.bat test --tests "*WearableStatusServiceTest" --tests "*WearableDailyControllerTest"`; expect FAIL.
- [ ] **Step 3:** Implement per the signatures; source of a row's hours = `hoursSource`, else `"PHONE"` if any hour has `activeMinutes`, else null. Phone `lastSync` = max(`phoneSyncedAt`) else max(`updatedAt`) over rows with `hoursSource`/legacy phone data (fallback only when no row has `phoneSyncedAt`).
- [ ] **Step 4:** Rerun; expect PASS.
- [ ] **Step 5:** Commit `"Add GET /wearable-daily/status"`.

### Task 3: Home Assistant fills missing hourly steps

**Files:**
- Modify: `src/main/java/pl/diabetes/calculator/service/HomeAssistantWearableSync.java` (`fill`)
- Test: `HomeAssistantWearableSyncTest.java`

**Interfaces:** Consumes `WearableHour(int hour, Integer steps, Integer hrAvg, Integer hrMin, Integer hrMax, Integer activeMinutes)`, `WearableHour.parse/toJson`.

- [ ] **Step 1: Failing tests:** row hours `[{hour:8,hrAvg:70}]` (heart rate only, `hoursSource="PHONE"`) and HA day hours `[{hour:8,steps:300,hrAvg:99}]` → after `fill`, hour 8 has `steps=300` and `hrAvg=70`, `filled` contains `"hours.steps"`, `hoursSource` stays `"PHONE"`. Row hours that already have steps are not changed. HA hour absent in the row is not added when the row has any steps.
- [ ] **Step 2:** Run `gradlew.bat test --tests "*HomeAssistantWearableSyncTest"`; expect FAIL.
- [ ] **Step 3:** In `fill`, when the row's parsed hours are non-empty and none has `steps`, merge HA `steps` per matching hour (add HA-only hours with steps too), keep the row's other fields.
- [ ] **Step 4:** Rerun full `gradlew.bat test`; expect PASS.
- [ ] **Step 5:** Commit `"Home Assistant fills missing hourly steps"`; push, run `script/build_and_deploy.cmd`, then check `GET http://mini-pc.tailad259a.ts.net:8080/diabetes-calculator/wearable-daily/status` returns two entries.

### Task 4: "Inne" tab in the mobile app (repo `diabetes-calculator-mobile`)

**Files:**
- Modify: `app/src/main/kotlin/pl/diabetes/mobile/feature/stats/StatisticsApi.kt`, `StatisticsViewModel.kt`, `StatisticsScreen.kt`, `ui/Texts.kt`
- Test: the existing statistics view model test (fake `StatisticsApi` in `app/src/test/kotlin/pl/diabetes/mobile/feature/stats/`), plus a formatter test

**Interfaces:**
- Consumes: `GET /wearable-daily/status` → `[{source, lastSync (ISO instant or null), lastHourlyStepsDate (YYYY-MM-DD or null)}]`.
- Produces: `@Serializable data class WearableSourceStatus(val source: String = "", val lastSync: String? = null, val lastHourlyStepsDate: String? = null)`; `StatisticsApi.wearableStatus(): ApiResult<List<WearableSourceStatus>>`; `StatisticsState.watch: Load<List<WearableSourceStatus>>`; `StatisticsViewModel.loadWatch()` (called from init and `refresh`); `StatisticsFormat.watchLine(s: WearableSourceStatus, now: Instant): String` ("Telefon: ostatnia synchronizacja dziś 09:25, kroki godzinowe do 21.12", "brak" when null) and `StatisticsFormat.watchStale(s, now): Boolean` (sync older than 2 days or hourly steps older than 2 days / null).

- [ ] **Step 1: Failing tests:** `watchLine` for today/yesterday/older/null values; `watchStale` true for 3-day-old sync, for null steps date, false for fresh; view model: `loadWatch` success fills `state.watch`, failure gives `Load.Failed` and leaves `state.init` untouched.
- [ ] **Step 2:** Run `gradlew.bat testDebugUnitTest --tests "*Statistics*"`; expect FAIL.
- [ ] **Step 3:** Implement the API call in `HttpStatisticsApi`, state and view model, `StatsTab.OTHER("Inne", Icons.Filled.Info)` as the last entry, `otherTab` rendering one `ItemCard` "Dane z zegarka" with a row per source (source names "Telefon", "Home Assistant"); stale rows use `CarbsOrange` and, in a warning line, the causes "tryb deweloperski Samsung Health wyłączony, aplikacja uśpiona" with a button starting `HealthDataActivity`. Texts in `Texts.kt`.
- [ ] **Step 4:** Rerun the tests; expect PASS; run full `gradlew.bat testDebugUnitTest`.
- [ ] **Step 5:** Update `CLAUDE.md` (Statistics section) and commit `"Statystyki: zakładka Inne ze statusem danych z zegarka"`; push; if `adb devices` lists the phone (`R5CTA2NQQJK`), install the app and report.
