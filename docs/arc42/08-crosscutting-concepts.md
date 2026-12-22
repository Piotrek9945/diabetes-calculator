# 8. Crosscutting Concepts – Business Rules

## 8.1 Units of measure

| Rule                                    | Definition                                                                                                                                                                           |
|-----------------------------------------|--------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **WW** (wymiennik węglowodanowy)        | 1 WW = 10 g carbohydrates                                                                                                                                                            |
| **WBT** (wymiennik białkowo-tłuszczowy) | 1 WBT = 100 kcal from protein and fat                                                                                                                                                |
| Multiplier                              | `count / item.portion`                                                                                                                                                               |
| WW of item                              | `multiplier × carbs / 10`                                                                                                                                                            |
| WBT of item                             | `multiplier × X`, where X is chosen in this order: (1) if `energy > 0`: `(energy − 4·carbs) / 100`, (2) else if fat and protein are known: `(4·protein + 9·fat) / 100`, (3) else `0` |
| Grams of a unit value                   | `equivalent × 10`                                                                                                                                                                    |
| Meal totals                             | The sum of the item equivalents                                                                                                                                                      |

## 8.2 Insulin

- **Insulin dose** (IU) for WW (the manual bolus), shown in the reply as `Podaj: 💉 7.9 IU`. WBT get no manual dose:
  they go to AndroidAPS as extended carbs and the loop covers them with SMB.
- **Context-aware meal dose as a balance** (AD-16, AD-20, `bolus.MealBolusService`, `BolusCalculator`,
  `InsulinBalance`, `InsulinCurve`, `meal-bolus.*`; design
  [2026-12-15-meal-bolus-balance](../superpowers/specs/2026-12-15-meal-bolus-balance-design.md)). The dose to give now
  from the whole state, like the AAPS bolus wizard, whatever the order of foods and boluses (no "since the last
  bolus" any more, so the pump clock does not matter). Below the WW/WBT rows the reply shows the arithmetic:
  `🧪 Sposób obliczenia: 2.9 IU = węglowodany 6.0 × 90% + korekta 0.8 − trend 0.4 − IOB 2.1 (BG 140 (−3/15 min))`;
  zero terms are left out, missing inputs are named (`brak: CGM, pętla, profil, zabiegi`), and so are carbs left out
  as a hypo treatment (`pominięte jako leczenie hipo: …`, below).
  Inputs (`BolusContextService`, one read of each for the last DIA): the profile in effect with the Profile Switches
  of 30 days (`ProfileTimeline`, so a 70% switch counts) and its insulin (`icfg` of the newest switch: peak and DIA,
  so another insulin set in AAPS is followed without a change here; Fiasp, peak 55 min, DIA 7 h on 15.12.2026; no
  default: without `icfg` the balance is not computed, `insulina` is named missing and only the newest readings are
  read); the CGM readings (newest ≤ 12 min old and its change against the reading 12–18 min before);
  the Nightscout treatments; the newest AAPS loop run (≤ 15 min: basal IOB, ISF incl. Dynamic ISF, the 24 h average
  ISF, target incl. temp target).
  - `carb need = Σ carbs / IC × remaining(age)` over the carbs entries of the last DIA, with `remaining` the oref
    exponential insulin curve AAPS uses (1 at 0, 0.72 at 55 min, 0.33 at 2 h, 0 at 7 h). Not counted: eCarbs
    (duration > 0, the loop's job), invalid entries and hypo treatments: notes matching
    `meal-bolus-reminder.ignored-food-names` (glucose tablets) and entries of at most 20 g eaten while low: the newest
    CGM reading of the 30 min before the entry is below 80 mg/dl, or any reading of the 10 min after it is (CGM lag).
    A bigger meal eaten after a low still counts, and so does one eaten once glucose is back: until 18.12.2026 any
    reading below 80 in the 30 min before counted, so a dinner of 17 + 6 + 5 g (one entry per food) eaten at 87 and
    rising, 12 min after a 78, was taken for three hypo treatments, the dose was 0 U and the loop gave 17.5 U of SMB
    up to 199 mg/dl (17.12.2026 16:02). Replayed on 30 days, the new rule turned 12 entries eaten at 83–131 mg/dl into
    meals; real hypo treatments of several foods (eaten at 39–62) stay out, which summing a meal's entries against
    the 20 g would not have kept. Entries left out by glucose (not tablets by name) that still weigh ≥ 1 g
    (carbs × remaining) are named in the reply: `pominięte jako leczenie hipo: 12 g 2 garści orzeszki ziemne Felix`
    (`AAPS` for an entry without notes). The AAPS event type is not used: AAPS uploads every carbs-only entry as `Carb Correction`, snacks too (12 of 49 in 30 days to 15.12.2026 were eaten at 105–221 mg/dl). A food of
    the request whose carbs entry is not in Nightscout (no identifier and no entry with its composition note since it
    was added) counts at age 0. Carbs older than the request's show as `węglowodany w działaniu 80 g`.
  - `IOB = bolus IOB + max(0, basal IOB)`: bolus IOB = `Σ insulin × remaining(age)` of all manual boluses and SMB
    (computed here, so a bolus given a second ago counts at once); basal IOB from the loop run, never below 0 (a
    negative one means the loop withheld insulin because glucose was low or falling).
  - `dose = carb need × fraction × activity + (BG − target) / ISF + clamp(Δ15 × 30/15, ±60) / ISF − iob-weight × IOB`.
    The fraction (`fraction-breakfast|lunch|dinner|late`, 0.9: the loop's SMB/UAM adds the rest; the weekly report
    tunes each window). ISF of the correction and the trend: the loop's 24-hour average (`isfMgdlForCarbs`, what the
    AAPS 4 wizard uses; AD-19, `average-isf-for-correction`, shown as `ISF 35 (średnia 24 h)`), else the newest run's.
    `iob-weight` stays 1.0 (the balance needs it; the report no longer tunes it).
  - activity (`StepsService`, `activity-*`, `steps-*`): steps of the last hour from the phone's Health Connect daily
    steps sensor in Home Assistant (`HomeAssistantReadClient`, REST API `home-assistant.url`, token env `HA_TOKEN`;
    increments of the running total, a midnight drop counts from 0). From 2000 steps the meal part × 0.9, from 4000
    × 0.8 (shown as `× ruch 90%` and `2300 kroków/h`); not when the loop target is ≥ 140 (Activity temp target). A
    sensor report older than 30 min or a failed read = `brak: kroki`, factor 1. Steps and the factor are logged.
  - no bolus (0) below 80 mg/dl or below 70 predicted in 30 min; × 0.7 below 100 and falling; at most
    `carb need × 1.3`, never below 0.
  - typo guard (`max-meal-dose`, 30 U, since 2026-12-21): a submission whose own carbs / IC of the current profile
    exceed it is rejected before anything is saved or sent (`❌ Odrzucono: … więcej niż limit 30 IU`); without a
    profile it is added. On 2026-12-20 a typo gave 4714 g of pizza and a proposal of 742 IU.
  - Treatments not read, or no insulin in the Profile Switch: the meal part is the request's own carbs and the IOB the
    loop's total (`brak: zabiegi` / `brak: insulina`);
    without a loop run either, or without IC (no profile), there is no dose at all (no `Podaj`), never the full carbs
    dose without IOB. A request with < 1 g carbs gets no dose.
  - Known trade-off: a meal bolused late (e.g. 2 h after eating) still has `remaining(2 h)` of its need while the
    correction counts the rise it caused; the cap and the safety rules bound it.

  Every dose of an added meal is saved in table `meal_bolus` (inputs and terms; `full_meal_dose` = the carb need,
  `carbs` = the carbs in action, `current_dose` = the request's carbs / IC; from 15.12.2026 also `bolus_iob`,
  `basal_iob`; `counted_carbs` and `smb_part` are filled only by rows of 14.12.2026). A failure never fails the reply.
- **Check after a big meal** (`scheduler.MealFollowUp`, `bolus.MealFollowUpRule`, `meal-follow-up.*`, AD-23, since
  18.12.2026): 60–120 min after a meal of ≥ 30 g, every 15 min, a notification `📈 Kontrola po posiłku: glukoza rośnie`
  with an extra dose when BG ≥ 140 has risen ≥ 10 in 15 min and ≥ 20 in 30 min, there was no reading below 70 in 3 h
  and the newest loop run expects eventualBG ≥ 180 with `insulinReq` > 0. Dose = min(the calculator's dose now,
  `insulinReq`), from 1 IU; one per meal. Unlike the 5-minute reminder it counts the correction and the trend: the
  rise is the evidence, and the loop's prediction (it counts the insulin on board) guards against a fall that is
  already coming. Every check is saved in table `meal_follow_up`. Runtime: §6 "Check after a big meal".
- **Meals since the last bolus** (`bolus.MealsSinceBolus`): the list in the replies and the reminder is information
  only. It holds the request's own foods and the recent foods (`MealCache.recentFoods`, last 2 h, without ignored
  foods) added later than the newest manual bolus + 2 min (pump clock); all recent foods when no bolus is known.
- **One reply style** (`helpers.MealMessage`; add, `GET /meal`, the reminder; the undo reply is only its header and the removed foods; the AI food proposal and the photo
  estimate are questions, not replies, and keep their own layout):
  ```
  ✅ Dodano posiłek                       (header: ✅ Dodano posiłek, ⏰ Przypomnienie o podaniu insuliny, ↺ Usunięto: …)
  Podaj: 💉 2.3 IU
  〰 Rozłożone 21 g (…)                  (only when the open meal sends a WBT plan)

  Lista posiłków od ostatniego bolusa:
  • 15 g chleba                           (food name in the genitive, display only)
  🌾 WW: 0.1
  🥩 WBT: 0.3

  🧪 Sposób obliczenia: …
  ```
  `Podaj`, the `〰` line and the calculation are left out when the dose is below `meal-bolus-reminder.min-dose`
  (0.5 IU, e.g. a bolus already covers the meals) or there is no dose; the list stays (`Brak posiłków od ostatniego
  bolusa` when empty). When the glucose rule cancels the dose (0 now), the reply still shows the usual dose
  (`BolusProposal.doseIgnoringSafety`, the logged dose stays 0) in `Podaj`, the `⚠️ BG …` warning right below it and
  the usual arithmetic; the reminder then waits and checks again (see the runtime view). The apps tell "added" from "added with an error" by the first characters (`✅`, `⚠️ Dodano posiłek`).
