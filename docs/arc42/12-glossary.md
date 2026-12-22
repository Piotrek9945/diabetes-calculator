# 12. Glossary

| Term               | Meaning                                                                               |
|--------------------|---------------------------------------------------------------------------------------|
| WW                 | Wymiennik węglowodanowy: carbohydrate unit, 10 g carbs                                |
| WBT                | Wymiennik białkowo-tłuszczowy: protein-fat unit, 100 kcal from protein and fat        |
| ICR                | Insulin-to-carb ratio: grams of carbs covered by 1 IU                                 |
| ISF                | Insulin sensitivity factor                                                            |
| DIA                | Duration of insulin action                                                            |
| IU                 | International unit of insulin                                                         |
| Extended carbs     | eCarbs: carbs AAPS spreads over time; the calculator sends part of the WBT this way   |
| eCarbs factor      | Part of a meal's WBT sent as eCarbs; depends on WBT and carbs (§8.2), fitted weekly    |
| Food DB            | The calculator's product list (PostgreSQL tables `food` and `food_name`): names, unit, portion, carbs, kcal |
| Portion            | The reference amount of a food item, in its unit, for which the nutrients are defined |
| Unit (jednostka)   | What a food is counted in (`g`, `łyżka`, `kromka`, ...); table `food_unit`, managed in the phone app |
| Spoken form        | An extra word the parser takes for a unit (`ml`, `gramów` for `g`); inflected forms need none |
| Base form          | The dictionary form of a Polish word (Morfologik): `pierogów` → `pieróg`; the food search compares these |
| Count modifier     | Size word (mały/średni/duży) that scales the count                                    |
| Treatment          | A Nightscout record of carbs or insulin                                               |
| Nightscout         | Open-source CGM/pump data platform                                                    |
| Access token       | Nightscout subject token (Admin Tools); exchanged for a JWT                           |
| JWT                | Short-lived bearer token required by Nightscout REST API v3                           |
| NSClient v3        | AndroidAPS plugin that syncs with Nightscout through API v3                           |
| Wkłucie / zbiornik | Infusion-set cannula / pump reservoir                                                 |
| Flaga zgodności    | 🟢/🟡/🔴 agreement of the AI models (spread of carbs and kcal, their confidence, silent models), see §8.17                  |
| TIR / TBR / TAR    | Time in / below / above range (70-180 mg/dl) as % of CGM readings                     |
| GMI                | Glucose management indicator: HbA1c estimated from mean glucose, 3.31 + 0.02392·mean  |
| checksToRecord     | Report field: the checks (from the `HealthRecordType` catalog) the web form offers     |
| Wizyta w laboratorium | Next lab visit (`LabVisitPlanner`): one package of due lab tests, at most every 6 months |
| Inne badanie       | A lab result outside the catalog (`HealthRecordType.CUSTOM`): name plus a number or a text |
| Grupa produktów    | Food group (`FoodGroup`) of the monthly diet pattern, found by keywords in the food name |
| Pokrycie (diety)   | Share of logged meals with food names; with the logged days it sets the diet pattern's confidence |
| UL                 | Tolerable upper intake level per day (EFSA), checked by `SupplementValidator`           |
| Bez składu         | Carbs entered directly in AndroidAPS: in Nightscout only, no food name, fat or protein |
| Suplementy i leki  | Supplement and medication periods (§8.14); only start, end and dose, no daily log      |
| Automatyzacje      | AndroidAPS automations entered by hand (§8.14a); only start, end and rule in words      |
| Przegląd zdrowia   | Monthly health report (§8.13): scorecard of 8 areas with 🟢🟡🔴⚪ status set by Java rules |
| GRI                | Glycemia risk index (Klonoff 2023), 0-100, zones A (best) to E                        |
| AGP                | Ambulatory glucose profile: percentiles of glucose per hour of the day                |
| Węglowodany efektywne | Carbs the insulin and glucose change imply a meal had (see §8.12)                  |
| SMB                | Super micro bolus: small automatic bolus given by the AndroidAPS loop                 |
| Quick Wizard       | AndroidAPS one-tap button with fixed carbs (e.g. "tabletka z glukozą 3 gramy"); Nightscout notes = its name |
| Hipo TT            | AndroidAPS "Hypo" temporary target (160 mg/dl, 120 min): higher target, less insulin after treating a low |
| Kontrola po posiłku | Check after a big meal (`MealFollowUp`, AD-23): 60–120 min after a meal of ≥ 30 g, a notification with an extra dose when glucose keeps rising and the loop also sees insulin missing |
| Leczenie hipo      | Hypo treatment: food eaten with a reading < 70 mg/dl from 30 min before to 10 min after its start; left out of the meal statistics |
| Wolne IOB          | Free IOB: insulin on board minus what covers carbs on board (IOB − COB / IC), at least 0; subtracted from the meal dose |
