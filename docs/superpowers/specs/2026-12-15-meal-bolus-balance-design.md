# Meal bolus as a balance (no "since the last manual bolus") – design

Date: 15.12.2026. Status: approach A and reminder rule (a) chosen by the user; awaiting approval of the document.

## Why

Since 10.12.2026 the meal bolus, the reminders and their helpers took 40+ commits, most of them patches for one
assumption: *the dose is for the meals added after the last manual bolus*. That assumption needs an order of events, so
it needs the pre-bolus window (pump clock skew, AD-18), the bolus "reach" (budget of a bolus in the window, the
`proposedDose` kept per food), a separate SMB term, age weights of older foods (AD-19), recent foods kept in memory
3 h and restored after a restart, a check that the food's carbs entry is still in Nightscout, and two notifiers with
different thresholds. Every new case (bolus 20 s before the food, smaller bolus than carbs/ICR, raised portion after a
bolus) needed one more rule.

It also has a real error: the meal term counts the unbolused carbs and the IOB term subtracts only `IOB − COB/IC`.
When AAPS already has those carbs in COB, IOB is not subtracted at all, so the carbs count twice. 14.12.2026 20:49
(63.5 g, COB 62 g, IOB 5.8 U): the dose before the glucose rule was 8.9 U; a consistent balance gives ~3 U.

Plain AAPS COB (wizard with the COB box) is not an option: COB is inflated here by min_5m_carbimpact and eCarbs
(13.12.2026 evening COB 98-105 g with glucose 80-100; `COB/IC − IOB` would have proposed ~13 U for a cookie).

The user chose the balance approach, as AAPS does: the dose now from the full state, whatever the order of events.

## Goals

- One formula for the dose now, independent of when boluses were given relative to foods:
  `dose = carb need × fraction × activity + correction + trend − IOB`, then the existing safety rules and cap.
- Carb need from the carbs entries in Nightscout (the source of truth: includes carbs entered in AAPS, deletions and
  edits), decaying with the same insulin curve as IOB, so a meal bolused with its dose nets to ~0 at any time.
- IOB = bolus IOB computed here from the boluses and SMB in Nightscout (same curve) + basal IOB from the newest loop
  run. A bolus given a second ago counts at once; no wait for the next loop upload.
- One reminder instead of two.
- The list "meals since the last manual bolus" stays in the replies and the reminder, **for information only**: it
  never changes the dose.
- Less code: remove what only served the old assumption.

## Non-goals

- No change to eCarbs (WBT planner, factors, meal timer): they are the loop's job and stay out of the carb need.
- No change to the glucose safety rules, the correction/trend terms (24 h average ISF, AD-19 part 1), the activity
  factor, the fractions per meal window, the photo flow, the reply style.
- No use of AAPS COB or `insulinReq` for the dose.

## Anti-goals

- A dose that can be larger than before for the same situation without a visible reason in the calculation line.
- Counting glucose tablets / hypo treatments as carbs that need insulin.
- Any dependence on the order of a bolus and a food within seconds (the pump clock).

## The formula

At time `now`, with the insulin curve of the active Profile Switch (`icfg`: `insulinPeakTime`, `insulinEndTime`;
today Fiasp, peak 55 min, DIA 7 h; fallback peak 55 min, DIA 7 h when no switch is found):

- `remaining(age)`: the oref exponential IOB curve (as AAPS `InsulinOrefBasePlugin`: fraction of a unit still on
  board `age` after delivery, 1 at 0, 0 at DIA).