- **Current profile** = the `defaultProfile` of the most recent Nightscout profile document.
- **Current ICR/basal** = the value of the profile segment with the latest start time that is earlier than now.
- **Extended carbs for WBT** (`ExtendedCarbsPlanner`, `wbt-ecarbs.*` in `application.yml`, AD-15). For the meal's WBT:
  - nothing when WBT < `min-wbt` (1.0) or `factor` is 0;
  - grams = `round(WBT × 10 × f)`, where the meal's factor (`WbtEcarbsProperties.factorFor`, meal = all foods of the
    meal timer, carbs = their WW grams)
    `f = clamp(factor + per-wbt × (WBT − 2) + low-carb × max(0, 1 − carbs / carb-ref), min-factor, max-factor)`,
    defaults factor 0.5, per-wbt 0.05, low-carb 0.1, carb-ref 30 g, limits 0.3–0.7. Examples: 1 WBT with 40 g carbs
    → 45%, 2 WBT → 50%, 4 WBT → 60%, 3 WBT with 5 g carbs (steak and salad) → 63%, 6+ WBT → 70%;
  - start = first food of the meal + `start-delay` (60 min); the entry gets this future `date`, and AAPS shows it as
    future carbs until then;
  - duration (min) = `120 + 60 × WBT`, at least 180, at most 360 (Pańkowska's 2 h + 1 h per WBT, capped at 6 h).
  
  Why: AAPS 4.0 (Oref1) splits the entry into 15-minute portions and drains all carbs on board through one rate. When
  BG does not rise, that rate is only `min_5m_carbimpact` (8 mg/dl per 5 min × CR / ISF, about 20 g/h here). Until
  10.12.2026 the calculator sent 100% (10 g per WBT) 30 min after the meal over `30 + 60 × WBT` min. On days with
  several fatty meals COB stayed at 120–170 g, the loop gave SMB for it, and hypos followed (9–10.12.2026). Trio's
  fat-protein default is 50% with a 60-minute delay. Full fat-protein counting gave hypos after 36% of meals vs 10%
  with carbs only (Kordonouri 2012).

  Why the factor depends on the meal: the fat/protein effect has a threshold and grows faster than the amount (fat:
  +20 g and +40 g → ~6% more insulin, +60 g → ~21%; protein: 12.5–50 g no rise, ≥ 75 g a rise at 3–5 h; Smart/Bell,
  Paterson). A modified FPU algorithm helped high fat/protein meals but gave more hypos after normal ones (2023). With
  ~30 g carbs, protein lowers the early rise and adds only a late one; without carbs it raises glucose more
  (gluconeogenesis), and there is no carb bolus whose tail covers part of it. People differ widely (−17% to +124%
  extra insulin), so the weekly report fits the three parameters to this user's meals (§8.12).
- The meal summary shows the plan as `〰 Rozłożone 25 g (60% z 4,1 WBT), od +60 min przez 360 min`. There is no line
  when there is no plan. The WBT entry's note ends with `〰 eCarbs 60% z 4,1 WBT`, so reports and day statistics know
  the meal's full WBT without `meal_history` (`ExtendedCarbsPlan.wbtFromNote`; the line is not a food).
- Values shown to the user are rounded to 1 decimal place. WW and WBT lines are hidden when the rounded grams are < 1.

## 8.3 Query interpretation

- Input normalization: commas removed, trailing `.` removed, whitespace collapsed, and a stuck leading token split
  (`100g` → `100 g`). A first word without any letter (a decimal count such as `1.7`) is left as it is.
- Several foods are joined with ` i `. The word `oraz` is ignored.
- **Count**: the first count word among the first 4 words. It can be a number, `pół/połowa/połówka` = 0.5, `półtora` =
  1.5, or `jeden`…`dziewięć`. A leading `N%` means `N/100` of one unit.
- **Unit**: the first unit word before the name (else one after it: `pizza 280 g`). A word is a unit when, folded
  (lowercase, no Polish characters), it is the name, plural or a spoken form of a unit of table `food_unit`, or when
  one of its base forms (Polish Morfologik dictionary) is the unit's name (`szklankę`, `plastrów`). Units are managed
  in the phone app ([§8.4](#84-food-matching), "Units"). **ml is a spoken form of g.** A count without a unit defaults
  to `sztuka`.
- **Size modifier**: `mały` ×0.8, `średni` ×1.0, `duży` ×1.2. The modifier is ignored for `duża łyżka` and
  `mała łyżeczka`, because these name the unit itself. It scales everything of the food: carbs and WBT when added,
  and the kcal, fat and protein counted again from the food in "Podany posiłek" (`/meal/recent`), the day statistics
  and the reports (`MealHistory.getCountModifierOrNormal`; until 21.12.2026 these ignored it). Since 21.12.2026 the
  size is also written in the food's Nightscout note and description, agreeing with the unit word (Morfologik,
  `CountModifier.labelFor`): `1 mała kromka chleb`, `2 duże kromki chleb`, `1 duży plaster ser`; a unit the
  dictionary does not know keeps `małe`/`duże`. The reply rows use the same words (`1 mała kromka chleba`).
- **Name**: the text from the first word that is not a count, unit, modifier or `i`. A trailing modifier, count or
  unit is removed. The name stays inflected: the food search compares base forms. A query of only units
  (`5 paluszków`) takes its last unit word as the name.
- **No count given**: a unit in the query → 1 of that unit (`łyżka miodu`); no unit either → one of the closest
  food in its own unit (100 g for a food in grams). **A count without a unit** (`dwa kiwi`, `jedna chleba`) takes the
  closest food counted in pieces, else in another unit that is not grams (1 `kromka` of `Chleb`). When no food has
  the unit of the query, the unit word is tried as the start of the name, counted in pieces (`5 paluszków rybnych`).

## 8.4 Food matching

- **Food DB:** the PostgreSQL table `food` (entity `Food`; AD-21). Until 15.12.2026 it was the Nightscout `food`
  collection: at the first start with an empty table `FoodImporter` copied every Nightscout food that had an id, a
  name, a portion and a unit, **keeping its Nightscout identifier** as the primary key (24-hex or UUID), because
  `meal_history._id` points to it. The Nightscout collection is no longer read or written; it is left as a frozen
  backup. New foods get a UUID.
- **Names** (AD-22): a food has a list of equal names in table `food_name` (`food_id`, `position` from 0, `name`;
  key `food_id` + `position`), so the order is kept. **The first name is the main name**: shown in the lists and
  used as the name of every meal with this food. Until 15.12.2026 they were one text with aliases after `/`
  (`jajko / jajo`); `FoodNameMigration` split the column `food.name` into rows once and dropped it. A name is
  trimmed, may not be blank and may not repeat in the same food ignoring case (400); a `/` is an ordinary character.
- **What a food holds:** names, unit, portion (100 for `g`, 1 for the other units), carbs and kcal.
  By the owner's convention **fat and protein are 0** (WBT is computed from the kcal); `gi = 2`, empty category. The
  JSON (`GET /food`, `/food/{id}`, `/food/recent`; `FoodResponse`) keeps the former Nightscout shape (`_id`,
  `type = food`, `created_at`, ...) with `names` instead of `name`.
- **Food cache:** `FoodCache` loads the table on first use (oldest first) and keeps it in memory for all requests;
  every change through `FoodService` reloads it. There is no timer: this backend is the only writer. `GET /food`
  returns this cached list.
- **Changing the food DB** (web UI and "Tak", §8.16): `GET /food/{id}` (404 when unknown), `POST /food` → 201 with
  the new food, `PUT /food/{id}` (404 when unknown), `DELETE /food/{id}` → 204 (404 when unknown). The body of
  `POST`/`PUT` is `{names: [...], unit, portion, carbs, energy}`; no name, a wrong name (see Names), a blank unit, portion ≤ 0, missing or negative carbs
  or negative kcal → 400 with the Polish reason as text. A change or deletion does not touch meals already in the
  history (they keep their own copy of the food), **except the name**: when `PUT` changes the main (first) name
  (an edit, a move or removing the first name), every `meal_history` row of this food gets the new main name in the
  same transaction, because the reports group meals by name. `GET /food/{id}/meals/count` → `{"count": N}` gives the
  number of such meals; the web UI asks for confirmation before such a save. Nightscout notes are not changed.
- **Units** (table `food_unit`, entity `FoodUnit`, 21.12.2026): a unit has a name (`łyżka`, the key and what
  `food.unit` holds), a plural written after other counts than 1 (`łyżki`) and extra spoken forms (table
  `food_unit_form`, lowercase with their Polish letters: forms the dictionary does not lead back to the name, `ml`,
  `gramów` for `g`, `plasterek` for `plaster`; the parser folds them when it compares, so `lyzek` in a query is
  `łyżek`). Regular inflected forms need no entry (the parser compares base forms). Until 21.12.2026 the forms were
  stored folded and included the former `units.dict` words with the Polish letters cut out (`yka`, `gramw`, from the
  old matcher that dropped them from queries); they were replaced by the real words. At the
  first start the empty table got the former `units.dict` of `application.yml` and the units of the phone app
  (`DefaultFoodUnits`, 13 units); `FoodUnitCache` keeps them in memory for the parser. Managed in the phone app
  ("Statystyki" → "Inne" → "Zarządzaj jednostkami posiłków") through `/food-unit`: `GET` (name, plural, forms,
  number of foods), `POST` → 201, `PUT /{name}` (a new name is written into every food of the unit in the same
  transaction; meals in the history keep theirs), `DELETE /{name}` → 204, or **409
  `{message, foods}` with the main names of the foods that use it** (then nothing is deleted). Name, plural and
  forms are one word each, only letters, at most 50 characters; a word may belong to one unit only (400 with the
  Polish reason). A food (`POST`/`PUT /food`) must have a unit of the table (400 otherwise).
- **Food search** (`helpers.FoodSearchService`, AD-25, since 21.12.2026; before it a chain of 6 substring matchers
  whose first hit won, and several hits gave a list of options): **always one food, the closest**. Every name of
  every food is a document of an in-memory Lucene index (rebuilt when the food cache reloads) with the base forms of
  its words (Morfologik) and the words themselves, folded. Text in `( )` and the words `z ze w we na do i oraz a o od
  po dla` are left out. The index gives candidates; they are ranked in Java:
    1. **every query word must match a word of the name**: the same word (1), the same base form (0.95,
       `pierogów ruskich` = `pieróg ruski`), the same beginning of at least 4 letters with at most 3 more (0.85,
       `jogurt` - `jogurtowy`) or, for a word the dictionary does not know, a typo (0.75: 1 edit from 4 letters, 2
       from 8, length differing by at most 1; `knopress` → `knoppers`, while `pieluszek` is not `paluszek`);
    2. a name with `bez X` is not found by a query with X and without `bez` (`piernik z lukrem` ≠ `piernik bez
       lukru`; `piernik` still finds it);
    3. score = 0.6 × the share of the name's words the query matched + 0.4 × the mean match quality; the food's best
       name counts;
    4. ties: with no unit in the query `sztuka`, then `porcja`, then other units, grams last; a food matched by its
       main name; the food eaten more often (`meal_history`, counted every 10 min); the shorter matched name; the
       older food.
  The query unit filters the foods (`150 g` only foods in g). A found food goes into the meal under its **main
  name**, whichever name matched, so the history and the reports count one food under one name. The search works on
  copies of the cached foods. `FoodSearchBenchmarkTest` runs the 117 real unexpected queries on the food DB of
  21.12.2026 (`docs/benchmark-reports/2026-12-21_food-search.md`).
- **Food name in the genitive** (`helpers.FoodNameInflection`, 21.12.2026): the food rows of the replies (`Dodano
  posiłek`, duplicate, undo and its preview, the AI proposal `Nowy posiłek`) say `2 kubki kompotu owocowego`, `150 g
  jogurtu naturalnego`, `2 sztuki pierogów ruskich z kapustą`. **Only for display**: Nightscout notes, `meal_history`
  and the reports keep the name of the food DB (`2 kromki chleb`), and a custom meal without a unit keeps its name.
  The head noun of the name goes into the genitive in its own number (singular first when both read the same, then
  inanimate genders first: `batonu`, not `batona`); the adjectives and participles before and after it agree, and one
  lowercase noun in apposition goes with it (`bułki kajzerki`, `zupy kremu czosnkowego`). It stops at the first
  preposition or conjunction, number or other word (`z kapustą`, `3,2%`, `(czarny las)`, a capitalised brand after
  the noun). Every form comes from the Morfologik dictionary: candidates are the word and its base form cut by up to
  4 letters (with `ó`/`o`, a dropped or added `e`/`ie`, `ń` → `ni`) plus the genitive endings, and only a candidate
  the dictionary knows as the genitive of the same word is used. Unknown words before the noun (`Kinder Bueno`) and
  indeclinable words (`kakao`, `awokado`) leave the name as it is. Results are cached per name.
  `FoodNameInflectionDumpTest` writes the genitive of every main name of the food DB fixture to
  `build/food-name-genitive.tsv` (21.12.2026: 240 of 271 changed, all reviewed).
- Result types:

| Result            | Condition                     | Effect                               |
|-------------------|-------------------------------|--------------------------------------|
| NOTHING           | no food                       | AI proposal ([§8.16](#816-ai-food-lookup-for-a-food-not-in-the-db)), else "Not found" |
| SINGLE / MULTIPLE | a food found (per subquery)   | Added to the meal                    |

- With multiple subqueries, food is added only when **all** subqueries find a food. Otherwise only the unresolved
  subqueries are returned.
- Every subquery that finds no food is stored as an `UnexpectedQuery` for later improvement. The
  client can also store one through `POST /meal/unexpected/{query}`.

## 8.5 Meal and Nightscout logging

- **Nightscout is the source of truth for every meal eaten.** When there is no time, the owner enters the carbs
  directly in AndroidAPS; such a meal reaches Nightscout as a carb treatment (no food name, no fat or protein) and
  **never reaches this backend's `meal_history`** in PostgreSQL. `meal_history` holds only meals entered through the
  calculator (with their foods and nutrients), so it is a partial copy used to add details. Everything that counts or
  judges meals – the "Statystyki" day statistics (§8.6), the weekly report (§8.12) and the monthly diet pattern
  (§8.13) – reads the Nightscout carb treatments (`MealEpisodeBuilder`) and only attaches `meal_history` rows to them.
- WW are logged **per food**, as soon as the food is added, as immediate carbs (`duration 0`,
  `carbs = rounded WW grams`).
- WBT are logged **per meal**, once, when the 30-minute meal timer fires. The meal is every food added since the timer
  started. The entry is dated `start-delay` after the first food (§8.2). A meal below `min-wbt` gets a Nightscout note
  with its foods instead, so the reports still see them.
- Undo removes the whole last submission (all foods of one query or custom meal), and only while its meal is open
  (until the 30-minute meal timer sends the WBT). If that empties the meal, the meal timer stops. Undo soft-deletes its carb treatment in Nightscout (`isValid = false`), which AAPS (NSClient v3) takes as
  invalidated carbs. Until then AAPS counts the carbs (COB, maybe SMB); an SMB already given stays. Deleting a treatment that is already gone
  (HTTP 404/410) counts as done.
- **Change after the meal** (web UI "Wyświetl podany posiłek", any food of the last 24 h, [§6](06-runtime-view.md)):
  delete one food, or set the eaten percent of the added portion (1–300, always of the portion as added, counts with
  2 decimal places). Nightscout entries are changed by replacing them (add new, soft-delete old), never by PATCH, so
  AAPS follows them the same way it follows undo. A meal below `min-wbt` when the timer fired (note, no WBT entry)
  gets no WBT entry later, even if a percent above 100 lifts it over the threshold.
- **Duplicate protection**: a submission (query or custom meal) is rejected with "❌ Pominięto: ten sam posiłek został
  dodany mniej niż minutę temu" when its result is identical to the previous successful submission and comes less than
  1 minute after it. Identical means the same foods (the whole Nightscout food entry), counts and size modifiers; the
  order of foods does not matter. Only the previous successful submission is compared, and a rejected duplicate does
  not restart the minute. A successful undo or a failed submission clears the protection, so the meal can be added
  again right away.
- **Custom meal** (`POST /meal/custom`): count 1, portion 1, the given carbs and optional energy, fat and protein.
  WBT comes from energy when it is given, else from fat and protein. The default name is "dodany ręcznie".
- **Snack signal from the watch** (`POST /meal/snack-signal?grams=&gi=`, `service.SnackSignalService`,
  `snack-signal.*`, AD-24, since 21.12.2026; design
  [2026-12-21-snack-signal](../superpowers/specs/2026-12-21-snack-signal-design.md)). A small snack eaten without
  time to log it: the watch tile sends fixed approximate carbs (🌾 5 / 10 / 15 / 20 g, after a swipe and the tick) and an
  optional glycemic index `gi` 1–3 (wysoki IG, średni IG, niski IG; until the evening of 21.12.2026 the labels were pieczywo, płatki z mlekiem, pizza). It is a custom meal (carbs only) named
  `przekąska (sygnał z zegarka): 10 g, wysoki IG – ilość szacowana`; that name is the Nightscout note, and
  its prefix `przekąska (sygnał z zegarka)` marks a signal for the reports. The glycemic index changes only the name.
  - Limit: 1–`max-grams` (30) g, and the valid signals of the last `window` (60 min, rows of `meal_history`; an undone
    signal has no row) plus this one at most 30 g, else `❌ Odrzucono: limit 30 g sygnałów w ciągu godziny. Większy
    posiłek wpisz w aplikacji.` A misclick would make the loop give SMB for carbs never eaten.
  - The carbs count in the dose balance of later meals like any carbs (SMB given for them nets out as IOB), but a
    submission of only signals starts no bolus reminder (no time for a bolus then; the loop covers it). No temporary
    target, no change to the check after a big meal.
  - **Dose after a signal** (`GET /bolus/offer`, `bolus.BolusOffer`, AD-26, since 22.12.2026; design
    [2026-12-22-snack-dose](../superpowers/specs/2026-12-22-snack-dose-design.md)): `min(usual dose, safe dose)`. The
    safe dose brings glucose to about `safe-bg` (80) when only `eaten-share` (0.5) of the signals of the last 60 min
    was eaten: `(carb need − (1 − eaten-share) × signal grams / IC) × activity + (BG − safe-bg) / ISF + falling trend −
    IOB`; a rising trend does not raise it. States: `OK`, `NONE` (below `min-dose` 0.5 U), `BLOCKED` (glucose rule),
    `UNAVAILABLE` (CGM, loop, profile, insulin or treatments missing). Without a signal in
    that time the offer is the usual dose; the watch asks for it after every food it adds. The watch offers "Podaj", which opens the AAPS
    wear bolus screen with the dose; the bolus is confirmed and given in AAPS. The full grams stay in Nightscout, so
    the loop may add the rest.
  - Why low fixed grams: logged snacks ≤ 30 g had quartiles 4 / 8 / 18 g (28.11–21.12.2026); 1 g ≈ 0.18 U ≈ 3.9 mg/dl
    at IC 5.6 and ISF 22. Too little is filled by UAM, too much drives SMB on phantom COB that drains slowly (the
    9–10.12.2026 hypos). Carbs 5–30 g covered by the loop alone had 1 hypo in 4 h of 20. No per-snack estimate from the
    glucose curve and no carbs written into the past: for an 8 g snack the error is the size of the snack, and retro
    COB drives SMB. The weekly report tunes the grams in aggregate (§8.12).
- **Error after adding**: once the foods are saved and their carbs scheduled, an error while building the reply does
  not hide that the meal was added. The reply is "⚠️ Dodano posiłek, ale wystąpił błąd: <error>", an empty line and the
  added foods with their WW and WBT (no dose).

## 8.5a Time and the clock changes

Poland has one time zone, Europe/Warsaw, with summer time (CEST +02:00, last Sunday of March 02:00 -> 03:00) and winter
time (CET +01:00, last Sunday of October 03:00 -> 02:00, so 02:00-02:59 comes twice). The server runs in that zone.
- Everything that compares times or measures time spans uses instants (`Instant`, epoch ms): Nightscout dates, the
  bolus and reminder logic (`InsulinBalance`, `MealBolusService`), the food times in `MealCache`. Treatments written to
  Nightscout get the `utcOffset` of their own instant.
- `meal_history.date` is the local wall-clock time (day queries, display); `meal_history.added_at` (timestamptz, from
  15.12.2026) is the instant. `MealHistory.instant()` reads `added_at`, and for older rows converts `date` in the
  server zone (in the repeated October hour that is the first pass). The restorer (last 3 h), the edit list (last 24 h),
  the WW-entry lookup of an edit and the report's matching of history rows to meals use the instant; the queries on
  the local column take an hour more and filter by the instant.
- Local hours of a day in the reports (hourly rows, 3:00/7:00 dawn, noon, the night 0-6, fasting 6-7, dinner after 21)
  come from `ReportData.atHour(day, hour)`, never `start of day + N h`: those days have 23 and 25 hours. A week back is
  the same local time a week before (`ReportData.weekBefore`), so weekly periods join up.
- The profile schedule (ICR, ISF, basal) is read by local time of day, as AAPS and Nightscout apply it.
- Schedulers with a clock time have `zone = "Europe/Warsaw"` or run outside 02:00-03:00.

## 8.6 Statistics and history

- **Day statistics** (`DayStatisticsService`, web "Statystyki"): the meals of each local day (Europe/Warsaw,
  `report.zone`) from the Nightscout carb treatments, grouped into meals like the reports do (`MealEpisodeBuilder`),
  so carbs entered directly in AndroidAPS count (§8.5). Per day: meals, carbs eaten at once (g), WBT as grams of
  carbs (extended carbs), carbs without composition (AAPS entries without a food name) and energy. **Energy** of a
  meal = its foods' kcal when `meal_history` has them all (calculator meals), else `carbs × 4 + WBT × 100` when the
  WBT entry's note has the full WBT (`〰 eCarbs …`), else `carbs × 4 + WBT grams × k`, where k = 10 kcal/g for entries
  before `wbt-ecarbs.since` and `10 / factor` since (an estimate: only part of the WBT is sent, §8.2). A
  meal with carbs without composition and no WBT has unknown fat and protein, so its day's energy is a lower bound
  (`energyLowerBound`, shown as "≥").
- `/init` returns today, the 7 previous days, and the average of those 7 previous days (today is excluded); the
  average uses only the days with at least one meal (a day with nothing logged is missing data, not 0 kcal) and says
  how many (`days`). When Nightscout cannot be read, `statisticsError` is set and the profile notes still come. It
  also returns the 100 newest profile notes.
- Profile notes are added with `POST /profile` (the note as the plain-text body, so "/" and "?" work; the web UI) or
  the older `POST /profile/{note}`; an empty note is rejected (400).
- A **profile note** stores free text together with a snapshot of the current profile (DIA, ICR, ISF, basal, targets).
  DIA is empty when the Nightscout profile has none (AAPS leaves it out when the insulin carries its own DIA, e.g.
  Fiasp).
- **Doctor questions** ("Pytania do lekarza", `/doctor-question`): plain free-text notes not tied to a profile (table
  `doctor_question`). `GET` lists them newest first, `POST` adds, `PUT /{id}` edits, `DELETE /{id}` removes; an empty
  question or one over 2000 characters is rejected (400), an unknown id gives 404.
- **Historical grams** of a food (`/food/grams/{id}`): the counts used before, newest first, and their average.
- **Recent foods** (`/food/recent?limit=30`): the foods most recently added to a meal, each once, newest first, with
  their current data from the food cache. Foods no longer in the food DB are skipped, so fewer than `limit` can come
  back. The limit defaults to 30 and must be 1–100 (otherwise HTTP 400). Undone meals are deleted from the history, so
  they drop out.

## 8.7 Equipment and notifications

- Equipment = the timestamps of the last cannula change, the last reservoir change and the last CGM sensor change. A
  reset sets the timestamp to now. The record is created with "now" for the cannula and the reservoir on first access;
  the sensor timestamp stays empty until the first sensor.
- Sensor (`PUT /equipment/sensor/new`, `PUT /equipment/sensor/restart`): first a Nightscout "Note" treatment
  ("Założono nowy sensor CGM" or "Zrestartowano sensor <model>", the model from `equipment.sensor-name`, default
  `Dexcom G6`), then the sensor timer restarts. When Nightscout rejects the note the timer is left as it was and the
  endpoint answers HTTP 502 with the message (not the usual HTTP 200, see 8.8), so the web UI can tell failure from
  success.
- **Sensor stage** (since 16.12.2026): besides the last-change timestamp the record keeps when the current sensor was put on
  (`sensorInsertedTimestamp`, set by `sensor/new`, null when unknown) and when it was restarted
  (`sensorRestartedTimestamp`, set by `sensor/restart`, cleared by `sensor/new`). `GET /equipment` returns them as
  `sensorInsertedAgoInMillis` / `sensorRestartedAgoInMillis` (null when unknown / not restarted). The phone app draws
  the stage from them: 240 h from insertion, then an open-ended period after the restart (4-10 days).
- **Sensor restart reminder** (since 16.12.2026): after a successful restart the backend creates the Todoist task
  "Wymień sensor, działa już 7 dni od restartu" (project `Zadania`, due `in 7 days at 10:00`, priority 4, the
  replacement steps as the description; `MainService.SENSOR_REPLACEMENT_TASK`). It goes through Home Assistant's REST
  API (`HomeAssistantTodoistClient`: `POST {home-assistant.url}/api/services/todoist/new_task`, token `HA_TOKEN`),
  so Home Assistant holds the Todoist account and the backend needs no Todoist token. Any task can be created this way
  (`TodoistTask`: title, description, project, section, labels, priority 1–4, due and reminder date strings). When the
  task fails the restart still stands: HTTP 200 with `warning` = `Nie udało się dodać zadania w Todoist: <reason>` in
  the reply. The phone app's "Restart sensora" button and the Home Assistant voice command "Restart sensora" /
  "Przedłużenie sensora" both call `PUT /equipment/sensor/restart`, so both write the note, reset the timer and create
  the task (until 16.12.2026 the HA automation only created the task itself and said "Sukces" without checking).
- **Infusion set change notification** (since 16.12.2026): `InfusionSetChangeNotifier` checks every 10 minutes and, when
  the infusion set has been used for more than 3 days, sends "Czas na zmianę zestawu infuzyjnego" once (tag
  `infusion_set`, no timeout). `PUT /equipment/cannula/reset` ("Resetuj" in the app) withdraws it
  (`HomeAssistantClient.clearNotification`; a failure is only logged). The Home Assistant automations are
  "zaopatrzenie notyfikacja" (the webhook; `tag`, `timeout`, `clear` parameters) and "wymiana zestawu notyfikacja -
  synchronizacja zamknięcia" (closing it on one device closes it on the other).
- **Reservoir check** runs at 09:00, 15:00 and 21:00:
    - insulin < 50 U → notify "Pozostała insulina w zbiorniku: N",
    - …and if the reservoir is older than 5 days → also "wymienić zbiornik",
    - a missing value or a Nightscout error → an error notification.
- *Inactive* (the schedule is commented out): the cannula reminder after 1 day and the reservoir reminder after 6 days.

### Hypo temporary target after a Quick Wizard button

AndroidAPS 4.0.0 cannot start a temporary target from a Quick Wizard button (checked in the AAPS source, tag `4.0.0`):
- the button only stores carbs and bolus, and its `useTempTarget` only reads the active target for the bolus calculation,
- the automatic Hypo target (BG < 72 mg/dl) exists only in the carbs dialog,
- automations have no carbs trigger.

AAPS does import temporary targets from Nightscout, so `HypoTempTargetScheduler` (prod only, every 30 s, `hypo-tt.*`)
does it:
- **Trigger:** a treatment of the last 10 min (`lookback`) with all of the following:
    - `app` = `AAPS` (the backend's own meals are `diabetes-calculator`),
    - `Carb Correction` or `Meal Bolus`,
    - carbs > 0,
    - notes containing (any case) one of `trigger-notes`. AAPS writes the button name there, e.g.
      `tabletka z glukozą 3 gramy`. Carbs from the carbs dialog have empty notes and never trigger.
- **Skip** when a valid `Temporary Target` (duration > 0) starts at most 1 min before the newest trigger or later. That
  target was set by the user, by the AAPS carbs dialog (it stores its target a few ms before the carbs) or by an earlier
  run. So a double tap or a restart writes one target, and no state is kept.
- **Write:** a Nightscout `Temporary Target` shaped like the one AAPS uploads for its Hypo preset: `reason` `Hypo`,
  `units` `mg/dl`, `targetTop` = `targetBottom` = 160, `duration` 120 (minutes) plus `durationInMilliseconds`. AAPS
  ignores targets outside 72-180 mg/dl and replaces any running target with it.
- AAPS imports it only with NSClient > synchronization > "accept temp targets" (`ns_receive_temp_target`) on. The
  target is active about 30 s plus the sync time after the button.
- **Failures** are logged and reported once through Home Assistant: one notification per failed button, retried every
  run while it is within `lookback`, and one per Nightscout read outage. A success sends no notification.

### Infusion set and sensor sites

Package `injection` (the former application `diabetes-injection-localizator`, merged 22.12.2026), under
`/injection-site`; tables `injection` and `blocked_site`. `GET /{area}` draws a free site (kept in memory, nothing is
saved), `POST /infusion-set` saves a set, `PATCH /` saves a sensor at a site drawn less than 1 h ago. A site stays
blocked 30 days after a set and 90 after a sensor, longer with a problem. `/history` gives per-site statistics of
36 months with the average glucose of each set's wear time, `/events` the insertions, `/blocked-indexes` the sites
the owner excluded, `/problem`, `/problem-templates`, `/current-problems` the problems. Unlike the rest of the
backend, a failure here answers 500, not 200 with the message.

## 8.8 Availability gate and errors

- Every HTTP request first checks Nightscout `/api/v3/status`. If Nightscout is down or rejects the token, nothing is
  processed.
- Errors are returned as HTTP 200 with a plain message, which the client reads out to the user.

## 8.9 Testing rules

- **Never** use class NightscoutWriteClient directly for testing. It should be always mocked in tests.
- The Nightscout clients are unit-tested against an OkHttp `MockWebServer`, never against the real Nightscout.

## 8.10 Nightscout API v3 and authentication

- All Nightscout calls use REST API v3 (`/api/v3/...`). AndroidAPS 4.0 (NSClient v3) needs v3, so v1 is no longer used.
- Auth: a Nightscout **access token** (subject from Nightscout Admin Tools, roles `readable` + `careportal`) is
  exchanged for a **JWT**, which is sent as `Authorization: Bearer <jwt>`.
- Adding a food ([§8.16](#816-ai-food-lookup-for-a-food-not-in-the-db)) needs the permission `api:food:create`, which
  the default `careportal` role does not have.

## 8.11 Meal photo estimation (AI)

- **Models:** configured in `ai.models` (provider `claude` or `gemini`, model id, label, effort, enabled,
  escalation), all with low reasoning effort. **Two stages** to save cost: the enabled models without `escalation`
  always get the photo; the `escalation` models only when the shared rules of §8.17 say so (a first-stage model was
  silent, the models' carbs or kcal disagree, or they are not sure). The answer is then the mean of all models that
  answered, and the message names the reason: "🔁 Modele podstawowe różniły się / Nie wszystkie modele podstawowe
  odpowiedziały / Niska pewność: G3.5 Lite – dopytano: …". Only "low" confidence counts as unsure
  (§8.17; "medium" is the usual answer and escalating on it would ask stage 2 for ~70% of photos for a gain within noise,
  2026-12-03 14:32 benchmark). A kcal disagreement starts stage 2 as well as a carbs one (since 2026-12-10).
  If only escalation models are enabled they all run at once. Default: stage 1 Gemini 3.6 Flash (`gemini-3.6-flash`,
  G3.6 Flash) + Gemini 3.5 Flash-Lite (`gemini-3.5-flash-lite`, G3.5 Lite); stage 2 Claude Sonnet 5.6
  (`claude-sonnet-5-6`, Sonnet; the benchmark figures below were measured with Sonnet 5.5) + Gemini 3.7 Flash (`gemini-3.7-flash`, G3.7 Flash). Simulated on the 2026-12-03
  benchmark: 9.2 g average carb error, about $0.0075 per photo (stage 2 for ~38% of photos), about 5 s, 13 s with
  stage 2 - against 8.9 g, $0.020 and about 23 s for Opus + G3.7 Flash + G3.6 Flash on every photo (differences
  under ~0.5 g are within the benchmark's noise). Configured but disabled by default: Claude Opus 5.5
  (`claude-opus-5-5`, Opus), Claude Haiku 5.5 (`claude-haiku-5-5`, Haiku), Gemini 4 Carbon (`gemini-4-carbon`,
  G4 Carbon), Gemini 3.8 Flash (`gemini-3.8-flash`, G3.8 Flash), Gemini 3.1 Flash-Lite (`gemini-3.1-flash-lite`,
  G3.1 Lite). Measured cost per photo (Dec 2026
  prices): Opus $0.015, G4 Carbon $0.013, Sonnet $0.007, G3.6 Flash $0.003, G3.7/3.8 Flash $0.002 (Gemini 3.6-3.8
  Flash prices double from 2027-01-01), G3.5/3.1 Lite $0.001, Haiku $0.0006. Each model is switched on/off with an
  environment variable of the Tomcat process (default `true` for the four above, else `false`): `AI_OPUS_ENABLED`,
  `AI_SONNET_ENABLED`, `AI_HAIKU_ENABLED`, `AI_GEMINI_ENABLED` (G4 Carbon), `AI_GEMINI_38_FLASH_ENABLED`, `AI_GEMINI_37_FLASH_ENABLED`,
  `AI_GEMINI_36_FLASH_ENABLED`, `AI_GEMINI_35_LITE_ENABLED`, `AI_GEMINI_31_LITE_ENABLED`; `AI_SONNET_ESCALATION` and
  `AI_GEMINI_37_FLASH_ESCALATION` (default `true`) move those two between the stages. API keys come only from
  environment variables (`ANTHROPIC_API_KEY`, `GEMINI_API_KEY`). An enabled model without a key answers with ❌
  "brak klucza API". Each stage waits for its slowest model, at most `ai.timeout-seconds` = 45 s per model (G3.7/3.8
  Flash take about 25 s); with stage 2 the whole estimate can take up to about 90 s.
- **Failed models are left out:** an HTTP error (e.g. 5xx), a timeout, a refusal or an invalid answer drops the model
  from this estimate: it is shown as a ❌ line and is not part of the means or the flag (its cost still counts, see
  "Cost shown"). There is no retry
  (the Claude client has `maxRetries(0)`), so a failing model never stretches the 45 s. Fewer than two answers in
  stage 1 still triggers stage 2, and a single answer still needs "Na pewno dodać?".
- **Cost shown:** each model in `ai.models` has its list price (`input-usd-per-mtok`, `output-usd-per-mtok`, as in
  `script/benchmark/prices.csv`). Each answer's cost is computed from the token usage the API returns (Gemini's
  thinking tokens count as output). The message ends with "💰 Koszt zapytania: ~0,016 zł (2 modele)": the sum
  of the billed calls in złoty at the fixed rate `AiProperties.USD_TO_PLN` = 4.1002 (NBP table 235/A/NBP/2026 of
  2026-12-03). Calls that failed after the API returned token usage (cut off, refused, rejected by the parser) are
  included: the cost is taken from the usage before the answer is checked and carried by
  `EstimationException.costUsd()` into `Outcome.failedCostUsd`. Timeouts and HTTP errors have no usage and count
  as 0. The response also has the numbers `costUsd` and `costPln` (null when no call has a price) for the whole
  request. A follow-up with answers is a separate request, so the client adds the costs of the rounds of one meal
  (the app does). It is an estimate: prices and the rate are updated by hand, a Claude server-side fallback is
  priced as the configured model, and Gemini's cached tokens are charged in full.
- **Prompt:** one short fixed system prompt (`photo.EstimationPrompt`). It contains the JSON schema of the answer, and
  the same schema is passed as the API's structured-output schema, so the answer is always parseable. The user's
  optional note is added as "Opis użytkownika: …"; it decides what the foods are, the photo decides the amounts.
  The only size reference given is the user's smartwatch (Galaxy Watch Ultra 47 mm), worn on the wrist that rests flat
  on the table next to the plate (2026-12-13; so it is nearly in the plane of the food). Dimensions in the prompt:
  case 47 mm wide (the outer edge, visible even with a dark screen; the datasheet says 47.4 mm), lit screen about
  37 mm (480 px at 327 ppi; the 1.5" / 38.1 mm of the first version was a nominal figure, not a visible edge), case
  12 mm thick (datasheet 12.1 mm). The model works in the order: sizes in cm against the watch, volume and weight,
  then nutrients. Without a visible watch it must not guess a scale and says so in `remarks`. The first photo is
  from above, camera parallel to the table; the second at about 45° (see "Side photo"). The former generic cues
  (plate ~26 cm, cutlery, hands, packaging) were removed on purpose. Why: on small meals the models overestimated
  carbs (benchmark 2026-12-03: Sonnet +6.9 g under 30 g), and the watch scale was never benchmarked.
  **No one-sided safety margin, Polish values, covered foods in full** (2026-12-14): with the watch scale, the
  estimates came out about 15% too low (real photos with reference values: -9%, -12%, -21% carbs; glucose after other
  meals agreed). Three causes in the prompt, fixed there instead of multiplying the result by 1.15: (1) the opening
  "Overestimating carbs is dangerous, so be careful" pulled every number down (before, the generic size cues pushed
  the other way and hid it); now both directions are called harmful and the most likely value is asked for. (2)
  "standard nutrition tables" gave US values (the bread was weighed right, 60 g, kcal within 3%, but counted 50 g
  carbs/100 g against about 54 on its label); now the values of products sold in Poland are asked for, with EU
  carbohydrates that already exclude fiber. (3) A food under a topping was weighed by its uncovered part (the same
  slice: 60 g bare, 45 g under paprykarz); now it counts in full, and a spread is a thin layer of a few grams (butter
  was put at 15 g instead of about 8 g).
  Benchmark on those 3 real photos (both photos, 4 models x 3 calls,
  [old](../benchmark-reports/2026-12-14_1827_real-watch-old-prompt.md) vs
  [new](../benchmark-reports/2026-12-14_1829_real-watch-new-prompt.md)): carb bias Sonnet -3.6 → -0.4 g, G3.6 Flash
  -8.6 → -6.6 g, G3.5 Lite -4.1 → -4.0 g, G3.7 Flash -6.0 → -5.8 g; the production answer -6.1 → -4.3 g. The Gemini
  models still weigh the bread low (about 50 g). One product only: collect more meals with reference values before
  changing the prompt again.
- **Label photo:** optional third image `labelPhoto`, which the user takes on purpose with the app's "Zdjęcie
  etykiety" button (meal photos are never labels), checked and scaled like the others ("Zdjęcie etykiety: …" when
  rejected). It is always the last image (`PhotoRequest.labelPhoto`), and only then does the user text announce it
  ("drugie/trzecie to etykieta (nie jedzenie)"); requests without it never mention labels. The system prompt tells
  two kinds apart: the label of a single product or meal (nutrition table, converted to the amount in the meal
  photo) and the label of a whole diet (catering plan: only the line of the meal in the photo, never the daily
  totals). A clearly read matching label beats a visual estimate; when unclear the model says so in remarks and
  uses its question. The user's description is sent with it as always.
- **Side photo:** optional second photo of the same meal from the side (`sidePhoto`), checked and scaled like the
  first. Every model gets both images, with the text "pierwsze z góry, drugie z boku"; the prompt tells it to use the
  side view for height and depth (rice piles, soup or drink level). The side photo is taken at about 45° above the
  table: the prompt says vertical sizes look shortened to about 0.71 (cos 45°), so real height = visible height / 0.71,
  and widths across the view are scaled by the watch's width. A rejected side photo rejects the request
  ("Zdjęcie z boku: …"). Two photos exceed nginx's default 1 MB body limit, so the proxy must allow more
  ([§7 Reverse proxy](07-deployment-view.md#reverse-proxy-nginx)).
- **Benchmark data** (`photo.capture.PhotoCaptureRecorder`, since 2026-12-13): when `ai.capture-dir`
  (`AI_CAPTURE_DIR`) is set, every estimate is saved to that directory on the server's local disk, for future benchmarks
  with real photos (the Nutrition5k set has no watch). Written in a separate thread after the answer is built; a
  failure is only logged and never changes the response. Layout: `images/original/<sha256>.jpg` (the upload as
  received) and `images/sent/<sha256>.jpg` (what the models got after scaling), named by their hash so the repeated
  rounds of one meal store a photo once; `prompts/<sha256>.txt` (the system prompt, one file per version);
  `requests.csv` (one row per request: time, requestId, note, the text sent next to the images, prompt hash, per photo
  the file names, sizes and bytes, stage 2 reason, flag, final carbs/kcal/fat/protein, extra-confirmation, questions,
  cost, message, `ref_carbs`, `ref_kcal`); `model_answers.csv` (one row per model asked: model id, stage, effort,
  status, error, latency, the parsed items with weights, totals, confidence, remarks, question, cost and the **raw
  answer** with the models' min/max ranges, also for rejected answers); `confirmed.csv` (what the user added with
  `POST /meal/custom?estimateRequestId=…`: name, carbs, kcal, fat, protein). `ref_carbs` / `ref_kcal` are the
  optional values the user types in the app ("Dodaj wartości", multipart `refCarbs` / `refKcal` of the estimate
  request): they are only saved, never sent to the models, and never used in the answer. CSV is UTF-8, RFC 4180
  quoting, CRLF. The photos and notes are personal data: keep the directory outside the repository and the webroot.
  Disk use is about the size of the uploaded photos (3-5 MB each from the phone).
  `script/benchmark/capture_to_labels.py <capture_dir> <out_dir>` turns the rows with `ref_carbs`/`ref_kcal` into a
  benchmark directory (`labels.csv` with `file,side_file,carbs_g,kcal,user_input`, the sent photos copied); the
  benchmark sends the `side_file` photo as the second image, as the app does. Keep `<out_dir>` outside the repository.
- **Questions:** the schema has a `question` field: one short Polish question when its answer would change the carbs
  by more than about 10 g (e.g. "Czy sos jest słodki?"), else "". The prompt allows at most one question, about the
  single biggest unknown, in a plain fixed form so the models word the same doubt alike. The model still gives its
  estimate. The response carries `questions` (at most 3) **only when the final flag is not 🟢**: when the models agree
  and are sure (also after an outlier was left out) a question would only delay a good result, so the questions
  of the models are dropped (2026-12-10; before, G3.5 Lite alone asked in about 10% of estimates, G3.7 Flash in 33%). The models do not see each other's questions, so
  `EstimateAggregator.questions` drops repeats by key words (lowercase, no diacritics, filler words removed, words cut
  to 4 letters; a question is a repeat when at least 60% of the key words of the shorter one appear in an earlier
  one). The app shows them, and when the user answers it sends the same photos again with the answers appended to the
  note ("Pytanie: … Odpowiedź: …") and `questionsAllowed=false`: the prompt then says "Nie zadawaj pytań" and that
  the "Pytanie/Odpowiedź" parts of the description are already settled (use the answers, do not repeat them), and the
  response has no questions, so there is at most one round of questions. Skipping them keeps the first estimate.
  Answering costs a second full estimate.
- **Answer:** per food a short Polish name (1-3 words), weight, and min/max of carbs, fat, protein and kcal. A range is
  reduced to its **rounded arithmetic mean**. Plus `confidence` (low/medium/high) and an optional remark.
- **Rejected answers** (the model counts as failed): not JSON, missing fields, negative values, a food over 3000 g or
  5000 kcal, no food found, or energy from macros (4·carbs + 9·fat + 4·protein) more than 1.5× the stated kcal (a sign
  of wrong carbs; less is allowed because of alcohol).
- **Message layout:** the flag line (`🟢 Zgodność modeli:`) is followed by the carbs and the kcal spread, each on its own
  line starting with `- `; the sum ends with three empty lines before the `🤖 Modele:` section.
- **Agreement flag and reasons:** the shared rules of §8.17. On a 🔴 spread the message lists each model's difference
  from the mean (carbs and kcal, in %) and, with 3+ models, marks the one furthest from the mean in carbs. Every flag
  other than 🟢 has a line `Powód: …` under the flag line. When **all** first-stage models are silent stage 2 is not
  asked and the estimate is rejected with `Powód: (2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy.`
- **Final values:** rounded mean of the models that answered. The food list shown is the one of the model whose carbs
  are closest to the mean (lists of different models do not match item by item).
- **Safety:** 🔴 does not block adding (the unmet quality requirement is shown with ⚠️), but the response sets
  `requiresExtraConfirmation` and the app asks "Na pewno dodać?". The same happens when only one model answered,
  carbs > 150 g (`ai.max-carbs`), kcal > 2000 (`ai.max-energy`), a model reports low confidence, or both stages were
  asked and at least 2 models were silent. When no model
  answered, `confirmable` is false.
- **Saving:** the estimate endpoint never saves anything. The app adds the confirmed meal through `POST /meal/custom`
  with carbs, energy, fat and protein (WBT comes from energy as for every custom meal with energy).
- **Tests:** model clients are tested against `MockWebServer`. `LiveEstimatorTest` calls the real APIs and runs only
  when `LIVE_AI_TEST` is set (costs a few cents).
- **Progress:** the client may send a `requestId` (letters, digits, `-`, up to 64) with the photo. While the models
  work, `GET /meal/photo/estimate/progress?requestId=…` returns `{total, answered, waitingFor: [model ids], done}`
  (a failed or timed-out model counts as answered), 404 for an unknown id. Kept in memory (`EstimateProgressTracker`)
  for 10 minutes, at most 100 estimates. The mobile app polls it every second and shows "Odpowiedzi modeli: 4/6 /
  Czekam na: claude-opus-5-5" under the spinner.
- **Benchmark:** `PhotoBenchmarkTest` measures accuracy on photos with known carbs/kcal and runs only when
  `PHOTO_BENCHMARK_DIR` is set. The directory holds the photos and `labels.csv` (columns `file,carbs_g,kcal`, others
  are ignored, plus the optional last column `user_input`: the user's description, sent like the app's note; empty =
  none, quoted if it contains a comma). It takes the first `PHOTO_BENCHMARK_MEALS` rows (default 40), runs the enabled
  models of `ai.models` (same `AI_*_ENABLED` switches) `PHOTO_BENCHMARK_REPEATS` times per meal (default 3), also
  scores the averaged answer (`AVG`), prints per model the carb error (g, %, bias, share > 10 g) and kcal error, and
  writes the calls to `PHOTO_BENCHMARK_OUT` (default `results.csv`).
  `script/benchmark/run_photo_benchmark.cmd [meals] [repeats] [photo_dir]` does the whole run: by default the first
  40 meals of `script/benchmark/test_meals_data_input/` (all 3,490 Nutrition5k dishes with an overhead photo: US cafeteria
  plates, 640×480; filled by `nutrition5k_download.py`, which keeps existing rows first, then the dishes usable for a
  carb test - at least 10 g carbs, kcal matching the macros - then the rest), asks for the test name (default
  `nutrition5k`) and before calling the paid APIs, runs the test, and `report.py` writes a dated report `docs/benchmark-reports/<yyyy-mm-dd_hhmm>_<test name>.md` (+ `.csv`
  with every call): how many meals were used (of how many, with how many notes), accuracy, the error per
  self-reported confidence (low/medium/high) and the average without low-confidence answers, cost per meal from the
  measured tokens and `script/benchmark/prices.csv`, answer time (avg/median/p90), and simulated combinations of
  models. Own photos with known carbs give the fairer result. Latest results:
  [2026-12-03 12:33, all 9 models](../benchmark-reports/2026-12-03_1233_nutrition5k.md),
  [2026-12-03 14:32, Opus + G3.7 + G3.6 with confidence](../benchmark-reports/2026-12-03_1432_nutrition5k.md).

## 8.12 Weekly glucose report

**Rule: every number is computed in Java; the model only interprets.** The agent never changes settings. Every hint
states its direction, size, number of samples and confidence, and the user decides.

- **When:** `WeeklyReportScheduler`, Sunday 18:00 Europe/Warsaw, if `report.enabled`. The period is the 7 days before
  the run. A date that already has a `SENT` / `SENT_WITHOUT_AI` row in `weekly_report` is skipped (redeploy, restart).
- **Data** (`ReportDataLoader`, one read per run): `report.history-days` = 90 days of CGM entries (`type=sgv`) and
  treatments (one day more, for insulin context) from Nightscout API v3, the profile store, `MealHistory`,
  `ProfileNote` and Nightscout `Note`/`Exercise` notes, `HealthRecord`, and the
  infusion set and sensor insertions (`injection.InjectionEvents`; a failure is shown as a data gap), `report.loop-days` = 28 days of AAPS loop results
  from `devicestatus` (only the `openaps.suggested` fields the report needs, via the v3 `fields` projection; a failure
  is tolerated and shown as a data gap) and the `wearable_daily` rows of the history. The Nightscout history starts on 2026-11-28, so
  the 28- and 90-day analyses fill in over the first months.
- **Profile:** the active profile at any moment comes from `Profile Switch` treatments (name without the AAPS suffix
  `(70%)`/`(2h)`, percentage, duration; 0 = permanent), else the store's default. The percentage multiplies basal and
  divides IC and ISF, as in AndroidAPS.
- **Insulin** (`InsulinDelivery`, 5-minute grid): planned basal from the profile, delivered basal from `Temp Basal`
  (`rate`, `durationInMilliseconds`; `PUMP_SUSPEND` = 0), boluses split into manual and SMB.
- **Meal episodes** (`MealEpisodeBuilder`): carb entries with `duration` 0 within 30 min form one meal. A calculator
  WBT entry (duration > 0, notes with `•` lines) is attached to the latest meal that started up to 3 h before. A
  repeated WBT upload (same carbs and notes within 3 h) is skipped. Foods come from `MealHistory` (±30 min) or are
  parsed from the notes (`1 sztuka pizza`, `1 mała kromka chleb`: the size word is skipped; photo notes `📷 …` (older ones `1 brak jednostki 📷 …`) without the `; Info od użytkownika`
  part). Carbs typed without a food (AAPS entries, `dodany ręcznie`) are kept as `unknownCarbs` and shown as
  "bez składu N g" next to the foods; such a meal has no full composition. Source: kalkulator / zdjęcie / AAPS.
  `extendedDelayMinutes` = WBT entry time − meal start (30 until 10.12.2026, 60 since). **WBT of a meal**
  (`MealEpisode.wbt()`) = its foods' WBT from `meal_history` (full, whatever part went to AAPS), else the WBT in the
  entry's note (`〰 eCarbs 60% z 4,1 WBT`), else extended carbs / 10.
- **Glucose metrics** (`GlucoseMetricsCalculator`): ranges < 54, 54-69, 70-180, 181-250, > 250 and TITR 70-140; mean,
  SD, CV, GMI = 3.31 + 0.02392·mean, GRI = 3.0·VLow + 2.4·Low + 1.6·VHigh + 0.8·High (zones A-E by 20), LBGI/HBGI,
  coverage; episodes < 70 / < 54 / > 250 of at least 15 min; per-day and per-hour stats, 4-week trend, insulin and
  carbs per day. Missing data gives `null` ("brak danych"), never 0.
- **Meal outcome** (`MealImpactAnalyzer`, 0-5 h after the start): start, peak rise and its time, late rise 3-5 h, min,
  hypo / > 250 in the window, insulin (bolus, SMB, basal above plan), pre-bolus; WBT, hypo in 0-6 h
  (`hypo6h`), AAPS COB at the first reading < 70 in 0-6 h (`cobAtLow`) and the highest COB in 0-6 h (`maxCob6h`).
  Extended carbs count as logged only for the part of their duration inside 5 h after their start. **Effective carbs** (as in
  Autotune) = insulin above planned basal × IC + ΔBG × IC / ISF. Meals less than 4 h apart form a block (max 12 h);
  the block's effective carbs are compared with its logged carbs: ratio = effective / logged. Above 1.3: probably more
  carbs than logged (or a big fat/protein effect). Below 0.7: fewer carbs than logged or too much insulin (hypo risk).
- **Foods:** only foods in at least 3 meals of the 90 days, in blocks of at most 2 meals. Median ratio (from meals
  where the food was eaten alone, if there are enough), % hyper and hypo, verdict "prawdopodobnie ~N% więcej/mniej
  węglowodanów…". Groups by window (śniadanie/obiad/kolacja/późno), 2-hour start, WBT (< 1, 1-2, > 2 WBT), size,
  kcal, GI, pre-bolus, snacking (< 2 h apart), source.
- **WBT calibration** (`WbtCalibrationAnalyzer`, AD-15): meals of the 28 days before `wbt-ecarbs.since` vs meals since,
  by WBT (≥ 1, 1-2, > 2, < 1): meals, % hypo in 6 h, median COB at that hypo, median highest COB, peak and late rise,
  loop insulin above plan, % > 250. Code signal only with ≥ 8 meals of ≥ 1 WBT under the current rules:
  - hypo in 6 h ≥ 20% and median COB at hypo ≥ 30 g → "zmniejszyć factor" (−0.1, at least `min-factor`);
  - hypo ≤ 10% and median late rise ≥ 60 mg/dl → "zwiększyć factor" (+0.1, at most `max-factor`);
  - else "bez zmian"; fewer meals → "za mało danych".
- **Model fit** (`EcarbsModelFitter`, last 28 days): fits `factor`, `per-wbt` and `low-carb` (§8.2) to what the meals
  needed. Meals are usually 1–5 h apart, so the unit is a **block**: meals less than 4 h apart, at most 12 h from the
  first to the last meal, window from 30 min before the first meal to 6 h after the last one (or the next block, at
  least 4 h after the last meal), at most 20 g carbs without composition. Effective carbs of the window as in Autotune
  (insulin above planned basal × IC + ΔBG × IC / ISF). **Observed factor** = `(effective − carbs × r) / (WBT × 10)`,
  limited to −1…2; `r` = median effective / logged of blocks without WBT (≥ 5 blocks, else 1), so an IC error is not
  taken for fat/protein. It does not depend on what was sent: too much eCarbs → too much loop insulin → glucose falls,
  which lowers the result. The model terms of a block are the WBT-weighted mean over its meals. **Fit**: least squares
  with Huber weights (k = 1.345, scale = 1.4826 × MAD, at least 0.05); the current values count as 10 blocks that behave
  exactly as the model (at 1, 2, 4 WBT with `carb-ref` g carbs and 2 WBT without carbs). **Suggestion** from 12 blocks
  (25+ = "wysoka" confidence) when the fitted value differs by at least 0.05 (factor), 0.02 (per-wbt), 0.05
  (low-carb); one week moves at most 0.1, 0.025, 0.05; limits factor `min-factor`–`max-factor`, per-wbt −0.05…0.15,
  low-carb 0…0.3. The table also shows observed vs current model (medians) by WBT (1–2, 2–4, > 4) and carbs (< 15,
  15–40, > 40 g) of the block, to see whether the shape fits.
  - With 12+ blocks the fit replaces the late-rise rule: signal "dopasować model" with its keys, or "bez zmian".
  - "zmniejszyć factor" (hypos with high COB) always wins: `factor` −0.1 and `max-factor` −0.1, other parameters only
    if the fit lowers them.

  The agent gets the signal in the summary (`wbtDoAaps`, with `dopasowanie`) and the tables through
  `get_wbt_calibration`. It proposes changes as `application.yml` keys (`wbt-ecarbs.factor: 0.5 → 0.4`,
  `wbt-ecarbs.per-wbt: 0.05 → 0.075`, area "WBT (eCarbs)") and settles them in `progress`. The e-mail shows, under
  "Pora i sposób jedzenia": the verdict first (the suggestion in words and percent, the keys below it), a plain-words
  reason, one before → after row per WBT group (each value green when better, red when worse; verdict "lepiej" /
  "gorzej" / "mieszany" from the hypo share, ±5 points, and the 3–6 h rise, ±15 mg/dl; under 5 meals on a side: no
  verdict). The fit table and the bands (groups of 3+ blocks, values in percent, "pasują" within 0.1) appear only from
  `minMeals` blocks; below it one line says so and, with "zmniejszyć factor", that the suggestion comes from the hypo
  rule, not from the fit. The rules text is a small footnote.
- **Hypo treatments** (`MealImpactAnalyzer.isHypoTreatment`): a meal with a reading below 70 mg/dl from 30 min before
  to 10 min after its start is food eaten to lift a low, whatever its size. It is not a meal outcome, so it is left out
  of every meal group, food verdict, settings signal, WBT and dose calibration; the eCarbs fitter skips its block. Its
  carbs still count in the block's logged carbs (the next meal's effective carbs stay right) and in daily carbs. The
  summary has `leczenieHipo` (count and grams this week, median grams and median glucose 1 h later: > 180 =
  overtreatment); `get_meal_timing_analysis` lists them and the e-mail shows the last 10 under "Pora i sposób
  jedzenia".
- **Snack signals** (`SnackSignalAnalyzer`, last 28 days, AD-24): valid carbs entries whose note starts with
  `przekąska (sygnał z zegarka)`: count per grams; hypo = a reading < 70 within 4 h after a signal, per signal; the
  effective / logged carbs ratio only for blocks (meals < 4 h apart) where signals are at least half of the logged
  carbs, since a block cannot be split. Code signals: from 10 signals hypo > 10% → lower the grams by 5 g (stop rule);
  else from 5 such blocks median ratio > 1.3 → raise by 5 g (not above the 3rd quartile of logged snacks), < 0.7 →
  lower; else "za mało danych". From 10 such blocks it also proposes `snack-signal.eaten-share` = the 20th percentile
  of the ratio (0.3–0.8), when it differs from the current one by at least 0.1. The grams are constants in the watch app, so a change means rebuilding it. The agent
  gets `sygnalyPrzekasekZZegarka` in the summary (only when there were signals); the e-mail shows the section
  "Sygnały przekąsek z zegarka" after the meal dose calibration.
- **Meal dose calibration** (`BolusCalibrationAnalyzer`, last 28 days, rows of `meal_bolus`). Each dose is matched to
  the meal starting 30 min before to 10 min after it (several submissions of one meal are summed). Per meal window,
  from 8 meals: hypo in 5 h ≥ 15% or median effective/logged carbs < 0.8 → `meal-bolus.fraction-<window>` −0.05;
  hypo ≤ 5%, median peak rise ≥ 60 mg/dl and ratio ≥ 1 → +0.05; limits 0.6–1.0. `iob-weight` is no longer tuned
  (the balance, AD-20, needs 1.0; before 15.12.2026 it compared meals with free IOB > 1 U against the rest). Activity (`meal_bolus.steps`, `activity_factor`): meals with a reduced dose vs meals
  with steps known and no reduction (from 5 and 8): 15+ points more hypos → `activity-factor-low` and `-high` −0.05
  (down to 0.5); no more hypos and a 20+ mg/dl higher peak → +0.05 (up to 1.0); meals with 1000 steps up to
  `steps-low` with 15+ points more hypos than meals under 1000 steps → `steps-low` −500 (down to 1000). Since
  18.12.2026 a bolus given after the check after a big meal (AD-23) falls in the 5 h window too and lowers the peak
  rise of its meal; `meal_follow_up` (`notified`, `dose`) tells those meals apart. The agent gets `dawkaDoPosilku` in the summary (formula, counts, proposals) and the
  tables plus the last 20 meals through `get_bolus_calibration`; proposals go through `weeklyChange` as
  `application.yml` keys (`meal-bolus.fraction-lunch: 0.9 → 0.85`, area "Dawka do posiłku"). The e-mail shows,
  under "Pora i sposób jedzenia", the verdict first (e.g. "mniejsza część dawki 90% → 85%: obiad, kolacja"), one row per
  meal window with the fraction in percent, and the formula as a small footnote; the IOB weight only when it applies,
  and the steps table only when the activity signal has enough meals. `report.aaps.meal-bolus` describes the formula with its start date.
- **Settings signals** (`SettingsSignalsCalculator`, last 28 days), per clock hour because AAPS sets basal, IC, ISF
  and target in 1-hour slots. The hint of hour h pools the samples of h−1, h and h+1; consecutive hours with the same
  direction merge into one range (`08:00-10:00`: change = median, confidence = weakest hour). The 24 rows
  (`ustawieniaGodzinowo`) also hold the profile of the last day, the glucose percentiles, % < 70 / > 180 and the
  loop's autosens and ISF ratio of the hour itself. Details: [raporty.md](../raporty.md).
  - *Basal:* only fasting hours (no carbs in the 4 h before, no extended carbs running, no manual bolus in 4 h, no
    temporary target). Per hour (pooled): median delivered / planned basal and glucose drift. Above 115% (or above 105%
    and rising > 10 mg/dl/h) → "zwiększyć"; below 85% (or below 95% and falling) → "zmniejszyć". Size = half the
    excess + 0.3 × drift, at most 20%.
  - *IC:* median ratio of the meal blocks (up to 3 meals) starting in the pooled hours. Above 1.15 → lower IC, below 0.85 → raise IC, at
    most 20%.
  - *ISF:* manual corrections with no carbs 3 h before and 4 h after: observed drop per unit / profile ISF, whole
    day. With Dynamic ISF on (seen in `devicestatus`) there is no ISF signal, only "nie dotyczy (Dynamic ISF)": the
    profile ISF is only a fallback, so the lever is `ApsDynIsfAdjustmentFactor`, the profile % or the target.
  - *Target:* % < 70 ≥ 4% → raise by 10 mg/dl; % < 70 < 1%, % > 180 > 25% and median > target middle + 30 → lower
    by 10 mg/dl, not below 80.
  - Fewer than 5 samples → "brak danych"; 10 or more → high confidence. Also the dawn rise (3:00 → 7:00).
- **Loop state** (`LoopState`, `LoopStateAnalyzer`, last 28 days): per AAPS loop run the autosens
  `sensitivityRatio` and the ISF the loop used (`variable_sens` with Dynamic ISF, else the last number after `ISF:` in
  `reason`), divided by the profile ISF at that moment. Median, 10/90th percentile, % of runs ≥ 1.1 / ≤ 0.9, 1-hour
  blocks (shown from 24 runs), the last 14 days. Signals: autosens median ≥ 1.1 over at least 7 days → profile too
  weak, ≤ 0.9 → too strong; used/profile ISF < 0.85 or > 1.15 → the loop keeps lowering / raising ISF (with Dynamic
  ISF: or its factor is off). At most 20%, 14+ days = medium confidence. They sit next to the basal/IC/ISF signals in
  the e-mail.
  The same runs also give IOB (`openaps.iob.iob`), basal IOB (`openaps.iob.basaliob`), insulin activity
  (`openaps.iob.activity`, shown in U/h), COB (`suggested.COB`), deviation and BGI (`Dev:` / `BGI:` in `reason`),
  `eventualBG`, `insulinReq` and the pump/loop status (`pump.status.status`). AAPS uploads every run twice (before and
  after enactment, same `suggested.timestamp`), so states are deduplicated by time, keeping the later upload.
  Status-only documents (no `suggested`, e.g. "Pętla wstrzymana") count only for the status shares. Aggregated per
  period, clock hour (from 24 runs) and day. A "fasting" run has no COB and under 0.5 U of non-basal IOB; per clock hour
  with at least 36 fasting runs (and 7+ loop days): basal IOB < 0 in ≥ 60% with a negative median → "baza za wysoka",
  deviation > 0 in ≥ 60% with median ≥ 1 → "baza za słaba", ≤ −1 the other way → "baza za mocna"; neighbouring hours
  with the same direction are joined. A day with the closed loop under 90% of status documents is flagged.
  `ReportData.loopAt` (nearest run within 10 min, preferring the one before) gives IOB/COB at meal starts
  (`MealOutcome.iobStart/cobStart`) and around hypo/hyper events (`get_glucose_events`).
- **Profile and AAPS settings:** the profile comes from the newest `Profile Switch` treatment (`profileJson`, with
  `percentage` and `timeshift` applied; the Nightscout profile store only as a fallback), the insulin (label, DIA,
  peak, concentration) from its `icfg` (`InsulinConfig`). AAPS preferences Nightscout does not store are in
  `report.aaps`: keys are AAPS 4.0.0 preference names, described by the catalog `AapsSettings.CATALOG` (meaning, unit,
  AAPS default; empty = "nie podano"). The automations are not there: AAPS does not send them to Nightscout, so the
  user enters them in the "Automatyzacje" tile (§8.14a). `report.aaps-version` (4.0.0) gives the agent links to the AndroidAPS source
  of that version. `AapsReleaseChecker` (weekly report only) asks GitHub for the latest stable release; when it is newer
  the agent gets `nowaWersja` in `<aaps>`, reads the release notes and answers in `aapsUpdate` whether anything must
  change, and the mail shows a notice (also without AI). When an earlier sent report already assessed the same
  current/latest pair, `nowaWersja.ocenaZPoprzedniegoRaportu` carries its `aapsUpdate` and the agent reuses it
  instead of fetching the notes again.
- **Watch data** (`WearableDaily`, `WearableAnalyzer`): days sent by the phone app from Health Connect
  (`POST /wearable-daily`, see [§3](03-context-and-scope.md)), plus a nightly copy from Home Assistant (AD-17,
  `HomeAssistantWearableSync`, 00:20, yesterday): the companion app's Health Connect sensors
  (`home-assistant.health-prefix`) give steps, distance and floors (last report of the day's running total), hourly
  steps (increments) and heart rate (mean/min/max of the readings), the day's mean heart rate, the night ending before
  14:00 (start, end, deep/light/REM, asleep = their sum), and resting heart rate, body fat, weight, SpO2 and blood
  pressure only when measured that day. It fills only empty fields, so the phone app's values win; HA keeps about 10
  days, so a missed night is repeated with `POST /wearable-daily/home-assistant?date=` (`GET` shows the day unsaved). Averages of the week, the week before and 28 days
  (only days with the value): also bedtime and wake time of the night's longest sleep (averaged as minutes from noon,
  so 23:40 and 00:30 give 00:05), bedtime SD in minutes (from 3 nights), deep/REM minutes, night SpO2 (mean, and the
  lowest reading of the period) and distance; from Samsung Health (Samsung Health Data SDK on the phone) also sleep score, energy score, active time, active calories and floors (means; sleep and energy score also as day factors, low = own lower quartile). Steps, heart rate and active minutes per clock hour (`WearableHour`, from the phone app version of
  December 2026; real hourly steps and active minutes come from the Samsung Health Data SDK, because Samsung Health
  writes steps to Health Connect as one record per day) feed the hourly rows of `get_day_details` and `ActivityByHour` (`get_activity_by_hour` in both
  reports: means by hour of day and by weekday; an hour without a step entry on a day with hourly data counts as 0; a day whose 24 hourly step values are all equal is a daily total that Health Connect spread evenly, so it is left out of the hourly step figures and the heart rate is the only hourly signal then). The 28-day blood pressure from at least 3 days goes into the cardiovascular risk when
  there is no lab value of the last 18 months, else it is shown next to it.
- **Factors** (`FactorAnalyzer`, 90 days): day features (site day/area/problem, sensor day, reservoir age, weekend,
  carbs, WBT (> 4 / up to 4 WBT a day), alcohol/illness/stress words in notes and foods, exercise, late dinner after 21:00, profile %; from the
  watch: steps by personal quartile, exercise minutes, sleep of the night before < 6 / 6-8 / > 8 h, bedtime more than
  1 h from the personal median, deep and REM sleep and night SpO2 in the personal lowest quartile, resting heart
  rate ≥ median + 5; watch cut-offs need 8 days; "gorszy dzień (samopoczucie)" tak/nie for days of weeks with a
  wellbeing check-in, §8.15) against
  day TIR/mean/CV, night 0-6 TBR/mean and fasting glucose 6-7. Difference of means with a 95% bootstrap interval
  (fixed seed). "Istotne" when both groups have at least 5 days and the interval excludes 0. Associations, not causes.
- **Risk** (`RiskAssessmentCalculator`): qualitative niskie / umiarkowane / podwyższone per area, from GMI/HbA1c, TIR,
  eGFR/UACR, LDL, blood pressure, age, diabetes duration, smoking, time < 54 and LBGI (rules and sources in the class
  Javadoc). A diagnosed hypertension in `report.patient.conditions` counts as one cardiovascular factor (whatever
  the last measurement); fatty liver is listed as context, not counted. The conditions also go to the agent, which
  takes them into account in diet tips and recommended checks. No percentages.
- **Check due dates** (one rule for the weekly and the monthly report, `PreventiveCareCalendar.due`): the due date is
  the last entry + `HealthRecordType.intervalMonths` (HbA1c 6, most others 12). Status: never entered / overdue (due
  date passed) / soon (within 60 days) / current. The weekly `ryzyko.latestResults` carries `date`, `dueDate` and
  `status` per check; `overdueChecks`, `missingChecks` (core checks never entered) and `notDueChecks` (current) list
  them. Both prompts forbid recommending a check that is current, and ask for the date of the last result when
  reminding.
- **Lab visit** (`LabVisitPlanner`, weekly `ryzyko.labVisit`, monthly `labVisit`): lab tests are recommended as one
  package per visit, not one by one. `HealthRecordType.getKind()` splits the catalog into LAB (blood and urine
  tests), HOME (blood pressure, weight, waist) and EXAM (eye, foot); only LAB tests the form offers now are
  planned. Next visit = the earliest due date (never done = today), but not earlier than
  `MIN_LAB_INTERVAL_MONTHS` (6) after the last lab result of any type. 6 months is only the shortest gap between two
  visits (the user's choice): each test keeps its own `intervalMonths`, so a visit comes when something is due, not
  every 6 months. An overdue test can wait for the package when another lab test was done recently. The package
  holds every tracked lab test that is overdue, never done, or due before the visit after that (next visit + 6
  months). **Supplement checks:** the checking lab of an active supplement (`SupplementSafety`: vitamin D →
  `VITAMIN_D`, iron → `FERRITIN`, B12 → `VITAMIN_B12`, folate, magnesium, omega-3 index) is tracked even when the
  form does not offer it, due `SUPPLEMENT_CHECK_MONTHS` (3) after the start when there is no result since about then
  (reason "kontrola suplementacji: …"). Status teraz / wkrótce (60 days) / zaplanowana. Both prompts allow lab tests
  only as this package, and none before its date; the monthly prompt asks for a test only when it is really needed.
  Both e-mails show it in one line.
- **Data gaps** (`DataCompletenessAnalyzer`): CGM coverage, days without meals, meals without composition, rises of
  at least 60 mg/dl within 90 min with no meal (reported from the last low point before the peak), site changes
  missing in the localizator, missing lab results, days with watch data, unreadable devicestatus.
- **Agent** (`ReportAgent`): `report.model` (Claude Opus 5.5), `report.effort` (high), adaptive thinking (model
  default), `max-tokens` 20000, own tool loop of at most `max-turns` = 15 calls. The first message (stored in
  `weekly_report.first_message`) starts with the daily profile chart (PNG), then the data in XML tags: `<pacjent>` (with the medicines and supplements taken now from the "Suplementy i leki"
  tile),
  `<aaps>` (version, source links, the described `report.aaps`, `automatyzacje` from the "Automatyzacje" tile), `<kalkulator>` (the calculator's public repository and raw links, `CalculatorSources`, as in §8.13), `<poprzedni_raport>` (the last sent report's actions,
  progress and settings hints), `<odpowiedzi>` (its questions with the answers), `<juz_mowilem>` (diet and lifestyle
  tips of the last 2 reports), `<raport_miesieczny>` (§8.13: summary, actions, lesson titles, doctor topics),
  `<samopoczucie>` (the wellbeing check-in, §8.15) and
  `<podsumowanie>` (the summary JSON), and ends with the task. Besides its own tools the agent has the server tools
  web search (3 uses) and web fetch (4 uses), limited to github.com, raw.githubusercontent.com and
  androidaps.readthedocs.io, to read the AndroidAPS source when a setting is unclear or the calculator's code when a conclusion depends on how it computes. 13 tools (`ReportTools`, not `strict`: 13 strict tools next to the output schema exceed the API's
  compiled grammar limit, 400 "compiled grammar is too large"; bad input falls back to defaults or `is_error`) return details
  from the same data: day details, hourly pattern, meal outcomes, food impact, timing, factors, glucose events with
  3 h context, settings signals, loop state, watch data per day with the day's glucose, risk, notes, previous reports
  (the agent's memory). A failing tool returns `is_error`. After call 14 the
  tool results ask for the final answer; call 15 has `tool_choice: none`. The answer is structured output (the
  `AiAnalysis` JSON schema). The system prompt (`ReportPrompt`, cached) has the safety rules: changes of ±10-20% at
  most, sample counts, correlation is not cause, hypos first, no diagnoses, see a diabetologist when worried – and
  the reader-first rules shared with the monthly report: the summary starts with what went well, then the biggest
  risk and one focus; `weeklyChange` = exactly one settings change for the week (area, where: AAPS profile hours
  or an `application.yml` key, current → new, why, what the next report checks), chosen from all settings signals,
  hypos first, then the biggest and best-sampled problem; one per week so the next report can judge it, settled in
  `progress`, and no second change in the same area while the previous one is still unclear; `setting` "brak zmiany"
  when none is warranted; `actions` = at most 3 measurable "if/when X, then Y" actions picked from all findings (the other
  lists are details); `progress` scores the previous reports' actions and settings hints (lepiej / bez zmian / gorzej
  / brak danych; replaced the free-text `followUp`); at most 1-2 things urgent, at most 3 questions, technical terms
  explained briefly and targets with their source. The server-side fallback beta handles refusals.
- **Cost:** from the returned token usage and `report.*-usd-per-mtok`; shown in the footer and stored. About
  $0.3-1 per report.
- **Failures:** agent error, refusal, cut-off or invalid JSON → the mail still goes out with the statistics and the
  reason (`SENT_WITHOUT_AI`); no Home Assistant notification. Nightscout or SMTP failure → `FAILED` row, log only.
- **E-mail** (`ReportHtmlRenderer`, `ReportMailSender`): HTML with inline CSS, all text escaped, the chart as the
  inline image `cid:profile`. Subject `Raport glikemii <from> – <to>: TIR 74% (↑3)`. Sections: "Zmiana w ustawieniach na
  ten tydzień" (the weekly change, first, highlighted), summary, "Co zrobić w tym tygodniu" (the actions, highlighted), "Postępy względem poprzednich raportów" (table with ⬆️ ➡️ ⬇️ ❔), tiles with
  the change against the previous week, range bar, daily profile, 4-week trend, days, settings (with loop state),
  meals and foods, timing, factors, watch (week / previous week / 28 days), risk and overdue checks, data gaps, diet
  and other tips, observations, questions, disclaimer and cost.
- **Preview:** `GET /report/weekly/preview` renders the same report without AI and without mail (free).
- **Answers to the report's questions** (`ReportAnswerService`): `GET /report/questions` returns the
  `questionsForUser` of the latest `SENT` weekly report with the answers so far (top level: `reportId`, `reportDate`,
  `items`; empty without one) and of the latest `SENT` monthly health report (`monthly`: `reportId`, `title`
  "Przegląd zdrowia: listopad 2026", `items`; null without one or without questions); 204 when there is neither.
  `POST /report/{reportId}/answers` with `[{question, answer}]` replaces the answers of that weekly or monthly report
  (found by id; only the report's own questions, blank answers dropped, at most 1000 characters each) and returns
  `{reportId, title, items}`. They are stored in `weekly_report.answers_json` / `monthly_health_report.answers_json`
  (§8.13: the next monthly report's first message lists them, and `get_previous_monthly` returns them). The next
  report's first message lists the previous report's questions with the answers (`null` = not answered), and
  `get_previous_reports` returns them too; the prompt tells the agent to use them and not to ask answered
  questions again. Both e-mails point to the web tile "Pytania z raportu 💬" (`/calc/report/questions`), which shows
  one group per report ("Raport tygodniowy z …", "Przegląd zdrowia: …"), each saved separately after the client-side
  PIN.
- **Manual run:** `POST /report/weekly/send` runs the Sunday job now for the last 7 days (paid AI call, mail,
  stored row) in a background thread and answers 202 at once (a run takes minutes; Cloudflare cuts requests
  after 100 s). 409 when today's report was already sent or a run is in progress. Scheduled and manual runs
  share one in-progress guard, so they never run at the same time.
  Both stop before the paid AI call when the mail is not configured (`REPORT_MAIL_TO`, `REPORT_MAIL_USERNAME`) or
  the SMTP login fails (wrong app password);
  the manual run then answers 503. Environment variables are read when Tomcat starts: after adding them, restart
  Tomcat (a WAR redeploy is not enough).
- **Lab results:** `POST /health-record` with JSON `{"type":"HBA1C","value":6.8,"date":"2026-11-20","note":"…"}`
  (types in the `HealthRecordType` catalog; `EYE_EXAM` and `FOOT_EXAM` without a value). Each catalog type is stored
  in one unit, its default unit. `unit` may be that unit (or empty) or an alternative from `HealthRecordUnits` (e.g.
  magnesium mg/dl or mmol/l, LDL mg/dl or mmol/l, HbA1c % or mmol/mol); an alternative is converted to the stored unit
  and rounded to 2 decimal places before saving. Matching ignores case, spaces and µ/μ/u. Any other unit is rejected
  (400 "Nieznana jednostka … Dozwolone: …"). The converted value must be within the type's `min`/`max` (400
  otherwise). **Bounds:** when the lab gives only a bound (eGFR ">90", UACR "<3"), `qualifier` is `">"` or `"<"` and
  `value` is the bound (400 for any other qualifier or a qualifier without `value`). The analyzers use the bound as the
  number; the AI sees the bound as such (`wynikZLaboratorium` in `get_health_records`, `qualifier` in the risk
  assessment's `latestResults` and `nutrition.nutrientLabs`, `textValue` ">90" in `nutrition.customRecords`). Each
  record also stores `createdAt` (when it was entered; null for older records). A `BP_SYS` / `BP_DIA` record also
  gets `partOfDay` (from the time of saving, Europe/Warsaw), passed to the reports. **Tests outside the catalog:** `type` `CUSTOM` with `name` (required, at
  most 80 characters) and a number `value` or a text `textValue` (e.g. urine colour "słomkowy", at most 200), free
  `unit`. They are not added to the catalog, the offered checks or the lab visit; only the monthly agent sees them
  (`nutrition.customRecords`, `get_health_records`). A `CUSTOM` request with a number whose `name` is a catalog test
  (code, label or alias such as "MCV", "HGB", "płytki krwi"; `HealthRecordType.fromCustomName`) is saved as that
  catalog type instead, so the report sees it (`HealthRecordController.reclassify`). `textValue` is rejected for catalog types. `GET /health-record`
  lists them newest first (`id`, `type`, Polish `label` – the user's name for `CUSTOM` –, `value`, `unit`, `date` as
  YYYY-MM-DD, `note`, `name`, `textValue`, `qualifier`); `DELETE /health-record/{id}` removes one (204, 404 when unknown).
  The web UI (`diabetes-calculator-web`, tile "Wyniki badań 🩺", `/calc/health`) posts this after the same
  client-side PIN as food DB changes (a guard against accidental entries, not security: the backend does not
  check it); blood pressure is one form entry sent as `BP_SYS` + `BP_DIA`. The statistics page ("Statystyki")
  shows the history table; deleting a row asks for the same PIN.
- **Checks offered by the form** (`HealthRecordTypeService`, `GET /health-record/types`): the report agent returns
  `checksToRecord` (`[{type, reason}]`), the complete current list of checks to track. `type` is a JSON-schema enum of
  the catalog codes (`BP` stands for `BP_SYS` + `BP_DIA`), so the agent can only pick known checks; the prompt lists
  the catalog with Polish labels. The recommended checks (`currentTypes()`) come from the latest of the last 4 `SENT`
  reports that has `checksToRecord`, with HbA1c always added; without such a report they are the types listed by
  default. The endpoint (`formTypes()`) returns **every catalog check** – the recommended ones first (catalog order,
  `recommended: true`, with the report's `reason`), then the rest of the catalog (`recommended: false`) – each with
  `type`, `label`, `unit`, `min`/`max` (validation range in `unit`), `valueRequired`, `pressure`, `reason`,
  `recommended`, `custom` and `units` (accepted units, the stored one first; the form offers a unit picker when there
  is more than one), so anything in "Katalog badań" can be recorded, and last the entry `CUSTOM` ("Inne badanie (spoza
  katalogu)", `custom: true`). The web form groups them under "Zalecane w raporcie", "Pozostałe badania z katalogu"
  and "Inne". **A recommended check already done leaves the recommended group** in the form (it stays in
  `currentTypes()`, so the reports are unaffected): **the interval always applies** – a check (picked by a report or
  not) is done until the type's interval since its last result has passed (`HealthRecordType.nextDue`: the catalog's
  `intervalMonths`, at least 6 months (`MIN_LAB_INTERVAL_MONTHS`) for a lab test, a week for weight; never entered =
  due), so a report cannot bring a check back early (e.g. a control ferritin after 3 months). After the interval, a
  check picked by a report is done by a result dated on or after the report's day, or entered (`createdAt`) after the
  report with a date in the last 6 months. Only blood pressure
  (`HealthRecordType.isFrequent()`) always stays recommended. The latest `SENT` monthly report's `nutrition.testsToDo`, if it was sent within 62 days, are added to
  the recommended checks with the reason "przegląd zdrowia: …" (the weekly reason wins for a check both ask for),
  so they also enter the lab visit. The monthly report's check-up calendar uses only the recommended ones. The catalog tier decides this: `CORE` (standard diabetes set, recommended by default and reported as missing
  when never entered), `STANDARD` (HDL, TG, TSH: recommended by default, not reported as missing), `EXTRA` (waist, liver
  enzymes, creatinine, vitamin D, FT4, total cholesterol, celiac antibodies, anti-TPO, ferritin, hemoglobin, MCV,
  platelets, vitamin B12, folate, magnesium (mg/dl), potassium, omega-3 index: recommended only when a report picks
  them). Saving works for every catalog type, offered or not. A new catalog check needs a new enum value.
  Hibernate created `health_record.type` with a `CHECK` constraint listing the enum values of that time, and
  `ddl-auto: update` never updates it; `config.SchemaFixes` drops it at every start (`ALTER TABLE IF EXISTS
  health_record DROP CONSTRAINT IF EXISTS health_record_type_check`, safe to repeat), so new values save.
- **Check catalog** (`GET /health-record/catalog`, `HealthRecordTypeService.catalog()`): every catalog check (`BP`
  once) with `type`, `label`, `unit` (null for exams), `frequency` and `description`, in catalog order. Because the
  agent can only pick catalog codes, this is the complete list of checks a report can ever ask for; a new check
  appears there as soon as its enum value is added. `frequency` is Polish, recommended and minimum (e.g. "zalecane co
  3 miesiące, minimalnie co 6"; home blood pressure, weight and waist after ESC 2024 / PTD 2026, labs matching
  `intervalMonths`); `description` says in one or two Polish sentences what the check is and why it matters. The web
  page "Wyniki badań" shows it as the table "Katalog badań" under "Zapisz wynik" (columns: Badanie, Jak często, Co to
  jest i po co).

## 8.13 Monthly health report

"Przegląd zdrowia": the wider picture next to the weekly glucose report. Same rules as §8.12: **every number and every
area status is computed in Java; the model only interprets**, never diagnoses, and the mail goes out without the AI
part when it fails.

- **When:** `MonthlyHealthReportScheduler`, cron `0 0 19 1-7 * SUN` Europe/Warsaw (Spring needs both day fields to
  match, so this is the first Sunday of the month, an hour after the weekly report), if `report.monthly-enabled`. The
  period is the previous calendar month (`HealthPeriod`); the previous period for the trend is the month before it.
  `POST /report/monthly/send` runs it now in the background (202; 409 when the period is sent with the AI part or a
  run is on – a period sent without the AI part, e.g. after a cut-off answer, can be run again by hand; 503
  when the mail does not work), for `?month=YYYY-MM` or, without it, the last 30 days (previous period: the 30 days
  before). `GET /report/monthly/preview[?month=YYYY-MM]` renders the numbers without AI and without mail (free). One
  `SENT` / `SENT_WITHOUT_AI` row per period in `monthly_health_report`; mail checked before the paid AI call.
- **Data** (`HealthDataLoader`): the weekly report's `ReportDataLoader.load` up to the period end (glucose, meals, loop
  states, notes), `wearable_daily` of the 180 days up to the period end (personal baselines), all lab results, the
  weekly reports (`SENT` / `SENT_WITHOUT_AI`, oldest first) of the last 12 weeks up to the period end (at least the
  whole period; the mail lists only those within the period), up to 12 earlier monthly reports, and the checks the
  lab form offers now (`HealthRecordTypeService`), every supplement and medication period and the decisions on
  earlier supplement recommendations (§8.14).
- **Areas** (`report.health`, one analyzer each; status 🟢 good / 🟡 attention / 🔴 concern / ⚪ no data):
  - *Diabetes:* `GlucoseMetrics` of the period and the previous one. Concern: TIR < 50%, < 70 over 8% or < 54 over
    2%; attention: TIR < 70%, < 70 over 4% or < 54 over 1%.
  - *Sleep* (`SleepAnalyzer`): mean length, % of nights < 6 h, bed/wake time and bedtime SD (from
    `WearableAnalyzer.period`), weekend minus weekday wake time (2 nights each), deep/REM minutes and share, awake
    minutes, night SpO2, nights with a hypo at 00-06 and the sleep on them. Concern: mean < 6 h or > 40% short
    nights; attention: mean < 7 h, bedtime SD > 60 min or weekend shift > 90 min.
  - *Recovery* (`RecoveryAnalyzer`): resting heart rate against the median of the watch history (8+ days),
    autosens day median, early-warning days = resting heart rate ≥ baseline + 5 and autosens ≥ 1.1 on the same day.
    Attention: 2+ warning days or the period mean ≥ baseline + 5.
  - *Activity* (`ActivityAnalyzer`): only worn days (steps > 0); exercise minutes per week = sum × 7 / worn days
    against WHO 150; active days (30+ min or 8000+ steps); distance. Without any exercise session the steps decide
    (8000 / 5000).
  - *Body* (`BodyAnalyzer`): weight per date (watch scale, the lab form wins on the same date), change in the period,
    BMI (height **hard-coded** to the owner's 175 cm in `report.patient.height-cm`, `application.yml`), body fat, latest waist; kcal and protein per day from calculator
    meals with full composition (marked as an underestimate). Men: concern at body fat ≥ 25%, waist ≥ 102 cm or BMI
    ≥ 30; attention at ≥ 20%, ≥ 94 cm, ≥ 25 or a gain over 1 kg.
  - *Blood pressure* (`BloodPressureAnalyzer`): per date from the watch and the lab form (form wins), ESC 2024 home
    classes (< 120/70 normal, < 135/85 elevated, else hypertension). Concern ≥ 135/85, attention ≥ 130/80 (above
    the diabetes target 120-129); no readings with a diagnosed hypertension = attention. ESC home protocol as far as
    one reading per date allows: the first day of a series of 4+ days is left out, fewer than 3 days is indicative
    only (never concern, at most attention) and `protocol` tells the series length against the 7 days ESC asks for.
  - *Check-ups* (`PreventiveCareCalendar`): for each check the form offers, last entry, due date
    (`intervalMonths`), status never / overdue / soon (60 days) / current (rule shared with the weekly report, see
    "Check due dates"), plus the next lab visit (`LabVisitPlanner`). Attention at 1-2 never-or-overdue,
    concern at 3+.
  - *Wellbeing* (`WellbeingAnalyzer`, §8.15): check-ins whose week overlaps the period. None → no data; a week
    with WHO-5 ≤ 28 or mean < 50 → concern; mean < 60, stress mean ≥ 7 or the same distress source in at least half
    of the weeks → attention; fewer than 2 weeks → at most attention ("orientacyjnie").
  The scorecard headline of each area holds its key number; `dataNotes` list what limits the picture (watch history,
  CGM coverage, no HRV / skin temperature in Health Connect).
- **Agent:** `AgentLoop<HealthAnalysis>` (the weekly loop, generalised) with its own limits from `report.monthly.*`
  (`ReportProperties.forMonthly()`: effort `high` – an A/B on 2026-12-08 gave the same content as `xhigh` for $1.39 instead of $2.30 – 64k max tokens, 20 turns, 900 s timeout; same model and prices;
  thinking counts toward max tokens and 32k was cut off at `xhigh`, so every agent call – weekly too – is streamed
  and collected with the SDK's `MessageAccumulator`, which large max tokens require)
  and `HealthReportPrompt`. **All text of the mail apart from the numbers is written by the agent; there is no fixed
  advice in the code and no fallback text** – without the AI the mail says "brak informacji – analiza AI niedostępna".
  It reads the weekly reports of the last `report.monthly.weekly-history-weeks` (12) weeks with the user's answers
  and up to `report.monthly.previous-monthly` (12) earlier monthly reports (their scorecard and analysis; only
  reports that end before the period starts, one per period, newest period first). 10 tools
  (`HealthReportTools`):
  - `get_daily_data(days)`: `DailyHealthTable` – one row per day joining watch (sleep length, bedtime, stages,
    SpO2, steps, exercise, resting HR, BP, weight), CGM (TIR, mean, CV, hypos, the night after), insulin, carbs,
    kcal/protein from meals with composition, last meal time and autosens. Glucose covers `report.history-days` (90),
    autosens the period + 3 days (at least `report.loop-days`, 28: `HealthDataLoader.loopDays`).
  - `compare_days(metric, op, threshold, outcome, lag_days, days)`: days where the condition holds vs the other
    days, on an outcome of the same or the next day; counts, means, difference with a 95% bootstrap interval (seed
    42) and "significant"; under 5 days in a group only the counts (rule AD-9: the agent picks the hypothesis, Java
    computes it).
  - `get_factor_effects(scope)`: the weekly report's `FactorAnalyzer` over the period or the 90-day history.
  - `get_weekly_reports`, `get_health_records` (custom tests with `nazwa`, `wynikOpisowy`), `get_previous_monthly`.
  - `get_food_patterns(days)`: `FoodPatternAnalyzer` over the last 30 days or the whole history (see "Nutrition").
  - `get_supplements`: supplement periods, effects, earlier recommendations with decisions, suspicions.
  - `get_notes(days)`: the user notes of the period (or `days` back, up to the 90 days loaded).
  - `get_wellbeing(weeks)`: the wellbeing check-ins of the last 4 / 12 / 26 weeks up to the period end, labels
    instead of codes, newest first (§8.15).
  Besides them the agent has the server tools web search (3 uses) and web fetch (4 uses) with the weekly agent's
  domains, to read the calculator's own source code: `<terapia>.kodKalkulatora` (`CalculatorSources`) holds the public
  repository (`report.calculator-source-url`, `master`; empty = not offered) and raw links to the bolus, follow-up
  and WW/WBT classes, `application.yml` and §8, since web fetch opens only addresses present in the conversation. The
  agent therefore sees what is pushed to GitHub, which may differ from the deployed version.
  The first message (stored in `monthly_health_report.first_message`) holds the data in XML tags – `<pacjent>`
  (sex, the medicines taken now from the "Suplementy i leki" tile), `<terapia>` (AAPS version, profile with insulin and DIA, the filled-in
  `report.aaps` values, `automatyzacje` from the "Automatyzacje" tile; context only, the monthly report does not change pump settings), `<kontekst>` (report and
  supplement counts), `<odpowiedzi>` (the previous monthly report's questions with the user's answers, §8.12), `<notatki>` (all user notes of the period, Nightscout `Note`/`Exercise`/`Announcement` and profile notes; the prompt calls them the user's channel to the model: questions to answer, facts that change conclusions; most entries are added automatically by AndroidAPS, so the prompt tells the model to treat them as event data and focus on human-written ones) and
  `<badania>` (latest value, date and previous value of HbA1c, LDL, HDL, TG, eGFR, UACR, ALT, TSH and vitamin D) and
  `<podsumowanie>` (the `HealthSummary` JSON with the AI summaries of the weekly reports of the period) – and ends
  with the task. The system prompt has the status thresholds of every area and a glossary of the summary fields. Answer `HealthAnalysis`: summary (strengths first, biggest risk, one focus), per area a
  comment and the recommendations/tips, progress vs earlier monthly actions and weekly advice (better / unchanged /
  worse / no data), 2-5 cross-area connections (only from `compare_days` / `get_factor_effects`, with the day counts
  and strong / moderate / weak), 1-2 "lessons of the month" (a topic picked from the data and not used by earlier
  monthly reports: why now, 3-6 paragraphs, tips), at most 3 measurable actions (if/then), the relation to the weekly
  reports, doctor topics, at most 3 questions, data gaps, and `nutrition` (see below). The answer comes in **two
  structured outputs in one conversation** (`AgentLoop.FollowUp`): first everything except `nutrition`
  (`HealthAnalysis.SCHEMA`), then a follow-up user message (`HealthReportPrompt.NUTRITION_REQUEST`) asks for
  `nutrition` alone (`HealthAnalysis.NUTRITION_SCHEMA`), handed in through the tool `submit_nutrition`
  (`FollowUp.toolName`, not strict, defined in every request from the first one: tools and output format never
  change, so the follow-up reads the conversation from the prompt cache; switching the output format had rewritten
  ~118k cached tokens, ~40% of the cost). `AgentLoop.problems` checks the input (required, enums, types) and sends
  problems back as a tool error; text instead of the tool gets a reminder, a submit before the main answer is
  refused. The loop stores it under `nutrition` of the first answer, so
  the stored JSON and the renderer see one `HealthAnalysis`. One schema with both parts compiled into a grammar the
  API rejected (400 "compiled grammar is too large", 2026-12-07). The follow-up keeps the thinking, tool results,
  tools and the cached prefix, and has its own turn limit. When only the follow-up fails, the mail goes out `SENT`
  with the main analysis, the error is stored and the nutrition section says the AI part is missing. Questions and
  doctor topics about nutrition go into the first answer. `LiveMonthlyGrammarProbeTest` (`LIVE_AI_TEST`, paid, about
  $0.13) checks that the API accepts both schemas. Prompt rules from the research of similar reports (WHOOP,
  Oura, Glooko, ADA): strengths first, at most 1-2 things urgent, correlation is not causation, no pump-setting
  changes.
- **Nutrition and supplements** (AD-12, AD-13). The food DB has only macronutrients, so Java does not estimate
  vitamins or minerals; it measures how often food groups are eaten, and labs confirm.
  - *Diet pattern* (`FoodGroupClassifier`, `FoodPatternAnalyzer`): every logged food (name plus the food DB
    "category / subcategory", now kept in `FoodPortion.category`) is put into `FoodGroup`s by keyword prefixes on the
    normalized name (no diacritics) with exclusions (e.g. "serce" is not cheese, "fasolka szparagowa" is a vegetable,
    juice is a sugary drink not fruit, "zero"/"bez cukru" drinks are not sugary). Groups: fish, dairy, eggs, poultry,
    red meat, processed meat, offal, legumes, nuts and seeds, whole grains, refined grains, vegetables, leafy greens,
    potatoes, fruit, sweets, sugary drinks; each with the nutrients it supplies. A food can be in several groups. Per
    group: portions, days, days per week (per 7 days with logged meals), share of logged kcal and protein,
    examples; plus groups absent from the logs, coverage (meals with food names), classified share, the 30 most
    frequent unclassified names, and confidence wysoka (≥ 70% named meals on ≥ 45 days) / średnia (≥ 40% on ≥ 20) /
    niska. The keywords were tuned on live Nightscout meals (`LiveFoodPatternsTest`, free, read-only).
  - *Supplements* (`NutritionSummary`): every period with the matched nutrient and months taken;
    `SupplementEffectAnalyzer` per nutrient (all periods together, so a report a year later sees "12 months"): dose
    timeline, the checking lab before the start and at least 8 weeks after it, change in % and a verdict from code
    (poprawa / bez zmian / pogorszenie at ±10%, brak badania kontrolnego, za wcześnie, brak badania przed);
    medications are listed but not judged. Earlier recommendations (`PastRecommendation`, read from the stored
    answers of earlier monthly reports) with the user's decision. **Suspicions** to ask about: a recommendation
    with no decision and no matching supplement, "taking" with no active supplement, a dose more than 2× off the
    recommendation, no lab change or no check after 3+ months, 12+ months without a check in the last year, a
    nutrient lab up by half without a logged supplement, a declined recommendation (respect it; ask why once when no
    reason). Also the latest nutrient labs (vitamin D, ferritin, HGB, MCV, B12, folate, Mg, K, omega-3 index, TSH,
    anti-TPO, anti-tTG), custom tests of the last 24 months and `lowSunSeason` (September–April).
  - *Safety data* (`SupplementSafety`): EFSA upper limits per day (vitamin D 100 µg = 4000 IU, magnesium 250 mg from
    supplements only, B6 12 mg, zinc 25 mg, selenium 255 µg, iodine 600 µg, folic acid 1000 µg, retinol 3000 µg,
    vitamin E 300 mg, calcium 2500 mg, EPA+DHA 5 g), the checking labs, iron only after ferritin, potassium never
    (hypertension drugs), and 10 interaction/timing rules (iron apart from calcium/magnesium/zinc/coffee,
    levothyroxine 4 h, fat-soluble vitamins with fat, magnesium citrate not oxide, potassium with ACE
    inhibitors/sartans, vitamin K and anticoagulants, no "liver" herbs or vitamin E with fatty liver, vitamin D
    800–2000 IU September–April, OTC drug vs dietary supplement, no doubling). The prompt gets them as a static text
    appended to `HealthReportPrompt.SYSTEM` (cache stays valid).
  - *Answer* `nutrition`: overview (may say no pills are needed), dietGaps (with foodPatterns numbers and
    confidence), foodFirst (products already eaten, how much), mealPlan (sample 3-day Polish menu with quick
    step-by-step recipes, seasonal produce for `miesiacRaportu`/`poraRoku` of the context, fitted to the diet advice
    and the patient's health, estimated carbs per portion; shown under the diet gaps), testsToDo (catalog code as text with the codes in
    the description – an enum of the whole catalog made the grammar too large; unknown codes are shown as is –, joined to the next lab
    visit, only when really needed), otherTests (outside the catalog), supplementation (name, nutrient, status
    zacznij teraz / po badaniu / kontynuuj / zwiększ / zmniejsz / odstaw, form, product examples, daily amount and
    unit, routine, duration, **whyImportant, evidence, whyThisProduct, whyThisDosing**, effectAssessment for current
    ones, evidence grade A/B/C, confidence, lab to confirm (catalog code as text, like testsToDo), retest), tips
    (0-3, not repeated); nutrient, status and unit stay enums because the validator depends on them. Order of the prompt:
    diet gap → food first → confirming test → supplement only when confirmed or low-risk; at most 3 new; every
    current supplement judged by its effect; declined ones not repeated without new data; suspicions become
    questions; products by form and criteria (no web search), 1-2 Polish examples. Old answers without `nutrition`
    read as null.
  - *Validator* (`SupplementValidator`, run by the renderer): converts units (IU → µg for vitamin D, mg/µg/g) and adds
    the user's other active doses of the same nutrient (for a verdict on a taken supplement its single-nutrient
    products are replaced). Blocks the dose (shown as "dawka wstrzymana – skonsultuj z lekarzem" plus a red warning)
    above the UL, for iron without a ferritin from the last 12 months, and for potassium; warns about a wrong unit, a
    new item without a dose and missing explanations. It does not ask the AI again. Before the answer is stored,
    `SupplementValidator.markBlocked` adds `"blocked": true` and `"blockedReason"` to each blocked item of
    `analysis_json`: later reports read it as not advised (`PastRecommendation.isStart` false, `blockedReason` in
    `pastRecommendations`), and `GET /supplement/recommendations` returns the item without a dose and with the
    reason, which the web page shows instead.
- **E-mail** (`MonthlyHealthRenderer`): subject `Przegląd zdrowia listopad 2026: 🟢 3 · 🟡 2 · 🔴 1`; summary,
  scorecard table (status, area, headline, AI comment, AI "Zalecenia i wskazówki"), actions, "Postępy względem
  poprzednich raportów", "Jak to się łączy", "Lekcja miesiąca", one section per area with this vs previous period
  (glucose with GRI and its zone), "Odżywianie i suplementacja" (`NutritionRenderer`, after the lesson: food-group
  table, absent groups and confidence, what the user takes now – shown without AI too –, then the AI's gaps, "Najpierw
  jedzenie", one table per supplement with the four explanations, validator warnings, tests, tips, a pointer to the
  "Suplementy i leki" tile and a fixed disclaimer whenever there are supplement items), check-up table, weekly reports of the period with their summaries, doctor topics,
  questions, data gaps, data notes, disclaimer and cost. No image (`ReportMailSender.send` with a null chart).

## 8.14 Supplements and medications

"Suplementy i leki": what the user takes, so the monthly report can count doses, judge effects and ask about
inconsistencies. **Only periods are stored, never single doses** – the user does not log each pill.

- **Data:** `supplement` (`Supplement`): kind `SUPPLEMENT` / `MEDICATION` (a plain string, no enum constraint), name,
  daily dose and unit (µg, IU, mg, g, kaps., …), routine text, since, until (null while taken), active, note,
  source ("własny" or "przegląd zdrowia YYYY-MM-DD"). `supplement_decision` (`SupplementDecision`): report id,
  recommendation name, nutrient, decision `TAKING` / `DECLINED` / `LATER`, reason, date, supplement id.
- **API** (`SupplementController`, `/supplement`): `GET` (active first, with `monthsTaken`), `POST` (name required,
  dose > 0 or null, since not in the future, default today), `POST /{id}/stop` (`{until}`, default today),
  `POST /{id}/dose-change` (`{dose, unit, routine, since}`: ends the old period the day before `since` and starts a
  new one, so the dose history is kept), `DELETE /{id}`. `GET /supplement/recommendations`
  (`SupplementRecommendationService`): the latest `SENT` monthly report's supplement items with the decision (204
  without any); `POST /supplement/recommendations/{reportId}/decision` (`{name, decision, reason, supplementId}`,
  replaces an earlier decision on the same item).
- **Web** (`diabetes-calculator-web`, tile "Suplementy i leki 💊", `/calc/supplements`): "Biorę teraz" (Zmień dawkę,
  Zakończ, Usuń), add form for own supplements, "Zalecenia z ostatniego przeglądu zdrowia" (Zaczynam – fills the
  form and records `TAKING` –, Nie biorę with an optional reason, Później), and "Historia". Every write asks for the
  client-side PIN (as for lab results; the backend does not check it).
- **Use:** the monthly report (§8.13) reads all periods and decisions; the lab visit plans supplement checks (§8.12).

## 8.14a Automations

"Automatyzacje": the AndroidAPS automations the user has switched on. AAPS does not upload them to Nightscout (no
trace in `treatments` or `devicestatus`), so the user enters them by hand; both AI reports pass the active ones on, so
the model can explain a target, profile or SMB change nobody made manually. **Only periods are stored**, as for §8.14.

- **Data:** `automation` (`Automation`): name, `rule` (the rule in words, condition → action, up to 1000 characters),
  since, until (null while on), active, note.
- **API** (`AutomationController`, `/automation`): `GET` (active first), `POST` (name and rule required, since not in
  the future, default today), `POST /{id}/stop` (`{until}`, default today), `POST /{id}/change` (`{rule, since}`: ends
  the old period the day before `since` and starts a new one, so every version of a rule is kept), `DELETE /{id}`.
- **Web** (`diabetes-calculator-web`, tile "Automatyzacje ⚙️", `/calc/automations`): "Włączone teraz" (Zmień regułę,
  Zakończ, Usuń), add form and "Historia". Every write asks for the client-side PIN, as in §8.14.
- **Use:** `PatientAutomations` turns the active periods into lines "Nazwa – reguła (od RRRR-MM-DD)" for `<aaps>`
  (weekly report, field `automatyzacje`) and `<terapia>` (monthly report, field `automatyzacje`); nothing entered =
  "brak wpisanych w kafelku „Automatyzacje”", which the prompts say does not mean there are none.

## 8.15 Wellbeing check-in

"Samopoczucie": a weekly self-rating, so the AI reports can read how the user felt next to what CGM, pump and watch
measured. **Weekly, not daily** – the user does not want daily logging; the "worse days" give day-level data anyway.

- **Data:** `wellbeing_checkin` (`WellbeingCheckin`), one row per Monday (`week_start`, unique): WHO-5 (five
  answers 0-5, recall adapted from 2 weeks to the last week; score = sum × 4, 0-100; < 50 poor wellbeing, ≤ 28 a
  reason to talk to a doctor), stress, energy, sleep quality and diabetes burden 0-10, distress sources (T1-DDAS
  domains: `HYPO, POWERLESS, MANAGEMENT, EATING, TECH, DOCTORS, PEOPLE`), event tags (`SICK, TRAVEL, WORKLOAD,
  POOR_SLEEP, ALCOHOL, PAIN, PERSONAL, REST`), worse days of the week, note (≤ 500). Lists are Postgres arrays,
  codes plain strings with Polish labels in `WellbeingCodes` (the web app has the same list).
- **API** (`WellbeingController`, `/wellbeing`): `GET ?weeks=12` (newest first, with `who5Score`),
  `GET /{weekStart}` (404 without), `PUT /{weekStart}` (create or overwrite; 400 with a Polish text: Monday, not in
  the future, at most 12 weeks back, all WHO-5 answers 0-5, all four ratings 0-10, known codes, worse days inside
  the week, note ≤ 500), `DELETE /{weekStart}`.
- **Web** (`diabetes-calculator-web`, tile "Samopoczucie 🙂", `/calc/wellbeing`): Monday-Thursday it opens the
  previous week, Friday-Sunday the current one, so a late check-in is one tap away.
- **Which week the weekly report uses** (`WellbeingSection`): the week containing the report date; else the newest
  check-in that ended at most 14 days before (marked "poprzedni tydzień – bieżący jeszcze niewypełniony"); else "nie
  wypełniono". Up to 3 earlier weeks go along for comparison. Same rule for a manual run on any weekday.
- **Use:** `ReportData.wellbeing` holds the last 26 weeks; `WellbeingDays` turns the worse days into the factor
  "gorszy dzień (samopoczucie)" (§8.12 factors) and the daily metric `gorszyDzien` (1/0; absent for weeks without a
  check-in, so they never count as "not worse"); the monthly report scores the area and has `get_wellbeing`
  (§8.13). Prompts: interpret glucose with it, tie distress sources to data, at WHO-5 ≤ 28 one gentle sentence
  suggesting a doctor or psychologist, no diagnosis.

## 8.16 AI food lookup for a food not in the DB

"Dodaj posiłek" (`POST /food/query`) with **one** food (no ` i `) that resolves to NOTHING asks AI instead of
replying "Nie znaleziono posiłku w bazie danych" (`foodlookup.FoodProposalService`).

- **Models and rules:** the same two stages, flag and reasons as the meal photo estimate (§8.17, `ai.EstimateAssessor`).
  Stage 1 = enabled models that are not `escalation` (default G3.6 Flash + G3.5 Lite), stage 2 = the `escalation`
  models (default G3.7 Flash + Sonnet); models without an API key are skipped; each call has
  `ai.food-lookup-timeout-seconds` (12 s) because Home Assistant waits for the reply, so a lookup can take up to two
  such waits. One text prompt (`FoodLookupPrompt`, JSON schema: `known`, `name`, `carbs`, `protein`, `fat`, `energy`,
  `portionGrams` = weight of the portion, `confidence` = green / yellow / red; unlike the photo prompt's high / medium / low, yellow counts as unsure here; `unit`, `newUnit`, `unitPlural`, `unitForms`). A model that says `known = false` counts as silent.
- **Unit** (since 21.12.2026): the request (`FoodLookupRequest`) holds the whole query, the food name and the list of
  units of table `food_unit`. **A unit the user said is kept** (`Jednostka: kromka`; an answer in another unit is
  rejected). Otherwise the models choose a unit of the list (read like a query word, so `łyżki` is `łyżka`; never
  `g` when the query gives a count, `dwa kiwi`) or, when none fits and the query names another measure, **propose a
  new one** (`dwa kubki kakao` → `kubek`, plural `kubki`, spoken forms `kubków`, `kubka`, ...; one word each; forms of
  other units are dropped). The unit most models of stage 1 chose wins (a unit of the list before a new one on a
  tie); answers for another unit count as silent, and stage 2 is asked for the winning unit.
- **Portion:** unit `g` (also ml) → values per 100 g; any other unit → per 1 unit. The models always give the
  macros and kcal **per 100 g** plus `portionGrams` (weight of one unit); the parser scales them to one unit
  (`value × portionGrams / 100`), so a stick of 0.7 g keeps its carbs. The count and size modifier from the query are
  kept for the meal (`2 kromki`, `150 g`, `duże`); with no count, 1 unit or 100 g. Carbs are saved with one decimal
  place (table `food`), so a 0.7 g stick keeps its 0.5 g.
- **Answer:** mean of the answering models of both stages (name from the first of them), with the flag and reason of
  §8.17. A model that fails, times out, gives an unrealistic answer (negative numbers, > 5000 kcal, portion weight 0 or
  > 3000 g, > 1000 kcal or macros over 100 g per 100 g) or does not know the food is silent. A rejected answer is logged with its raw
  text. All stage-1 models silent → the old "Nie znaleziono posiłku w bazie danych" plus a second line
  `Powód: (2/2) modele bez odpowiedzi. Nie przechodzę do drugiego etapu analizy.` and a third line
  `Szczegóły: G3.6 Flash: nierealna waga porcji: 0.7 g; G3.5 Lite: przekroczono czas` with each model's reason
  (also for a made-up food: `nie rozpoznał jedzenia`).
- **Reply:** the usual meal reply (food row, dose, WW, WBT) with the header `❓ Nowy posiłek:` (with a yellow or red
  flag the icon follows the question mark: `❓🟡 Nowy posiłek:`, green changes nothing), then the values per
  100 g (carbs, protein, fat, kcal; for units other than g converted with the mean `portionGrams`) between two `-----`
  lines, for a flag other than green a line `Powód: niska pewność modeli (G3.5 Lite 🟡)` or `Powód: (2/4) modele bez
  odpowiedzi`, for a new unit `Nowa jednostka: kubek (kubki)`, and the last line `Czy dodać do bazy?`. Nothing is saved yet; `portionGrams` is not stored in the food DB.
- **Pending proposal:** one, in memory, for 10 minutes; a new proposal replaces it. Lost on restart.
- **"Tak"** (`POST /food/pending/confirm`): a proposed new unit is added to `food_unit` first (§8.4, Units), then the food is saved in the food DB (§8.4, `FoodService.add`: empty
  category, `gi = 2`, carbs rounded to one decimal place and kcal to an integer; **fat and protein are saved as 0**, because the food DB holds only carbs and kcal and WBT is computed from the kcal; the proposal still shows protein and fat per 100 g, and a model kcal of 0 is replaced by 4·carbs + 4·protein + 9·fat), the food cache is refreshed, and the food is added to the
  meal through the normal flow (history, timer, carbs, duplicate guard) with the usual `✅ Dodano posiłek` reply. When the
  food search would not find the AI name by the name from the query, the query name is saved as a second name
  (`chleb orkiszowy`, `pieczywo`), so the same command finds it next time. If saving fails, the reply is
  `❌ Nie udało się dodać posiłku do bazy` (or the validation reason) and the proposal stays for another "Tak".
- **"Nie"** (`DELETE /food/pending`) forgets the proposal and replies `Odrzucono posiłek` (also when the proposal has
  already expired but was still held). "Nie" or "Tak" with nothing pending, and "Tak" after the proposal expired, reply
  with an empty body, so Home Assistant says nothing.

## 8.17 Agreement flag and model stages (meal photo and food lookup)

One set of rules (`ai.EstimateAssessor`, pure logic) for the meal photo estimate (§8.11) and the AI food lookup (§8.16).
Each asked model is a verdict: silent, or answered with carbs, kcal and its own confidence as a flag (photo
`high/medium` = 🟢, `low` = 🔴, because "medium" is the usual answer for a photo, about 65% of the calls in the 2026-12-03
benchmark, and would keep the flag yellow nearly always; food lookup `green/yellow/red`, where yellow has a measurable meaning). **Silent** = failed, timed out, unusable answer, or "I do not
know this food".

- **After stage 1:** every model silent → stop, stage 2 is not asked (reason `(N/N) modele bez odpowiedzi. Nie
  przechodzę do drugiego etapu analizy.`, the second sentence only when a stage 2 is configured). Otherwise stage 2 when some
  model was silent, or the flag of stage 1 is not 🟢 (spread or confidence). With no stage 1 model enabled all
  `escalation` models are asked at once.
- **Final flag** = the worst of three parts (computed without the outlier, see below):
  - **Spread Δ** (2+ answers): the largest |value / mean − 1| of any model, the mean being the arithmetic mean of the
    models kept (without the outlier), separately for carbs and kcal, the worse wins; 🟢 ≤ 15%, 🟡 ≤ 30%, 🔴
    above; a difference of at most 5 g carbs / 50 kcal is always 🟢 (`ai.*` thresholds).
  - **Confidence**, by majority: not 🟢 when at least half of the answering models are not 🟢, then the worst of
    those. One unsure model of four does not spoil the result; with two models it is the worse one.
  - **Silence:** one answer only → 🟡; both stages asked and at least 2 silent models → 🔴. Only silent models count: one
    silent model plus one outlier left out (2 of 4 rejected) stays 🟢 when the other two agree.
- **Outlier:** with 3+ answers and a spread that is not 🟢, the model furthest from the median (carbs and kcal, each
  in units of its absolute tolerance) is left out, also when the rest still differ (then the flag comes from
  the rest and can stay 🟡/🔴). When all answers agree (🟢) nobody is left out. Three models that agree outvote one
  that answered for something else (the 2026-12-10 "kęs jabłka": 2.3–2.5 g from three models, 14.2 g from one that
  answered for a whole apple; the mean was 5.15 g and Δ 245%, now 2.1 g and 🟢). The left-out model counts neither in
  the values, nor in the spread, nor in the confidence, and is not "silent"; at most one model is left out. The
  reply says so: `pominięto odstający model: G3.5 Lite` in the `Powód:` line (shown also when the flag is 🟢), the
  photo message marks the model "pominięty (odstający)".
- **The outlier is chosen by values only, never by the models' confidence.** In the logs the wrong answers came with 🟢
  (G3.5 Lite: whole apple, "ślimak z cynamonem") and the right ones with 🟡. Confidence does predict error on average
  (food lookup benchmark 2026-12-10: green 2.2-3.1 g, yellow 5.0-6.7 g), so it counts in the flag, but not in who is
  left out. Known limit: two models that are wrong in the same way outvote a correct one. On the benchmark foods the
  rule was 0.1-0.3 g worse than the plain mean, so check the "left out" log lines in production.
- **Reasons:** a flag other than 🟢 (or a left-out outlier) comes with one line `Powód: …`, the active parts joined with `; `, always in this
  order: `Δ 20%`, `niska pewność modeli (G3.5 Lite 🟡, Sonnet 🔴)`, `(2/4) modele bez odpowiedzi`.
- **Why one rule set:** before, the food lookup took the worst self-rated confidence and ignored the spread, so
  answers such as 2 g vs 52 g carbs got no flag, while the photo estimate ignored confidence in the flag.

