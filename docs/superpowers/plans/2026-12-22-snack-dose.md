# Snack dose plan

**Spec:** `docs/superpowers/specs/2026-12-22-snack-dose-design.md`. Executed in the session, test first.

- [x] Backend: `BolusCalculator.safeDose`, `BolusOffer`, `BolusOfferService`, `GET /bolus/offer`; tests for the table, IOB,
  a falling and a rising BG, two signals, missing data, blocked, below the minimum.
- [x] Backend: `SnackSignalAnalyzer` proposes `eaten-share` from 10 blocks; report line; docs arc42 06/08/09, raporty.
- [x] Watch: 15 g, tile 2 × 2, dose screen with Podaj / Pomiń (closes after 60 s), `CLAUDE.md`, `docs/design.md`.
- [x] Watch: "Podaj <dose>" on the result screen of every added food.
- [x] AAPS wear: `insulin` extra in `BolusActivity` with a unit test of the cap.
- [x] Deploy, install both watch apps, check `/bolus/offer` and the screens without giving insulin.
