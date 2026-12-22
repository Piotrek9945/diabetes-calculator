# 5. Building Block View

| Block                                                           | Responsibility                                                                              |
|-----------------------------------------------------------------|---------------------------------------------------------------------------------------------|
| `controller`                                                    | REST endpoints                                                                              |
| `model.FoodQueryBuilder` / `FoodQueryExecutor`                  | Parse a query and resolve it to food items                                                  |
| `helpers` (`CountParser`, `UnitParser`, `PolishWords`)          | Grammar: counts, units of table `food_unit`, Polish base forms (Morfologik)                  |
| `helpers.FoodSearchService`                                     | Food search: Lucene index of the food names in memory, ranking, the one closest food (AD-25) |
| `helpers.FoodNameInflection`                                    | Food name in the genitive for the reply rows (`2 kubki kompotu owocowego`), forms from Morfologik |
| `controller.FoodUnitController` / `service.FoodUnitService` / `cache.FoodUnitCache` | Units of the food DB (`/food-unit`): list, add, change, delete when unused |
| `equivalent.calculator`                                         | WW, WBT, insulin dose and the extended carbs plan for WBT (`ExtendedCarbsPlanner`)        |
| `service` (`MealService`, `MealSubmitScheduler`, `MealEditService`, `MainService`) | Meal lifecycle (incl. delete / eaten percent of recent foods), statistics, equipment |
| `cache`                                                         | Food list from tables `food` and `food_name` (shared, reloaded after a change); profile per request; in-memory meal and last task |
| `scheduler`                                                     | Reservoir insulin notifier; `HypoTempTargetScheduler` (Hypo target after a Quick Wizard button, §8.7); `MealBolusReminder` (missing bolus 5 min after a meal) and `MealFollowUp` (check 60–120 min after a big meal, AD-23) |
| `client`                                                        | Nightscout read/write (API v3), Home Assistant                                              |
| `client.NightscoutJwtProvider` / `NightscoutHttpClientConfig`   | Nightscout JWT: fetch, cache, refresh; bearer header, 401 retry                             |
| `repository` / `model.entity`                                   | JPA persistence                                                                             |
| `photo.PhotoEstimateController` / `PhotoEstimationService`      | Meal photo estimate: prepare the image, ask all models in parallel, combine the answers     |
| `photo.ClaudeFoodPhotoEstimator` / `GeminiFoodPhotoEstimator`   | One model each; shared prompt and JSON schema in `EstimationPrompt`                         |
| `photo.EstimateParser` / `EstimateAggregator`                   | Check and parse a model's JSON; agreement flag, rounded means, safety checks, message       |
| `foodlookup.FoodProposalService`                                | "Dodaj posiłek" with a food not in the DB: AI proposal (unit of the DB or a new one), pending "Tak"/"Nie", save in the food DB |
| `ai.EstimateAssessor`                                           | Shared flag and two-stage rules (spread, confidence, silent models, reasons) of the photo estimate and the food lookup |
| `foodlookup.AiFoodLookupService`                                | Asks the photo models for one food portion (stage 1, then the escalation models when unsure or incomplete) and averages the answers with a confidence flag |
| `photo.EstimateProgressTracker`                                 | In-memory progress of running estimates by client `requestId` (which models answered)      |
| `report.data` (`ReportDataLoader`, `MealEpisodeBuilder`, `ProfileTimeline`, `InsulinDelivery`) | Weekly report input: 90 days of glucose and treatments, profile history, insulin on a 5-minute grid, meal episodes |
| `report.metrics` (`ReportAnalyzer` and the calculators)          | All report numbers: glucose metrics, basal/IC/ISF signals, meal and food impact, factors, risk, data gaps |
| `report.chart.DailyProfileChart`                                | AGP-style daily profile PNG (Java2D)                                                        |
| `report.data.LoopState`, `metrics.LoopStateAnalyzer`, `metrics.WearableAnalyzer`, `WearableDailyController` | AAPS autosens / used ISF, IOB, COB, insulin activity, deviation and loop status from devicestatus; watch data per day (Health Connect) and its summary |
| `report.agent` (`AgentLoop`, `ReportAgent`, `ReportTools`, `ReportPrompt`) | Generic Claude tool-use loop (`AgentLoop<T>`: prompt, tools, answer schema); the weekly agent writes `AiAnalysis` |
| `report.health` (`HealthDataLoader`, `HealthAnalyzer` and the area analyzers, `DailyHealthTable`, `HealthReportTools`, `HealthReportPrompt`, `HealthAnalysis`) | Monthly health report: input, numbers and scorecard per area, daily cross-source table and day comparisons, agent tools and answer |
| `report` (`MonthlyHealthReportService`, `MonthlyHealthRenderer`) and `scheduler.MonthlyHealthReportScheduler` | Build, render, send and store the monthly report; first Sunday 19:00 trigger |
| `report` (`WeeklyReportService`, `ReportHtmlRenderer`, `ReportMailSender`) | Build, render, send and store the report; preview without AI                    |
| `scheduler.WeeklyReportScheduler`                               | Sunday 18:00 Europe/Warsaw trigger                                                          |
| `controller.ReportController` / `HealthRecordController`        | `GET /report/weekly/preview`, `/report/monthly/preview` and `/send`; `/health-record` (lab results incl. custom tests: add, list, delete, offered types, catalog) |
| `controller.AutomationController`, `report.PatientAutomations` | `/automation`: AndroidAPS automation periods entered by hand and their lines for the reports (§8.14a) |
| `controller.SupplementController`, `report.SupplementRecommendationService` | `/supplement`: supplement and medication periods, dose changes, decisions on the monthly recommendations (§8.14) |
| `controller.WellbeingController`, `report.WellbeingSection`, `report.health.WellbeingAnalyzer` / `WellbeingDays` / `WellbeingCodes` | `/wellbeing`: weekly wellbeing check-in; weekly prompt tag, worse-day factor and metric, monthly area (§8.15) |
| `report.health` nutrition (`FoodGroup`, `FoodGroupClassifier`, `FoodPatternAnalyzer`, `NutritionSummary`, `SupplementEffectAnalyzer`, `SupplementSafety`, `SupplementValidator`, `PastRecommendation`) and `report.NutritionRenderer` | Diet pattern, supplement effects and suspicions, safety limits, dose validation and the mail section (§8.13) |
| `config.SchemaFixes`                                            | Drops the stale `health_record_type_check` constraint at start |
