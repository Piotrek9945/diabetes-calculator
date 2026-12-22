# Food search: matchers vs. ranked search (21.12.2026)

What "Dodaj posiłek" finds for the **117 distinct real queries of table `unexpected_query`** (queries that, when
they were said, found nothing or a list of options), on the **food DB exported from production on 21.12.2026**
(`src/test/resources/food_list_2026-12-21.json`, 470 foods). Re-run with
`FoodSearchBenchmarkTest` (free, offline), output in `build/food-search-benchmark.tsv`.

- **Old:** the 6 substring matchers of `FoodSearchUtil` (first matcher with a hit wins, several hits → a list of
  options, nothing added) and the suffix rules of `FoodQueryBuilder`. Run with the new unit parser (base forms),
  so the difference is the search itself.
- **New:** `FoodSearchService` (AD-25, §8.4): Lucene index of the base forms (Morfologik), every query word must
  match, ranked, always one food.

| Result            | Old | New |
|-------------------|----:|----:|
| One food (SINGLE / MULTIPLE) | 16 | 38 |
| List of options   | 15 | 0 |
| Nothing (→ AI)    | 86 | 79 |

Most of the queries still not found are speech-recognition noise (`hdjhdhd`, `półka kajzerka`, `zła ptasie
mleczko`), foods not in the DB (`burrito`, `barszcz biały`, `Marzenka`) or a unit no food has (`łyżka makaron`);
these go to the AI food lookup (§8.16).

## The 23 queries that changed

| Query | Old | New |
|-------|-----|-----|
| 125 g pieczony | OPTIONS_WITH_COUNT 125.0 [Pierogi pieczone z kapustą / g, pierogi pieczone z kaszą gryczaną / g] | SINGLE 125.0 [pierogi pieczone z kaszą gryczaną / g] |
| 230 g fasolka | OPTIONS_WITH_COUNT 230.0 [fasolka szparagowa / g, fasolka po bretońsku / g] | SINGLE 230.0 [fasolka szparagowa / g] |
| 90 g surówka | OPTIONS_WITH_COUNT 90.0 [sałatka jarzynowa / g, gyros / g, Surówka z kapusty / g, Surówka z kapusty pekińskiej / g, surówka colesław / g] | SINGLE 90.0 [surówka colesław / g] |
| 94 g pieczone | OPTIONS_WITH_COUNT 94.0 [Pierogi pieczone z kapustą / g, pierogi pieczone z kaszą gryczaną / g] | SINGLE 94.0 [pierogi pieczone z kaszą gryczaną / g] |
| budyniu | NOTHING null [] | SINGLE 1.0 [budyń / porcja] |
| chleba | OPTIONS_WITHOUT_COUNT null [Chleb / g, Chleb / kromka, chleb żytni razowy / g, chleb żytni razowy / kromka] | SINGLE 1.0 [Chleb / kromka] |
| chleba i łyżeczka miód | OPTIONS_WITHOUT_COUNT null [Chleb / g, Chleb / kromka, chleb żytni razowy / g, chleb żytni razowy / kromka] | MULTIPLE 1.0 [Chleb / kromka]; MULTIPLE 1.0 [miód / łyżeczka] |
| dwie garści orzechów arachidowych | NOTHING null [] | SINGLE 2.0 [orzeszki ziemne / garść] |
| dwie garści orzechów ziemnych | NOTHING null [] | SINGLE 2.0 [orzeszki ziemne / garść] |
| jedna chleba | NOTHING null [] | SINGLE 1.0 [Chleb / kromka] |
| jogurt z | OPTIONS_WITH_COUNT 1.0 [Jogurt Gratka Danone kubek kubeczek / sztuka, Skyr jogurt pitny Piątnica jagoda / sztuka] | SINGLE 1.0 [jogurt grecki / łyżka] |
| Kinder Bueno | OPTIONS_WITH_COUNT 1.0 [Kinder Bueno white / sztuka, Kinder Bueno mini / sztuka] | SINGLE 1.0 [Kinder Bueno mini / sztuka] |
| knopress | NOTHING null [] | SINGLE 1.0 [knoppers / sztuka] |
| kostka gorzkiej czekolady | OPTIONS_WITH_COUNT 1.0 [czekolada gorzka / kostka, Wedel czekolada gorzka 80% / kostka] | SINGLE 1.0 [czekolada gorzka / kostka] |
| łyżka makaron | OPTIONS_WITHOUT_COUNT null [makaron ugotowany / g, rosół / g, makaron z ciecierzycy / g, Zupa serowa z makaronem / g, Zupa pomidorowa z makaronem / g, zapiekanka z makaronem / g, Zupa pieczarkowa z makaronem / g] | NOTHING null [] |
| pieczony | OPTIONS_WITH_COUNT 1.0 [Pierogi pieczone z kapustą / sztuka, pierogi pieczone z kaszą gryczaną / sztuka] | SINGLE 1.0 [pierogi pieczone z kaszą gryczaną / sztuka] |
| piegusek | NOTHING null [] | SINGLE 1.0 [Milka choco cookies pieguski / sztuka] |
| piernik | OPTIONS_WITHOUT_COUNT null [piernik bez lukru / g] | SINGLE 100.0 [piernik bez lukru / g] |
| piernik bez lukru | OPTIONS_WITHOUT_COUNT null [piernik bez lukru / g] | SINGLE 100.0 [piernik bez lukru / g] |
| pizza 280 g | NOTHING null [] | SINGLE 280.0 [pizza / g] |
| pryncypałek | NOTHING null [] | SINGLE 1.0 [Pryncypałki / sztuka] |
| siedem pierogów ruskich i śmietana | OPTIONS_WITHOUT_COUNT null [śmietana / g, śmietana / łyżka, śmietana / łyżeczka] | MULTIPLE 7.0 [pieróg ruski / sztuka]; MULTIPLE 1.0 [śmietana / łyżka] |
| zupa grzybowa | OPTIONS_WITHOUT_COUNT null [Zupa pieczarkowa / g, Zupa pieczarkowa z makaronem / g] | SINGLE 100.0 [Zupa pieczarkowa / g] |

Notes:
- `90 g surówka`, `125 g pieczony`, `Kinder Bueno`, `jogurt z` are genuinely ambiguous: equal scores, then the food
  eaten more often wins (the benchmark has no meal history, so here the shorter name).
- Rejected on the way (kept in `FoodSearchServiceTest`): `piernik z lukrem` → `piernik bez lukru` (rule on `bez`),
  `pieluszek` → `paluszek rybny` (typos only for words the dictionary does not know), `pieczony` → `pieczeń` (base
  form `piec` used for a prefix), `54 g czekoladowiec` → `płatki czekoladowe` (2 edits with different lengths).
