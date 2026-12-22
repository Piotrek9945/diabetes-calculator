# Meal Bolus as a Balance – Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Replace "dose for the meals since the last manual bolus" with an order-free balance
`need × fraction × activity + correction + trend − (bolus IOB + basal IOB)`, one reminder, informational meal list.

**Architecture:** A pure `InsulinCurve` (oref exponential) and a pure `InsulinBalance.of(...)` compute the carb need and
the bolus IOB from Nightscout treatments; `BolusContextService` reads them once into `BolusContext`;
`BolusCalculator` uses only the context. `UnbolusedMeals`, `InsulinDueNotifier`, the SMB term and the age weights go.

**Tech Stack:** Java 17, Spring Boot 3.3, JUnit 5, AssertJ, Mockito, Gradle wrapper.

**Spec:** `docs/superpowers/specs/2026-12-15-meal-bolus-balance-design.md`

## Global Constraints

- Default curve: peak 55 min, DIA 7 h (420 min); from the active Profile Switch `icfg`/`profileJson.iCfg`
  (`insulinPeakTime`, `insulinEndTime` in ms) when present.
- Carb need counts valid treatments with `carbs > 0`, duration 0, except hypo treatments: `eventType` `Carb Correction`,
  notes matching `meal-bolus-reminder.ignored-food-names`, or a CGM reading < 80 from 30 min before to 10 min after.
- Basal IOB = loop `basaliob`, never below 0. Bolus IOB = all valid `insulin > 0` treatments (manual + SMB) on the curve.
- Treatments read failed: meal part from the request's own foods only, IOB = loop total IOB; no loop either → no dose.
  Missing IC → no dose. Never the full carbs dose without IOB.
- Reminder: one check 3 min after the newest meal, ≥ `min-dose` 0.5 → send; repeats every 5 min until 60 min after the
  newest meal only while a glucose rule zeroes the dose (or the read failed); any other result ends it.
- List "Lista posiłków od ostatniego bolusa" stays, informational: recent foods added later than the last manual bolus
  + 2 min (pump clock tolerance), plus the request's own foods; never used for the dose.
- User-facing text Polish, identifiers English; docs are the source of truth (update §8.2, runtime view, AD-20).

## Review Focus

- A bolus given seconds before the food (pump clock) → dose ~0, no reminder (`MealBolusReminderTest`).
- Glucose tablets / `Carb Correction` right after a hypo → not in the need (`InsulinBalanceTest`).
- Nightscout treatments read fails → no full carbs dose without IOB (`BolusCalculatorTest`).
- Carbs entry written by the request but Nightscout write failed (`nightscoutCarbId == null`) → still counted, age 0.
- Negative basal IOB never raises the dose (`BolusCalculatorTest`).

---

### Task 1: InsulinCurve and InsulinBalance (pure)

**Files:** Create `src/main/java/pl/diabetes/calculator/bolus/InsulinCurve.java`,
`src/main/java/pl/diabetes/calculator/bolus/InsulinBalance.java`; Test `src/test/java/.../bolus/InsulinCurveTest.java`,
`InsulinBalanceTest.java`.

**Interfaces – Produces:**
- `record InsulinCurve(double peakMinutes, double diaMinutes)`; `static InsulinCurve DEFAULT` (55, 420);
  `double remaining(double minutes)` (1 at ≤0, 0 at ≥ DIA); `static InsulinCurve of(Treatment profileSwitch)` (DEFAULT
  when no `icfg`).
- `record InsulinBalance(double carbNeed /*U*/, double carbs /*g counted, weighted by remaining*/, double bolusIob,
  Instant lastManualBolus)`;
  `static InsulinBalance of(List<Treatment> treatments, List<GlucoseEntry> glucose, double carbRatio, InsulinCurve curve,
  List<String> ignoredFoodNames, Instant now)`; `static boolean isHypoTreatment(Treatment t, List<GlucoseEntry> g,
  List<String> ignored)`.

- [ ] Tests: `remaining(0)=1`, `remaining(420)=0`, `remaining(55)` ≈ AAPS value for Fiasp 55/7h (0.82 ± 0.02),
  monotonic. Balance: 37 g at age 3 min + 1.3 U bolus at age 3.3 min, IC 5.6 → need ≈ 6.6, bolusIob ≈ 1.3;
  `Carb Correction` 3 g ignored; notes "tabletka z glukozą" ignored; carbs with BG 70 10 min before ignored;
  duration > 0 ignored; invalid ignored; SMB counts in bolusIob; lastManualBolus = newest non-SMB bolus.
