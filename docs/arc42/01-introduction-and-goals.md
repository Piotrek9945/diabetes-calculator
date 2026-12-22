# 1. Introduction and Goals

A single-user backend for a person with type 1 diabetes on an insulin pump. The user types (or speaks) a meal in Polish,
e.g. `2 kromki chleba i 150g jogurtu`. The system:

- finds the products in its food database (PostgreSQL table `food`),
- calculates **WW** (carb units), **WBT** (protein-fat units) and the insulin dose,
- logs the carbs to Nightscout as treatments,
- keeps a meal history, daily energy statistics, and the state of the pump equipment,
- sends a notification when insulin in the reservoir runs low,
- every Sunday at 18:00 e-mails a weekly glucose report: statistics and hints computed in Java, interpretation
  written by a Claude agent ([§8.12](08-crosscutting-concepts.md#812-weekly-glucose-report)),
- on the first Sunday of the month at 19:00 e-mails a monthly health overview ("Przegląd zdrowia"): sleep, recovery,
  activity, body, blood pressure, check-ups and glucose of the previous month, read together with that month's
  weekly reports ([§8.13](08-crosscutting-concepts.md#813-monthly-health-report)).

**Quality goals**

| # | Goal            | Meaning                                                                                   |
|---|-----------------|-------------------------------------------------------------------------------------------|
| 1 | Correctness     | Dose and unit calculations follow the rules in [§8](08-crosscutting-concepts.md) exactly. |
| 2 | Forgiving input | Polish free text with inflection, typos and stuck tokens (`100g`) is understood.          |
| 3 | Safety of data  | Nothing is computed when Nightscout is unavailable.                                       |

**Stakeholders:** the patient, who is also the developer and the only user.

