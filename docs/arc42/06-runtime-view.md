# 6. Runtime View

**Add food (`POST /food/query`)**

1. Nightscout health check. If it fails, the request is not processed.
2. Normalize the query and split it into subqueries on ` i `.
3. Parse each subquery ([§8.3](08-crosscutting-concepts.md#83-query-interpretation)) and take the closest food
   of the food DB ([§8.4](08-crosscutting-concepts.md#84-food-matching)), or NOTHING.
4. If the result is SINGLE or MULTIPLE, for each food:
    1. save it to `MealHistory`,
    2. add it to the in-memory meal,
    3. start the 30-minute meal timer if it is not running,
    4. post a carb treatment for this food to Nightscout now and keep its identifier in the food (a Nightscout
       failure is only logged) and in its `meal_history` row (`nightscout_carb_id`); the foods sent so far are
       remembered as the last submission, for undo.
5. Return the summary (dose, WW, WBT).

**Change the food DB (web UI: add, edit, delete a food; "Tak" on an AI food)**

1. `POST /food`, `PUT /food/{id}` or `DELETE /food/{id}` ([§8.4](08-crosscutting-concepts.md#84-food-matching)); "Tak"
   calls the same `FoodService.add`.
2. The values are checked (400 with the Polish reason), the row of table `food` is saved or deleted.
3. `FoodCache` is reloaded from the table, so the next query finds the change. Meals in the history are not changed.

**Manage the units (phone app: "Statystyki" → "Inne" → "Zarządzaj jednostkami posiłków")**

1. `GET /food-unit` lists the units with the number of foods; `POST`, `PUT /food-unit/{name}`, `DELETE
   /food-unit/{name}` ([§8.4](08-crosscutting-concepts.md#84-food-matching), "Units").
2. A delete of a unit used by foods is refused with 409 and the names of those foods; the app shows them.
3. `FoodUnitCache` is reloaded (and `FoodCache` after a rename), so the next query reads the change.

**Meal timer fires (30 min after the first food)**

1. Sum the WBT of all foods in the meal.
2. If the meal reaches `wbt-ecarbs.min-wbt`, post a Nightscout treatment with the extended carbs plan from
   [§8.2](08-crosscutting-concepts.md#82-insulin): `carbs` = part of the WBT grams, `duration`, `date` = first food +
   start delay (in the future). Its note lists the foods (`1 sztuka pizza`; custom meals, e.g. from the mobile app,
   only by name, without the "1 brak jednostki" prefix). Its identifier and start time are stored on the meal's
   `meal_history` rows (`nightscout_extended_carbs_id`, `extended_carbs_at`; the start time groups the meal's rows).
   Otherwise post the same list as a Nightscout note. The rows are not saved again, so their date stays the time
   the food was added.
3. Clear the meal.

**Undo (`DELETE /meal/last`)**

The reply is only the removed foods (`↺ Usunięto: …`, plus the failed ones), without the dose, the list since the last
bolus or a separator; when nothing can be undone, one line (`❌ Nie ma posiłku do cofnięcia`).

Takes the foods of the last submission (one query, e.g. `2 kromki chleba i jogurt`, or one custom meal) that are
still in the open meal. None (the meal timer has sent the WBT) → undo is refused. For each food: its carb treatment is
soft-deleted in Nightscout (`DELETE /api/v3/treatments/<id>` without `permanent`, so AAPS invalidates its copy), then
the food is removed from the history and from the meal. A food whose Nightscout delete fails stays, the reply says so,
and undo can be repeated for it. If the meal is left empty, its 30-minute timer is stopped, so the next food starts a
new meal.

**Recent foods (`GET /meal/recent`, web UI "Wyświetl podany posiłek")**

`meal_history` rows of the last 24 h, newest first: `id`, `date`, `description` (`2 kromki chleb`, `1 mała kromka chleb`), `count`,
`carbsInGrams`, `fatProteinCarbsInGrams`, `energyInKcal` (whole energy of the portion as added: food kcal × count × size (small 0.8, big 1.2, as the carbs) / portion; null when unknown), `consumedPercent` (100 when never changed). `count`, `description` and the grams are the values as added (before the
percent: from `original_*` once the row was changed or is a copy), not the stored values the percent already changed.

**Eaten percent (`PUT /meal/{id}/percent?value=35`) and delete (`DELETE /meal/{id}`)** (`MealEditService`)

Only **lowering** the percent changes the food (steps below). **Raising** it never changes the food: it adds a new meal now, of the difference (50 % →
100 % adds a meal of 50 %), through the normal add path (`MealService.submitMeals`: history, WW treatment, meal timer,
dose, reminders), so it behaves like any added meal. The same percent changes nothing.

**Repeat (`POST /meal/{id}/repeat?times=3`, 1–20)** (`MealEditService.repeat`) adds `times` new identical meals, each of
the row's current percent (3 × 40 % = 3 meals of 40 %), in one submission (one dose, one reminder). The copies get
`original_*` and `consumed_percent` of the source, so they show "Przyjęte 40 %" and later changes are percents of the
same portion. The duplicate-meal guard is reset first (the repeat is on purpose). The web app's meal history has the
button between the pencil and the bin, with the dialog "Ile razy?".

**Repeat the last meal (`POST /meal/repeat-last`, voice "Powtórz posiłek")** (`MealEditService.repeatLast`) adds the
food of the last submission again, like `repeat` with `times=1` (same portion and percent as the row now, duplicate-meal
guard reset, one dose and reminder); the reply is the normal reply of an added meal. The last submission is the one
`undo` uses (`LastSubmissionCache`, in memory). Nothing is added, and the reply (still HTTP 200, plain text) says why,
when there is no last submission (none yet, undone, deleted, or lost by a restart), or when it had **several foods**
("Ostatni posiłek składał się z kilku pozycji, nie dodaję posiłku"; this includes a `repeat` with several copies).

The percent (1–300) is always of the portion as added: the first change copies count, WW and WBT grams to
`original_*` columns, and every change sets count = original × percent rounded to 2 decimal places, grams = original ×
percent rounded to whole grams (for a food still in the open meal or in the recent foods (3 h, after the meal timer closed the meal), recalculated from the new count like a new food).
Then, everywhere:

1. The food's WW treatment is replaced: the new one (new grams, note with the new count) is posted first, then the
   old one is soft-deleted, as in undo, so AAPS invalidates it. The new one is dated 1 ms after the old one
   (`nightscout_carb_at` keeps the current date): Nightscout API v3 derives the identifier from device, date and event
   type, so the same date would overwrite the old treatment, and the delete would then remove the only one. If
   Nightscout still returns the old identifier, the treatment is kept. If the old one cannot be deleted, the new one
   is deleted again and nothing changes (HTTP 502 with the reason). A row saved before `nightscout_carb_id` existed is
   matched to a valid `Meal Bolus` with the same grams and the food's name in the notes, within 40 min before to 2 min
   after the row's date; none found → only the history changes and the reply has a warning.
2. The row is saved with the new values and `consumed_percent`.
3. A food still in the open meal or in the recent foods (`MealCache.findFood` searches both, so the bolus dose and the reminder use the new portion even after the meal timer closed the meal; before 2026-12-13 only the open meal was updated) is replaced there (and in the last submission, so undo deletes the new treatment);
   the meal timer then sends the WBT from the new values.
4. If the timer has already sent the meal's WBT, it is recalculated from the WBT grams of the meal's rows: replaced like
   the WW (start +1 ms, stored in `extended_carbs_at` of the meal's rows), or only soft-deleted when the meal is now below `wbt-ecarbs.min-wbt`. A failure here is a
   warning in the reply; the food itself is already changed.

Delete soft-deletes the WW treatment (a failure → 502 and the row stays, as in undo), removes the food from the open
meal and the last submission (an emptied meal stops its timer), deletes the row and recalculates the WBT as above.
Replies: `{meal, warnings}` (JSON; `meal` null after delete); errors are plain text, 400 for a percent out of range,
404 for an unknown id.

**Add note (`POST /note`, Home Assistant "Dodaj notatkę <treść>")**

1. Trim the plain-text body and drop one trailing `.` (voice transcription adds it).
2. Blank → reply `Pusta notatka, nic nie dodano.`; Nightscout is not called.
3. Otherwise post a Nightscout `Note` treatment with the text and reply `Dodano notatkę: <text>`.
4. If Nightscout rejects it, reply `Nie udało się dodać notatki: <reason>`. Every reply is HTTP 200 so Home Assistant
   speaks it, as with `POST /food/query`.

**Hypo target after a Quick Wizard button (`HypoTempTargetScheduler`, every 30 s, prod only)**

1. Skip if `hypo-tt.enabled` is false.
2. Read the Nightscout treatments of the last 11 min. On error, log and notify Home Assistant once per outage.
3. Take the newest AAPS carbs of the last 10 min whose notes contain a `hypo-tt.trigger-notes` name. None → stop.
4. A `Temporary Target` from 1 min before it or later already exists → stop.
5. Post a `Temporary Target` (Hypo, 160 mg/dl, 120 min). On error, log and notify Home Assistant once for this button.
   The next run tries again.
6. AndroidAPS imports the target from Nightscout (see §8.7).

**Any Nightscout call**

1. Get a JWT from `NightscoutJwtProvider`. When no JWT is cached, or the cached one expires within 5 minutes, call
   `GET /api/v2/authorization/request/<accessToken>` and cache the returned `token` and `exp`.
2. Send the API v3 request with `Authorization: Bearer <jwt>`.
3. On HTTP 401, drop the cached JWT, fetch a new one and retry once. A second 401 is an error.

**Weekly report (Sunday 18:00 Europe/Warsaw, `WeeklyReportScheduler`, or `POST /report/weekly/send`)**

1. Skip if `report.enabled` is false or the report for today was already sent.
2. Load 90 days of data and compute all numbers and the chart
   ([§8.12](08-crosscutting-concepts.md#812-weekly-glucose-report)).
3. Run the agent: Claude reads the summary, calls tools for details and returns the analysis JSON. On failure,
   continue without it.
4. Render the HTML, send it through Gmail with the chart inline, and store a `weekly_report` row (status, numbers, AI
   JSON, cost). The stored rows are the agent's memory in the following weeks.

**Monthly health report (first Sunday of the month 19:00 Europe/Warsaw, `MonthlyHealthReportScheduler`, or
`POST /report/monthly/send[?month=YYYY-MM]`)**

1. Skip if `report.monthly-enabled` is false or the period was already sent. Scheduled: the previous calendar month;
   manual without `month`: the last 30 days.
2. Load the weekly report's data up to the period end, 180 days of watch data, lab results, the weekly reports sent
   within the period, earlier monthly reports, supplement periods and decisions; compute the numbers, the scorecard,
   the diet pattern and the supplement effects
   ([§8.13](08-crosscutting-concepts.md#813-monthly-health-report)).
3. Run the monthly agent; on failure continue without it.
4. Check the AI's supplement doses against the safety limits, render the HTML, send it through Gmail (no image) and
   store a `monthly_health_report` row.

**Meal photo (`POST /meal/photo/estimate`, multipart `photo` + optional `sidePhoto`, `labelPhoto`, `note`, `requestId`,
`questionsAllowed` (default `true`) and the benchmark-only `refCarbs`, `refKcal`)**

1. Nightscout health check, as for every request.
2. Read the photo (and the side and label photos, if sent). Reject it if it is not JPEG/PNG or its shorter side is under 768 px.
   Scale it so the longer side is at most 1568 px and encode it as JPEG.
3. Send the image, the shared prompt and the JSON schema to the first-stage models (enabled, not `escalation`) at
   the same time. Wait at most `ai.timeout-seconds` (45 s) for each; a later answer is not used. If they disagree on carbs, one reports low confidence or fewer than two
   answered, send it to the `escalation` models the same way (the progress total grows, e.g. 2/2 → 2/4). With a
   `requestId`, each finished model is recorded, so `GET /meal/photo/estimate/progress?requestId=…` can tell the
   waiting app which models are still working.
4. Parse and check each answer ([§8.11](08-crosscutting-concepts.md#811-meal-photo-estimation-ai)). A failed model
   becomes a ❌ line.
5. Combine the answers: agreement flag, rounded means, safety checks, message, the models' questions (none when
   `questionsAllowed=false`). Return JSON. **Nothing is saved.**
   If there are questions and the user answers them, the app repeats the request with the answers in the note and
   `questionsAllowed=false`.
   When `ai.capture-dir` is set, the request, the photos and every model's answer are also written to disk in the
   background for future benchmarks ([§8.11](08-crosscutting-concepts.md#811-meal-photo-estimation-ai), "Benchmark data");
   the optional `refCarbs` / `refKcal` go only there.
6. When the user confirms on the phone, the app calls `POST /meal/custom?name=📷 <foods>&carbs=&energy=&fat=&protein=&estimateRequestId=`, which
   follows the normal *Add food* flow (WW at once, WBT after 30 min, undo possible). The reply is the one meal reply
   style ([§8.2](08-crosscutting-concepts.md#82-insulin)); the app shows it and tells "added" (`✅`) from "added, then
   an error" (`⚠️ Dodano posiłek`) by its first characters. Home Assistant is not called (the "show meal" webhook was
   removed 12.12.2026). `estimateRequestId` (the last round's `requestId`) is only saved to `confirmed.csv` for the benchmark data.

## The dose now and the meals since the last bolus

Every reply (add, undo, `GET /meal`) and the reminder ask `MealBolusService` for the dose now: `BolusContextService`
reads the profile with its insulin curve, the CGM readings and the treatments of the last DIA and the newest loop run,
`InsulinBalance` puts the carbs entries and the boluses/SMB on the curve, and `BolusCalculator` makes the dose (§8.2,
AD-20). An added meal's dose is logged in `meal_bolus`; the others are not. The dose is the same whatever the order of
foods and boluses, so a bolus given a few seconds before the food (pump clock) is no special case. Undo and edits
change the carbs entries in Nightscout, and the next dose follows them.

The list "Lista posiłków od ostatniego bolusa" (`MealsSinceBolus`) is information only: the request's own foods and the
recent foods (`MealCache.recentFoods`, last 2 h, kept also after the meal timer closed the open meal and restored from
`meal_history` after a restart by `RecentMealsRestorer`) added later than the newest manual bolus + 2 min, without
ignored foods. `GET /meal` shows the list, the dose and the
calculation only when that dose is at least `meal-bolus-reminder.min-dose` (0.5 IU); below it the answer is empty.
An add reply with a dose below the minimum is only the header and the list with WW and
WBT: no `Podaj`, no calculation (the loop's SMB handles small meals).

**`GET /bolus/now`** (`BolusController`, read-only, not logged) gives the same dose as JSON for watch faces and widgets:
`{"dose": 2.3, "state": "OK", "readingAt": <ms>, "computedAt": <ms>, "bg": 120, "delta15": -3.0, "reduced": false,
"missing": []}` (`bolus.BolusNow`). `state` follows the rule of `GET /meal`: `OK` when `shownDose()` ≥ `min-dose`, `NONE`
below it, `BLOCKED` when a glucose rule cancels a dose that would be due (`dose` is then the usual dose), `NO_BG` when a
dose is due but there is no fresh CGM reading (`missing` of the context has "CGM"): the glucose rule and the correction
were then not applied, so a client must show the dose as uncertain, `UNAVAILABLE` with no proposal (`dose` null).
`reduced` is true when the rule only shrank the dose (low and falling, × `falling-factor`). `bg` and `delta15` are the
reading's glucose and 15-min change (null without a reading). `missing` names the other inputs that could not be read
("pętla", "profil", "insulina", "zabiegi", "kroki"): the dose comes from poorer data. `readingAt` is the CGM
reading the dose was computed from (`BolusContext.bgAt`), so a client can tell that Nightscout did not have its newest
reading yet. The client is a patched AndroidAPS (local branch `calculator-dose` of `~/projects/AndroidAPS`): the phone
asks after each new reading or treatment change and sends the dose in its wear `Status` to the "AAPS (Custom)" watch
face (view `calc_dose`).

**`GET /bolus/changes?since=<version>&waitSeconds=50`** (`MealChangesController`) is a long poll for that client: it
answers `{"version": N}` as soon as `N` differs from `since` (at once without `since`), or after `waitSeconds` (at most
55). `N` is `MealChangeSignal`, bumped by the `MealHistoryChangeListener` entity listener after the commit of every
`MealHistory` insert, update or delete, whoever made it (apps, watch, Home Assistant). So the patched AndroidAPS refreshes
the dose within seconds of any meal change, not only after its next glucose reading. In memory: a restart gives a new
number, so the client refreshes once.

## Missing-bolus reminder

`MealService.submitMeals` publishes a `MealsSubmittedEvent` after the foods are added (every add path: text, photo,
AI proposal, custom meal). `scheduler.MealBolusReminder` listens and (re)starts a single timer: one check
`meal-bolus-reminder.delay` (5 min) after the newest meal. Foods matching `meal-bolus-reminder.ignored-food-names`
(default `tabletka z glukozą`, case-insensitive part of the name) need no bolus and neither start nor restart it.
The check takes the dose now (`MealBolusService.propose()`, not logged). It decides on the meal's carbs not covered by
insulin on board (`BolusProposal.mealDoseNotCovered()` = meal part − IOB), not on the full dose: the correction and the
trend move between the reply and the check and are the loop's job (since 17.12.2026). The message still shows the full dose:
- meal part − IOB and the full dose both at least `min-dose` (0.5 IU): the notification is rendered with `MealService.renderMeals` in the one reply style,
  header `⏰ Przypomnienie o podaniu insuliny`, the dose, the informational list (or `Brak posiłków od ostatniego
  bolusa`) and the calculation, and sent with `HomeAssistantClient.sendNotification`;
- below it (insulin on board covers the meals, e.g. the bolus was given; also when only the correction or the trend is missing): nothing, and no more checks. At 5 min the
  post-meal rise has hardly started, so a proper bolus gives ~0 and there are no top-up nudges later;
- 0 by a glucose safety rule (low, or falling towards low: the food treats it), or no dose because Nightscout could not
  be read (also when only the treatments failed: the fallback dose then knows no earlier meals): the check repeats every `due-check-interval` (5 min) until `due-until` (60 min) after the newest meal, and
  the reminder is sent once the dose reaches `min-dose`.

Since 16.12.2026 the reminder goes out with the tag `meal_list` and a timeout of 30 minutes
(`HomeAssistantClient.MEAL_TAG`, `MEAL_TIMEOUT_SECONDS`): it replaces the "meal added" notification instead of piling
up next to it and disappears on its own. The webhook takes optional query parameters `tag`, `timeout` (seconds) and
`clear=true` (withdraws the notification with that tag); without them the automation behaves as before (tag
`zaopatrzenie`, no timeout).

The webhook answers HTTP 400 to any line break (CR, LF, CRLF), so the client joins the lines with ` | `. The
watch/phone routing is in the Home Assistant automation behind that webhook. The former second notice "Czas na podanie
insuliny" (`InsulinDueNotifier`) was merged into this reminder on 15.12.2026.

## Check after a big meal

`scheduler.MealFollowUp` (AD-23, since 18.12.2026) listens to the same `MealsSubmittedEvent`. It keeps the foods of the
last hours in memory (not glucose tablets) and groups them into meals: foods added less than `meal-follow-up.meal-gap`
(30 min) apart. The newest food of the newest meal of at least `min-meal-carbs` (30 g) times the checks; a later small
snack (coffee 3 g) is a meal of its own below 30 g and moves nothing. A new big meal resets the checks.

1. `from` (60 min) after that food, then every `interval` (15 min) up to `until` (120 min): read the dose now
   (`MealBolusService.propose()`), the CGM readings of the last `no-low-within` (3 h) and the newest loop run of the
   last `meal-bolus.max-loop-age-minutes`.
2. `bolus.MealFollowUpRule.decide` sends only when all hold: a proposal with the balance and no glucose safety rule;
   ≥ `min-carbs-in-action` (10 g) in action; BG ≥ `min-bg` (140); risen ≥ `min-rise15` (10) over 15 min and
   ≥ `min-rise30` (20) over 30 min (the newest reading against the one 27–33 min before it); no reading below `low-bg`
   (70) within 3 h; the loop's `eventualBG` ≥ `min-eventual-bg` (180) and `insulinReq` > 0. Dose = min(the calculator's
   dose, `insulinReq`), at least `min-dose` (1 IU).
3. Every check is saved in table `meal_follow_up` (inputs, dose, `decision` = `wysłano` or why not) and logged
   (`Kontrola po posiłku (75 min po posiłku): pętla przewiduje 120 < 180`). A failed Nightscout read is logged and the
   next check still runs.
4. Sending: `MealMessage.followUp` with the tag `meal_list` and the 30-minute timeout (it replaces the meal and reminder
   notification):
   ```
   📈 Kontrola po posiłku: glukoza rośnie
   Podaj: 💉 2.6 IU
   BG 162: +22 w 15 min, +41 w 30 min; pętla przewiduje 230
   Dawka: mniejsza z kalkulatora (4.1 IU) i brakującej insuliny według pętli (2.6 IU)   (only when insulinReq capped it)

   🧪 Sposób obliczenia: 4.1 IU = węglowodany … (the calculator's line, §8.2)
   ```
   The first notification ends the checks of that meal. A restart forgets the meals before it.

## Snack signal from the watch

1. The watch tile shows 🌾 5 g / 10 g / 15 g / 20 g. A tap opens the confirmation: page 1 the grams and the optional
   glycemic index (wysoki IG, średni IG, niski IG), a swipe to page 2 with the summary and the tick. Nothing is sent
   before the tick.
2. The tick calls `POST /meal/snack-signal?grams=10&gi=2`. `SnackSignalService` checks 1–30 g and the 30 g of signals
   in 60 min (`meal_history`), then adds a custom meal through `MealService.addCustomMeal`: the carbs entry goes to
   Nightscout at once, the meal timer, undo and the duplicate guard work as for any meal.
3. `MealBolusReminder` ignores a submission of only signals; `MealFollowUp` treats the carbs like any other.
4. After a success the watch calls `GET /bolus/offer` and shows the dose with "Podaj" and "Pomiń" (closes after 60 s),
   or why there is none (10 s). "Podaj" opens the AAPS wear `BolusActivity` with the extra `insulin`; the user confirms
   there and on the phone's summary, as for any bolus from the watch. Skipping leaves the snack to the loop.
5. A food added on the watch in the usual way (`POST /food/query`) gets the same offer on its result screen, refreshed
   every 60 s while the screen is shown.
6. The phone app "Cukrzyca" shows the same offer after every meal it adds ("Podaj <dose>"); it opens the insulin dialog of
   AAPS on the phone with the dose (extras `insulin`, `requestedAt`; older than 60 s is ignored).
7. A rejection (red ❌) shows the reply with a ✓ that closes it (or after 10 s). Undo is in the phone app
   (`DELETE /meal/last`), not on the watch.