- **Carb need** = Σ over carbs entries of the last DIA: `carbs / IC × remaining(now − date)`.
  - Counted: valid treatments with `carbs > 0` and duration 0, except hypo treatments. *(Design call.)* An entry is a
    hypo treatment when any of these holds: `eventType` is `Carb Correction` (AAPS carbs-only entries; in the data of
    8-15.12.2026 these are the glucose-tablet button, 3 g, and a few 5-7 g entries); the notes match
    `meal-bolus-reminder.ignored-food-names`; or a CGM reading below 80 mg/dl lies from 30 min before to 10 min after
    the entry (the report's rule, `MealImpactAnalyzer.isHypoTreatment`, reused).
  - Not counted: eCarbs (duration > 0).
  - IC: the profile in effect now (as today). Carbs entered just now by the request itself are in Nightscout already
    (the add writes them first); if the write failed, the request's foods are added to the need with age 0.
- **Bolus IOB** = Σ over valid treatments of the last DIA with `insulin > 0` (manual boluses and SMB):
  `insulin × remaining(now − date)`.
- **Basal IOB** = `basaliob` of the newest loop run not older than `maxLoopAgeMinutes`, **not below 0** *(design
  call: a negative basal IOB means the loop withheld insulin because glucose was low or falling; adding it back would
  raise the dose right then; today's `max(0, …)` never raised it either)*; 0 and "brak: pętla" without a loop run.
- `dose = need × fraction(window) × activity + correction + trend − iobWeight × (bolus IOB + basal IOB)`,
  then safety (0 below 80 or predicted < 70, × 0.7 below 100 and falling) and the cap.
- **Cap**: `need × capFactor` (1.3) instead of `carbs / ICR × capFactor`; 0 need → the dose is only a correction,
  as today when there are no carbs (keep today's rule for that case: see "Left to the builder").

Check against 14.12.2026 20:39 (37 g at age 3 min, IC 5.6, bolus 1.3 U at age ~3 min, earlier IOB 5.2): need 6.6 ×
0.9 = 5.9, correction 2.4, trend −1.8, IOB 6.5 → 0 → no reminder. The calculation line shows each term.

## When Nightscout cannot be read *(design call)*

The carb need and the bolus IOB both come from one treatments read. If it fails:
- the reply's dose is computed from the request's own foods only (age 0) and the loop's **total** IOB of the newest run
  (it includes the boluses up to that run), named `brak: zabiegi` in the calculation line; without a loop run either,
  no `Podaj` at all (only the list with WW and WBT) - never the full carbs dose with no IOB;
- the reminder skips that check and logs it; the next check tries again.

A missing IC (no profile) gives no dose, as a missing input cannot be filled with today's `carbs / ICR` without IOB.

## What the user sees

- **Add reply**: as today (header, added foods with WW/WBT, `Podaj: X IU`, the calculation line). Below it, when there
  are older foods since the last manual bolus, the informational block `Od ostatniego bolusa: …` (food names with
  their WW and time). No "bolus już podany" special text: a covered meal simply gives a dose below `min-dose`, which
  hides `Podaj` as today.
- **Calculation line**: `🧪 Sposób obliczenia: 2.9 IU = węglowodany 11.1 × 90% + korekta 0.8 − trend 2.1 − IOB 5.8`
  (terms as today; "węglowodany" is the remaining carb need in U, with "z N g" when older carbs are counted partly).
- **`GET /meal`** (watch "Wyświetl podany posiłek"): the informational list + the dose now when ≥ `min-dose`.
- **One reminder** (`⏰ Przypomnienie o podaniu insuliny`; rule chosen by the user 15.12.2026): after every added
  meal that is not ignored, one check `delay` (3 min) after the newest meal; sent when the dose now ≥ `min-dose`
  (0.5 IU). At 3 min the post-meal rise has hardly started, so after a proper bolus the balance is ~0 and nothing is
  sent; no top-up nudges later. Only when that check is blocked by a glucose safety rule (dose 0 for low or falling
  glucose) it repeats every `due-check-interval` (5 min) until 60 min after the newest meal and is sent once when the
  dose reaches `min-dose`. A dose below `min-dose` for any other reason (IOB covers it) ends the checks. A new meal
  restarts them. Text: the dose, the informational list, the calculation line.

## What goes away

- `UnbolusedMeals` (pre-bolus window and reach, `keepThoseStillInNightscout`), `SingleFoodQueryResult.proposedDose`,
  `MealBolusService.countedCarbs`/`carbWeight` (AD-19 age weights), the SMB term and `BolusContextService.smbSince`,
  `InsulinDueNotifier` (merged into `MealBolusReminder`), the free-IOB rule `max(0, IOB − COB/IC)`.
- Config: `meal-bolus-reminder.prebolus-window`, `due-min-dose`, `due-min-delay` (`due-check-interval` stays for the repeats); `meal-bolus.carb-*`.
- AD-18 and the age-weight part of AD-19 are superseded by a new AD-20 (this design).
- `MealCache.recentFoods` and `RecentMealsRestorer` stay only if something else still needs them (edits, undo);
  the dose and the reminder no longer read them.

## Data and logging

`meal_bolus` keeps one row per proposal; new columns `carb_need` (U), `bolus_iob`, `basal_iob`; `counted_carbs`,
`smb_part`, `cob` stop being filled (columns stay). `BolusCalibrationAnalyzer` keeps tuning the fractions; it stops
tuning `iob-weight` (the balance needs 1.0) and compares only rows from the change date on.

## Approaches considered

- **A. Balance like AAPS, own curve for carbs and bolus IOB (chosen).** Order-free, one formula, fixes the double
  count, removes most special cases. Cost: the meal list is informational only; needs the insulin curve.
- **B. Keep "since the last bolus", fix the double count, merge the notifiers.** Smaller, but every ordering case
  (pump clock, partial boluses, raised portions) stays.
- **C. AAPS COB and IOB from devicestatus.** Rejected: COB inflated here (98-105 g for snacks), and the newest loop
  run lags a fresh bolus or meal by up to 5-15 min.

## Double entries

A meal logged in the calculator and again in the AAPS wizard's carbs field would count twice. In 8-15.12.2026 there
was one AAPS `Meal Bolus` with carbs against 108 calculator entries, so no dedupe rule now *(design call)*; the
calculation line shows the carb need, so a doubled entry is visible.

## Known trade-off

A meal bolused late (e.g. 2 h after eating) still has `remaining(2 h)` of its carb need, while the glucose has risen
and the correction counts that rise too: the dose can be larger than the "true" need. The cap and the safety rules
bound it; AAPS's wizard has the same property. The weekly report should show such cases (late bolus) so it can be
tuned later if needed.

## Left to the builder

- The curve implementation (port of the oref exponential formula; tests against AAPS values for peak 55, DIA 7 h).
- Nightscout reads: one treatments read for the last DIA (carbs, boluses, SMB), reused by the informational list.
- The no-carbs case of the cap (today `carbs / ICR × cap` = 0 caps a pure correction at 0 when there are no carbs).
- Exact Polish wording of the informational block, keeping the one reply style (§8.2 docs) and the HA ` | ` joining.
- Docs: §8.2, runtime view "Meals since the last bolus" and "Missing-bolus reminder", AD-20, application.yml comment
  `meal-bolus` in the report's AAPS settings block.
