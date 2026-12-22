# Meal bolus: context-aware dose (plan)

## Context

The calculator's manual bolus is `WW grams / ICR` (§8.2): the ICR of the clock hour from the default profile of the
newest Nightscout profile document. It ignores the current glucose and its trend, insulin and carbs on board, an
active Profile Switch (e.g. 70%), activity, and this user's results. AAPS 4.0 (OpenAPS SMB, UAM, Dynamic ISF, SMB
always) covers what the bolus misses, but cannot take back what the bolus overdoes.

Data from 28.11–11.12.2026 (report meal outcomes, 86 meals; partly the 100% eCarbs period):

| Group | Meals | Hypo < 70 in 5 h | Note |
|-------|-------|------------------|------|
| all | 86 | ~40% | pre-bolus median 0 min |
| start BG < 100 | 29 | 62% | full bolus at low glucose |
| start BG 100–140 | 26 | 46% | |
| start BG > 180 | 16 | 6% | peak rise median 4 mg/dl |
| IOB at start 1–3 U | 20 | 60% | IOB not subtracted |
| lunch / late / dinner | 26 / 27 / 25 | 50% / 44% / 36% | effective/logged carbs 0.69 / 0.83 / 0.86 |
| breakfast | 8 | 37% | effective/logged 1.33 (too little) |

So the dose is too big for low-start and insulin-on-board meals and at lunch, and too small at breakfast.

## What the literature and the loop systems do

1. **Standard bolus calculator** (pumps, AAPS wizard): `carbs/ICR + (BG − target)/ISF − IOB`, with IOB subtracted
   only from the correction (never below the carb part unless the user opts in). AAPS shows the inputs (BG, trend,
   IOB, COB, temp target) and lets each be switched off.
2. **Partial bolus with a closed loop.** AAPS docs: many users bolus only part of the meal (e.g. 75%) and let
   SMB/UAM give the rest. A 25% smaller prandial bolus kept glucose similar with less insulin in closed-loop studies
   (adolescents). The loop can add insulin within minutes, but can only suspend basal against an overdose.
3. **CGM trend.** Three published methods: fixed units (Klonoff/Kerr: ±1 / ±1.5 U for one / two arrows), percentage
   (JDRF: ±10% / ±20%), and ISF-based (Trend Arrow Adjustment Tool: ±1.5/ISF … ±3/ISF, roughly the change expected
   in the next 30 min). The ISF-based one scales with sensitivity, so it suits this app. AAPS's wizard similarly
   corrects for the 15-minute trend.
4. **Activity.** EASD/ISPAD 2024 (closed loop): activity within 2 h after a meal → set a higher target first, then
   reduce the meal bolus by ~25–33%. Riddell 2017: 25–75% before exercise by intensity, ~50% at the first meal after
   exercise. Recent steps raise insulin sensitivity for hours.
5. **Time of day.** Insulin needs differ by time of day; the profile's ICR segments are the lever, and the weekly
   report already computes IC hints per hour (`SettingsSignalsCalculator`).

## Recommended method

```
meal       = carbs / ICR_eff                      ICR_eff = profile ICR at this hour ÷ (Profile Switch % / 100)
correction = (BG − target) / ISF_eff              ISF_eff = loop's variable_sens (Dynamic ISF), else profile ISF ÷ %
trend      = clamp(Δ15 × 2, −60, +60) / ISF_eff   Δ15 = CGM change over the last 15 min (TAAT-like, ~30 min ahead)
iob        = net IOB from the newest devicestatus, minus boluses already given for this meal's earlier foods
dose_raw   = meal × f_window + correction + trend − k_iob × iob
dose       = dose_raw × activity × safety, rounded to 0.1 U, never below 0
```

