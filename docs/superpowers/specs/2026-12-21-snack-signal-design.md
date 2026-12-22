# Snack signal from the watch – design

Date: 2026-12-21. Projects: `diabetes-calculator` (backend), `diabetes-calculator-wear` (watch).

## Intent

The owner more and more often eats small things (a bar of dark chocolate, a gingerbread) without time to log them.
Today only the loop's UAM covers them, late, and the reports do not know anything was eaten. One tap on the watch
should log an approximate carbs amount at once, so AAPS predicts the rise and gives SMB before the CGM shows it, and
the meal becomes visible in Nightscout and the reports.

## Analysis behind the scope (Nightscout 28.11–21.12.2026, 23 days; IC 5.6 g/U, ISF 22)

- Daytime (7–23) BG > 180: 110 min/day; only ~24 min/day of it with no carbs logged in the 3 h before (upper bound
  for fully unlogged snacks; snacks next to a logged meal cannot be told apart). Gain will be modest.
- Small snacks logged so far: quartiles 4 / 8 / 18 g. 1 g ≈ 0.18 U ≈ 3.9 mg/dl.
- Carbs 5–30 g covered by the loop alone (no manual bolus, start ≥ 90): 1 hypo < 70 in 4 h of 20 (5%); with a manual
  bolus 11 of 96 (11%). Covering announced carbs with SMB is safe here, but those amounts were known.
- The error is asymmetric: too little is filled by UAM; too much gives SMB on phantom COB, which drains slowly
  (min_5m_carbimpact ~20 g/h) – the 9–10.12.2026 hypos. Hence low fixed amounts: 5 / 10 / 20 g.
- Prior art: the iLet bionic pancreas works on qualitative meal announcements only (NEJM 2022, HbA1c 7.9 → 7.3%).
- On 21.12.2026 the SMB limits for UAM and COB went from 30 to 60 basal minutes, so UAM alone got stronger; the
  evaluation of the signal is confounded by that.

## Goals

- One tap on a watch tile logs 5, 10 or 20 g of carbs now, with an optional kind 1/2/3 and an undo.
- The Nightscout entry's note says it is a watch signal with an estimated amount, and the grams and kind, for analysis.
- The weekly report shows how signal grams compare with the effective carbs of their blocks, to tune the amounts.

## Non-goals

- No temporary target (the owner: Eating Soon is not meant for this).
- No per-snack estimate from the glucose curve, no carbs written into the past (error ≈ the snack itself; retro COB
  drives SMB and the calculator's balance).
- No change to the after-meal check (`MealFollowUp`), no special handling of carbs entered in the AAPS dialog.
  Revisit after 3–4 weeks of data.

## Anti-goals

- A signal must never be able to log a large amount (typo / misclick → hypo): the backend rejects a signal when the
  signals of the last 60 min (valid ones, from `meal_history`) plus this one exceed 30 g (owner's decision):
  `❌ Odrzucono: limit 30 g sygnałów w ciągu godziny. Większy posiłek wpisz w aplikacji.` (`snack-signal.max-grams`,
  `snack-signal.window`). An undone signal does not count.
- No bolus reminder for a signal: the owner has no time then; the loop covers it.

## Design

### Watch (`diabetes-calculator-wear`)
- A Wear OS tile (`androidx.wear.tiles` + `protolayout`, `tile/SnackTileService.kt`) with three buttons labelled with
  the grams and the carbs icon: **🌾 5 g / 🌾 10 g / 🌾 20 g**. The grams are constants in the watch app (changing them
  after a report suggestion means rebuilding the app).
- A tap opens `ui/snack/SnackActivity.kt`. Nothing is sent without confirmation (owner's decision), like AAPS wear
  and the app's own meal flow (swipe to the preview, tap the tick):
  1. page 1: `🌾 10 g` and the optional glycemic index `wysoki IG`, `średni IG`, `niski IG` (gi 1–3; owner's change of 21.12.2026, first labelled pieczywo / płatki z mlekiem / pizza) (a tap selects or
     unselects one);
  2. a swipe to page 2: summary `🌾 10 g, IG 2` and the tick button; only the tick sends.
  Back or leaving the screen sends nothing. Since the kind is chosen before sending, no replace is needed (my call).
- After sending, the result screen shows `✅ 🌾 10 g wysłane` (or the backend's `❌` rejection in red) and a ✓ that
  closes it (it also closes after ~10 s). No undo on the watch (owner's change, 21.12.2026): undo from the phone app. A network error shows in red with `Ponów`. Success is told from the
  reply's first characters as today (`✅`, `⚠️ Dodano posiłek`).
- Client calls in `data/CalculatorApi.kt` / `Backend.kt`, same Cloudflare Access headers.

### Backend (`diabetes-calculator`)
- `POST /meal/snack-signal` with `grams` (1–30, and the 60-minute sum limit above) and optional `gi` (1–3); `text/plain` reply
  in the usual style. Saved through the custom-meal path (`MealService.addCustomMeal`): `meal_history`, the
  Nightscout carbs entry, the meal timer, undo and the duplicate guard all work as for any meal. No fat/protein.
- Name (and so the Nightscout note): `przekąska (sygnał z zegarka): 10 g, wysoki IG – ilość szacowana`
  (without kind: `przekąska (sygnał z zegarka): 10 g – ilość szacowana`). The fixed prefix
  `przekąska (sygnał z zegarka)` lets the reports recognise a signal. The kind changes only the name.
- Signal carbs count in the calculator's dose balance for later meals like any other carbs (my call: they were
  eaten; SMB already given for them is bolus IOB and nets out, the same as for carbs entered in AAPS). So the skip
  is a narrow check on the signal prefix in `MealBolusReminder` only, NOT `meal-bolus-reminder.ignored-food-names`
  (that list also drops carbs from the balance via `MealsSinceBolus.isIgnored`). `MealFollowUp` is unchanged: signal
  carbs count in its carbs in action like any carbs. The reply still shows the dose as information.
- Weekly report (`report/metrics`, `docs/raporty.md`): number of signals per size; hypo < 70 in 4 h counted per
  signal (4 h after it); the ratio effective/logged carbs (from `MealImpactAnalyzer`) only for blocks where signals
  are at least half of the logged carbs, since a block cannot be split (my call). A suggestion to change the grams
  (step 5 g, never above the 3rd quartile of logged snacks) only from 5 such blocks; below that one line says there
  is too little data. Stop rule in the text: hypo in 4 h after signals > 10% (from 10 signals) → lower the grams.
- Docs: `docs/arc42/08` (new subsection), `06` (runtime), `09` (AD: low fixed grams, no retro carbs, estimate only
  in aggregate), `CLAUDE.md` of the watch (contract).

## Left to the builder

- Tile layout details within Wear OS tile limits; whether the tile launches the activity with an extra or uses a
  tile action; property and class names.
- Exact report wording and where in the report the lines go.

## Verification

- Unit tests: name from grams and kind, limit 30 g per 60 min (undone signals not counted), reminder skipped for signals, signal recognised in the report.
- `./gradlew test` (backend), `./gradlew testDebugUnitTest assembleDebug` (watch); deploy; one live signal of ≤ 5 g,
  check the Nightscout entry and note, undo, check the soft-delete; install on the watch if on ADB.
- After 3–4 weeks: peak and time > 180 after signals vs unannounced rises, hypo in 4 h.