- [ ] Run, see them fail; implement (oref: `tau = tp(1−tp/td)/(1−2tp/td)`, `a = 2tau/td`,
  `S = 1/(1−a+(1+a)e^{−td/tau})`, `iob = 1 − S(1−a)((t²/(tau·td(1−a)) − t/tau − 1)e^{−t/tau} + 1)`); run, pass; commit.

### Task 2: Context and calculator on the balance

**Files:** Modify `BolusContext`, `BolusContextService`, `BolusCalculator`, `BolusProposal`, `MealBolusProperties`,
`MealBolusService`, `model/entity/MealBolus`; tests `BolusCalculatorTest`, `BolusContextServiceTest`, `MealBolusServiceTest`.

**Interfaces – Produces:**
- `BolusContext` gains `Double carbNeed, Double needCarbs, Double bolusIob, Double basalIob, Double loopIob,
  Instant lastManualBolus` (null = unknown; `missing` gets "zabiegi" when the treatments read failed).
- `BolusContextService.load(Instant now, List<SingleFoodQueryResult> justAdded)`: one treatments read
  (now − DIA … now+60 s), entries read for the same span; foods of `justAdded` with `nightscoutCarbId == null` add
  `carbs/IC` (age 0) to the need.
- `BolusCalculator.propose(BolusContext c, MealBolusProperties p, String window, double fallbackCarbs)` → `BolusProposal`
  or null (no IC; or read failed and no loop). `fallbackCarbs` = request's carbs, used only when `carbNeed == null`.
  Cap = `need × capFactor`. IOB term = `iobWeight × (bolusIob + max(0, basalIob))`, or loop total IOB when read failed.
- `BolusProposal`: drop `smbPart`, `countedCarbs`; `fullMealDose` = carb need (U), `carbs` = g behind it.
  Line: `= węglowodany X × 90% …`, input `węglowodany N g` when older carbs count partly, `brak: zabiegi`.
- `MealBolusService.propose(List<SingleFoodQueryResult> justAdded)` / `proposeAndLog(...)`; delete `countedCarbs`,
  `weight`, SMB; `MealBolus` gains `carbNeed`, `bolusIob`, `basalIob`.
- Delete `MealBolusProperties.carbFullMinutes/carbHalfMinutes/carbHalfFactor/carbWeight`, `BolusContextService.smbSince`.

- [ ] Rewrite calculator tests for the new inputs (keep: fractions, trend cap, safety rules, activity, average ISF,
  cap); new: 14.12 20:39 case → 0; negative basal IOB → same dose as 0; read failed + loop IOB 5 → meal of request
  only minus 5; read failed + no loop → null; no IC → null.
- [ ] Run fail → implement → pass → commit.

### Task 3: Replies, list, one reminder

**Files:** Modify `MealService`, `MealMessage`, `MealCache`, `MealBolusReminder`, `MealBolusReminderProperties`,
`application.yml`; Delete `UnbolusedMeals`, `InsulinDueNotifier` (+ tests), `SingleFoodQueryResult.proposedDose`;
tests `MealServiceTest`, `MealBolusReminderTest`, `MealMessageTest` if present.

**Interfaces – Produces:**
- `MealCache.recentSince(Instant after)` → foods added after `after` (null = all recent, last 2 h), ignored names removed
  by the caller.
- `MealMessage.render(String header, String dose, String extendedLine, List<SingleFoodQueryResult> list,
  BolusProposal proposal)` (no `covered`); empty list → "Brak posiłków od ostatniego bolusa".
- `MealBolusReminder`: `onMealAdded` schedules `check` at `delay`; `check` re-schedules itself every
  `due-check-interval` until `due-until` (PT60M) after the newest meal only on glucose rule / read failure.
- Properties: remove `prebolusWindow`, `dueMinDose`, `dueMinDelay`; add `dueUntil` (PT60M). Remove `DUE_HEADER`.

- [ ] Tests: add reply lists request foods + foods since last bolus (bolus 20 s before the food → food still listed
  because it is the request's), dose from the balance; reminder: bolus 20 s before → no notification; no bolus → sent
  with the list; glucose rule → rescheduled, later sent once; IOB covers → no reschedule; new meal restarts; tablets
  start nothing; read failure → rescheduled.
- [ ] Run fail → implement → pass → full suite → commit.

### Task 4: Calibration, docs, deploy

**Files:** `report/metrics/BolusCalibrationAnalyzer` (no `iob-weight` suggestion; signal "nie dotyczy – bilans IOB od
15.12.2026"), docs §8.2, `06-runtime-view.md` (both reminder sections and "Meals since the last bolus"), `09` AD-20
(supersedes AD-18 and AD-19 age weights), `04-solution-strategy.md`, `application.yml` report text `meal-bolus`.

- [ ] Update, full suite green, commit, push, deploy, check `health-record` and `GET /meal` live.
