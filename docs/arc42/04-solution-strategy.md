# 4. Solution Strategy

- A stateless REST API. The profile is fetched from Nightscout **on every request** (request-scoped cache). The food
  DB is the PostgreSQL table `food`; the list is kept **in memory** for all requests (`FoodCache`) and reloaded after
  every change, which only this backend makes (AD-21).
- The open meal and the last submission with its Nightscout carb entries (for undo) are held **in memory** (single user, single instance).
- Query parsing is a chain of simple heuristics: normalization, then a count/unit/modifier parser, then name matchers
  tried from strictest to loosest.
- Time-based behaviour uses in-process timers and Spring `@Scheduled`. The missing-bolus reminder is one resettable
  5-minute timer (`MealBolusReminder`), restarted by every added meal; it repeats every 5 min (up to 60 min after the
  meal) only while a glucose rule blocks the dose (AD-20). The check after a big meal (`MealFollowUp`, AD-23) is a
  second in-memory timer: every 15 min from 60 to 120 min after the meal, until it sends once.
- The meal dose is a balance of all carbs and insulin on board on one insulin curve (AD-20), so it does not depend on
  the order of foods and boluses.

