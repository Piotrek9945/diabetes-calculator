# Snack signal Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** One tap on a watch tile (🌾 5 / 10 / 20 g) plus swipe and tick logs an approximate carbs entry through the backend; the weekly report summarises the signals.

**Architecture:** Backend endpoint `POST /meal/snack-signal` builds the name and reuses `MealService.addCustomMeal`, guarded by a 30 g / 60 min sum limit counted from `meal_history`. `MealBolusReminder` skips signal-only submissions. A new `SnackSignalAnalyzer` adds a section to the weekly report. The watch gets a protolayout tile and a `SnackActivity` (page 1 kind, page 2 tick, then result with undo).

**Tech Stack:** Spring Boot 3.3 / Java 17 / JUnit 5 (backend); Kotlin, Compose for Wear OS M3, `androidx.wear.tiles:tiles:1.6.2`, `androidx.wear.protolayout:protolayout:1.4.2` (watch).

**Spec:** `docs/superpowers/specs/2026-12-21-snack-signal-design.md`

## Global Constraints

- Name prefix, exact: `przekąska (sygnał z zegarka)`; name `przekąska (sygnał z zegarka): 10 g, IG 2 płatki z mlekiem – ilość szacowana`, without kind `przekąska (sygnał z zegarka): 10 g – ilość szacowana`. Kinds: 1 `pieczywo`, 2 `płatki z mlekiem`, 3 `pizza`.
- Limit: grams 1–30; valid signals of the last 60 min + this one ≤ 30 g, else `❌ Odrzucono: limit 30 g sygnałów w ciągu godziny. Większy posiłek wpisz w aplikacji.`
- No temp target, no change to `MealFollowUp`, signal carbs count in the dose balance.
- Watch buttons: `🌾 5 g`, `🌾 10 g`, `🌾 20 g`; nothing sent without swipe + tick.

## Review Focus

- Two quick signals (10 + 20 g) then a third 5 g within 60 min → rejected; after undoing one, accepted (test in Task 1).
- `gi` outside 1–3 or grams 0 / 31 → `❌` reply, nothing saved (Task 1).
- A submission mixing a signal and a real food still schedules the reminder (Task 2).
- Watch offline at tick → red error, retry possible, nothing duplicated (Task 4, manual).
- Report with no signals → no section, no exception (Task 3).

---

### Task 1: Backend endpoint and limit

**Files:** Create `service/SnackSignalService.java`, `config/SnackSignalProperties.java` (`snack-signal.max-grams` 30, `snack-signal.window` 60m); modify `controller/MealController.java`, `repository/MealHistoryRepository.java` (reuse `findAllByDateAfterOrderByDateDesc`), `application.yml`; test `service/SnackSignalServiceTest.java`.

**Interfaces:** Produces `SnackSignalService.PREFIX` (String), `static String name(int grams, Integer gi)`, `static boolean isSignal(String foodName)`, `String add(int grams, Integer gi)`; `POST /meal/snack-signal?grams=&gi=` → text/plain.

- [ ] Tests: `name(10, 2)` and `name(5, null)` equal the exact strings; `add(31, null)`, `add(0, null)`, `add(10, 4)` return `❌…` and never call `MealService`; with history rows of 10 g and 20 g signals at now−10 min, `add(5, null)` returns the limit message; with a 20 g row at now−61 min, `add(20, null)` calls `addCustomMeal(name(20,null), 20, null, null, null)`; non-signal rows are not counted.
- [ ] Run, see fail; implement (method `synchronized`, clock injected); run, pass; commit.

### Task 2: Reminder skips signal-only submissions

**Files:** Modify `scheduler/MealBolusReminder.java`; test its existing test class.

- [ ] Tests: a submission of only a signal food does not schedule; signal + another food schedules.
- [ ] Implement: skip when every added food is ignored or `SnackSignalService.isSignal(name)`; run all tests; commit.

### Task 3: Weekly report section

**Files:** Create `report/metrics/SnackSignalAnalyzer.java`; modify `ReportAnalysis` (new last component `SnackSignalAnalyzer.SnackSignals snackSignals`, summary key `sygnalyPrzekasek`), `ReportAnalyzer`, `ReportHtmlRenderer` (section after bolus calibration, nothing when 0 signals); test `SnackSignalAnalyzerTest.java`.

**Interfaces:** `record SnackSignals(int count, Map<Integer,Integer> bySize, int hypo4h, Double hypoPct, Integer dominatedBlocks, Double medianRatio, List<String> suggestions)`; `static SnackSignals analyze(ReportData data, List<MealOutcome> outcomes, long from, long to)` over the last 28 days.

- Signals = valid carbs treatments whose notes start with the prefix. Hypo = any glucose < 70 within 4 h after a signal. Blocks: outcomes grouped with `MealImpactAnalyzer.BLOCK_GAP`; a block is signal-dominated when signal grams ≥ 50% of its logged carbs and it has a `carbRatio`. Suggestions: from 10 signals hypo > 10% → `obniżyć gramy sygnałów o 5 g`; from 5 dominated blocks median ratio > 1.3 → `podnieść gramy o 5 g (nie powyżej 3. kwartyla zapisanych przekąsek)`, < 0.7 → `obniżyć o 5 g`; else under 5 blocks: `za mało danych`.
- [ ] Tests for count/bySize, hypo, threshold suggestions, empty data; implement; run all tests; commit. Docs: arc42 08/06/09, `raporty.md`.

### Task 4: Watch tile and confirm flow

**Files:** `gradle/libs.versions.toml`, `app/build.gradle.kts`, `AndroidManifest.xml`; create `tile/SnackTileService.kt`, `ui/snack/SnackActivity.kt`, `domain/SnackSignal.kt` (grams list `[5,10,20]`, kind labels, summary text); modify `data/CalculatorApi.kt` (`addSnackSignal(grams, gi)`, `undoLast()`), strings, `CLAUDE.md`, `docs/design.md`; test `SnackSignalTest.kt`.

- [ ] Unit tests for `SnackSignal.summary(10, 2) == "🌾 10 g, IG 2"` and labels; implement tile (three buttons launching `SnackActivity` with extra `grams`), activity (pager: page 1 kind chips, page 2 summary + tick; result: reply colour by `MealQuery.outcome`, `Cofnij` for 10 s); `./gradlew testDebugUnitTest assembleDebug`; commit.

### Task 5: Ship

- [ ] Backend `./gradlew test`, push, `script/build_and_deploy.cmd`, check `/health-record` responds; live signal (≤ 5 g) → NS entry → undo.
- [ ] Watch: `scripts/install_prod_version_on_my_wear.cmd` if on ADB, push.
