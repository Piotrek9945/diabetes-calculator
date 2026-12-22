# Snack dose after a watch signal – design

Date: 2026-12-22. Projects: `diabetes-calculator`, `diabetes-calculator-wear`, the local AndroidAPS build (wear only).
Extends [2026-12-21-snack-signal](2026-12-21-snack-signal-design.md). Approved by the owner on 22.12.2026.

## Intent

A signal without a bolus still gives a spike: on 22.12.2026 5 g at 07:52 (BG 94) got the first SMB (0.5 U) after 9 min,
5.2 U by 08:20, peak 162. The declared grams are very approximate: the owner may eat much less or much more. So offer a
bolus at once, sized for that uncertainty.

## Approaches

1. **Dose + "Podaj" that opens the AAPS bolus screen prefilled (chosen).** Needs a small change in the AAPS wear app.
2. Dose shown only, typed by hand: no AAPS change, more taps.
3. A more aggressive loop after a signal: still late, hypo risk on carbs never eaten.

## Rules

- `dose = min(usual, safe)`, rounded to 0.1 U.
  - usual = the calculator's proposed dose (`BolusProposal.proposedDose`).
  - safe = (carb need − (1 − `eaten-share`) × signal grams of the last 60 min / IC) × activity
    + (BG − `safe-bg`) / ISF + falling trend − IOB. Eating only `eaten-share` (0.5) of the signals then lands at about
    `safe-bg` (80). A rising trend is not counted here: it may already be the snack.
- IC 5.6, ISF 22, target 95, flat, no IOB: 15 g → 1.6 / 2.0 / 3.5 U at BG 85 / 95 / 140.
- The full grams still go to Nightscout/AAPS (owner's decision); eaten more → the loop adds. The 30 g / 60 min limit stays.
- No "Podaj" below `min-dose` 0.5 U, when the glucose rule blocks a bolus, or when CGM, loop, profile, insulin or
  treatments are missing.
- Nothing is given without the confirmation in AAPS. Skipping or leaving the screen = the loop covers it, no reminder.
- The weekly report proposes another `eaten-share` from 10 signal-dominated blocks; a person changes it.
- Tile: 5 / 10 / 15 / 20 g, 2 × 2.

## Interfaces

- `GET /bolus/offer` → `{dose, state, message}`; state `OK`, `NONE`, `BLOCKED`, `UNAVAILABLE`. Read-only. Separate from the
  POST, so a failed dose never hides that the snack was saved.
- AAPS wear `BolusActivity`: double extra `insulin`, capped at the max bolus, opens on the confirm page. The phone's
  constraints and confirmation are unchanged. A prefilled screen closes when left, so an old dose cannot wait there.

## Addition (owner, 22.12.2026): every food added on the watch

A food added in the usual way on the watch also leads to the AAPS bolus screen with the dose. Its result screen shows
"Podaj <dose>" at the top (a button, not an automatic jump, since a meal is often several foods added in a row). The dose
is the usual one from the same `GET /bolus/offer`, read again every 60 s and each time the screen comes back.

## Addition (owner, 22.12.2026): the phone too

The phone app "Cukrzyca" offers "Podaj <dose>" after every meal it adds, from the same `GET /bolus/offer`. It opens the AAPS
insulin dialog on the phone prefilled, behind the AAPS bolus protection and its usual confirmation.
