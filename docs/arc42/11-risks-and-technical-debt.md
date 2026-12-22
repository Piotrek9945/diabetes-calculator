# 11. Risks and Technical Debt

- Nightscout and Home Assistant credentials come from environment variables (§7), but their old values remain in the
  git history. Rotate them before the repository is ever shared or made public.
- The Nightscout base URL is also hard-coded in `client.NightscoutApi`.
- There is no authentication: CSRF is disabled, CORS allows `*`, and the API exposes write access to Nightscout
  treatments.
- The in-memory meal and timers are lost on restart. A pending WBT entry can be silently dropped.
- Only the last submission is undoable, and only until the meal's WBT entry is sent. A mistaken food is in AAPS until it is
  undone; an SMB the loop gave for it stays.
- The WBT entry has a future `date` (first food + 60 min). If AAPS or a Nightscout plugin ever stops accepting future
  treatments, the WBT carbs land too early or are lost. Check COB after a fatty meal when updating AAPS.
- The meal-dependent eCarbs factor (§8.2) starts from literature values. After fatty meals the loop may lag behind
  late rises, or over-dose for big meals. The weekly report fits the parameters to meal blocks and proposes new
  `wbt-ecarbs.*` values in `application.yml` (a change needs a deploy). The fit is approximate: meal blocks mix several
  meals, the window can be cut by the next block, and basal or IC errors not caught by `r` end up in the factor; most
  days are long grazing blocks (> 12 h) that it skips, so data come slowly (~7 blocks in 2 weeks of December 2026).
- The `-ów` suffix rule cuts 3 characters from a 2-character suffix.
- The `passNightscoutDbWriteRequests` property is defined but never used.
- The Nightscout `food` collection is a frozen copy of the food DB from 15.12.2026 (AD-21); food edited there is not
  seen by the calculator. It can be deleted by hand when no longer wanted as a backup.
- AI photo estimates can be wrong (hidden ingredients, portion size). Mitigations: two models compared, the user's
  note, safety limits with extra confirmation, and a meal is never added without confirmation. The accuracy of the
  chosen models for Polish dishes has not been measured yet.
- `/meal/photo/estimate` is unauthenticated like the rest of the API: anyone who can reach it spends AI credits.
- The weekly report's settings hints are a simplified Autotune on a closed loop: the loop hides wrong settings, meals
  overlap, and fat or protein look like missing carbs. Mitigations: fasting-hour and meal-block filters, minimum
  sample counts, changes capped at 20%, the agent's safety rules, and the user decides. Factor results are
  associations, not causes.
- The complication risk is rule-based and qualitative, not a validated risk engine.
- The report e-mail contains health data and goes through Gmail. `GET /report/weekly/preview` is public like the rest
  of the API and shows the same statistics (without AI cost).
- `POST /report/weekly/send` is unauthenticated like the rest of the API: anyone who can reach it can trigger a
  paid report, limited to one per day by the sent-date check.
- `GET /report/questions` and `GET /health-record` are public like the preview: they return health data (questions
  about glucose events, lab results), and `DELETE /health-record/{id}` needs no PIN on the server. The web PIN is
  only checked in the browser. From outside the home network Cloudflare Access protects them.
- `GET /report/monthly/preview` and `POST /report/monthly/send` are public like the weekly ones; a paid monthly run
  is limited to one per period.
- The monthly scorecard thresholds (sleep, activity, body fat, home blood pressure) are fixed rules from general
  guidelines for men, not personalised targets; the watch history started on 2026-12-05, so baselines fill in over
  months.
- The report agent costs about $0.3-1 per week, the monthly one about the same per month. The prices in `report.*-usd-per-mtok` are updated by hand.
- `ProfileCache` (request scope) still has its own profile parsing; the report uses `TherapyProfile`.
- Supplement advice in the monthly report is written by a model and is not medical advice: the mail has a fixed
  disclaimer, doses are checked against EFSA limits in code (AD-12), but interactions with medications are covered
  only by a short rule list.
- The diet pattern classifies foods by Polish keywords: unusual names stay unclassified (listed for the agent and for
  tuning with `LiveFoodPatternsTest`), and a group missing from the logs may still be eaten (snacks, meals without a
  bolus). Confidence falls with coverage.
- Supplement names are matched to nutrients by keywords; a multivitamin counts for every nutrient its name mentions,
  not for its real composition.
- Lab values in a unit other than the type's default are stored without conversion or range check (e.g. B12 in
  pmol/l); the form shows the expected unit.
- `GET /supplement` and the decision endpoints are public like the other APIs; the web PIN is checked in the browser
  only.