- `f_window` (bolus fraction per meal window: śniadanie / obiad / kolacja / późno): starts at 0.9 (leave a margin
  for SMB/UAM, AAPS docs' 75% is the aggressive end), tuned weekly.
- `k_iob` starts at 1 (the standard calculator subtracts all IOB); BG below target and a falling trend lower the
  dose the same way. Negative IOB (basal suspended) is counted as 0.
- **Activity**: steps in the last 60 min ≥ 1500 or an active `Exercise`/activity temp target → ×0.75; planned
  activity (a flag in the request, e.g. "przed spacerem") → ×0.67 (EASD/ISPAD 25–33%).
- **Safety**: BG < 80 or predicted BG in 30 min (BG + 2×Δ15) < 70 → no bolus now, message "zjedz, bolus po 15–20 min
  / pętla poda SMB"; BG 80–100 and falling → ×0.7; cap at `max-bolus` (AAPS `max_bolus`) and at
  `carbs/ICR_eff × 1.3`.
- Every number used (BG, Δ15, IOB, %, steps) is shown in the reply with the dose, like the AAPS wizard's info
  screen, so the user sees why. Missing data (no CGM in 15 min, no devicestatus in 10 min) → that term is 0 and the
  reply says so; the meal part alone is the fallback (today's behaviour).

## Tuning in the weekly report (one parameter at a time, §8.12)

`BolusCalibrationAnalyzer` (28 days, meals logged by the calculator, with the inputs stored at dose time):
- per window: hypo in 0–3 h (insulin-driven), peak rise, effective/logged carbs of blocks led by the meal;
  `f_window` −0.05 when hypo 0–3 h ≥ 15% (or ratio < 0.8), +0.05 when peak rise > 60 mg/dl with no hypo and
  ratio > 1.15; limits 0.6–1.0, from 8 meals per window.
- `k_iob`: compare hypo rates of meals with IOB > 1 U vs < 1 U; IOB meals still worse → keep 1, better with more
  peak rise → −0.1 (down to 0.5: IOB from SMB partly covers carbs already eaten).
- the activity factor: meals with recent steps vs without (hypo, loop insulin).
- The suggestion goes through the weekly change (`weeklyChange`) as an `application.yml` key, e.g.
  `meal-bolus.fraction-lunch: 0.9 → 0.85`; IC profile changes stay with the existing IC signals.

## Implementation phases

1. **Inputs and logging.** *(done 11.12.2026: `bolus` package, table `meal_bolus`, reply line "🧪 Propozycja")* `BolusContextService` reads the newest SGV entries (Δ15), devicestatus (IOB, COB,
   variable_sens, profile %, temp target), the effective profile incl. Profile Switch (reuse `ProfileTimeline` from
   the report instead of the default profile). Store the inputs and the proposed dose per meal (`meal_bolus` table:
   time, carbs, BG, Δ15, IOB, %, ISF, steps, each term, dose). No dose change yet: the reply shows "dawka: X (z
   korektą: Y)" for one or two weeks.
2. **Dose with corrections** *(done 11.12.2026: the reply's "💉 Dawka" is this dose, with "🧪 Sposób obliczenia" below
   WW/WBT; the meal list, its sum and `MealBolusReminder` ("Dawka teraz") use it too)* behind `meal-bolus.enabled`: the formula above, safety rules, the reply with the
   breakdown; `MealBolusReminder` uses the same dose. Tests per term and per safety rule.
3. **Activity.** *(done 12.12.2026: Home Assistant's Health Connect `daily_steps` sensor read by the backend, steps of
   the last hour, × 0.9 from 2000 and × 0.8 from 4000 steps, not with the Activity temp target; the weekly
   report compares meals with a reduced dose with the rest and proposes the factors and `steps-low`)* Steps are uploaded only once a day now (`WearableSyncWorker`, 1 day). Options: the Home Assistant
   companion app's step sensor passed with the query (HA already calls the backend), or a 15-minute Health Connect
   sync of the last hour. Until then only the planned-activity flag and the exercise temp target.
4. **Weekly tuning** *(done 11.12.2026; hypo is counted in 0–5 h, the activity comparison waits for phase 3)* (`BolusCalibrationAnalyzer`), its table in the e-mail and the agent tool, proposals through
   `weeklyChange`.
5. *(done 12.12.2026: AD-16)* Docs: §8.2 (dose), §8.12 (calibration), a new AD (why corrections in the calculator although the loop corrects:
   the bolus is the one dose the loop cannot undo, so it must account for what is already on board).

## Risks

- Double correction with SMB: the loop sees the bolus in IOB and backs off, and the calculator subtracts IOB, so the
  two do not stack; the correction only adds insulin when BG is above target and IOB does not already cover it.
- Stale data (Nightscout or CGM lag): terms older than 10–15 min are dropped.
- Data so far are confounded by the 100% eCarbs period (hypos with high COB); re-check the table above after 2 weeks
  of the new eCarbs model before setting `f_window` below 0.9.
- It is decision support, not a medical device; the user confirms every bolus in AAPS.

## Sources

- AndroidAPS preferences (bolus wizard percentage, partial bolus with SMB): https://androidaps.readthedocs.io/en/3.2/SettingUpAaps/Preferences.html
- AndroidAPS screens (wizard inputs BG, trend, IOB, COB, TT): https://androidaps.readthedocs.io/en/latest/DailyLifeWithAaps/AapsScreens.html
- Trend-arrow methods compared (Klonoff/Kerr, JDRF, TAAT): https://pmc.ncbi.nlm.nih.gov/articles/PMC6610609/table/table3-1932296818822539 , https://clinicaltrials.gov/study/NCT02064647 , https://pmc.ncbi.nlm.nih.gov/articles/PMC5760210
- Reduced prandial bolus in closed loop: https://pubmed.ncbi.nlm.nih.gov/26257323/
- EASD/ISPAD 2024 exercise with automated insulin delivery: https://link.springer.com/article/10.1007/s00125-024-06308-z
- Riddell et al. real-time insulin adjustments: https://mriddell.lab.yorku.ca/files/2020/11/Making-Real-Time-Insulin-Adjustments.pdf
- UCLH hybrid closed loop and activity: https://www.uclh.nhs.uk/patients-and-visitors/patient-information-pages/managing-planned-activity-and-exercise-using-hybrid-closed-loop-hcl-systems
