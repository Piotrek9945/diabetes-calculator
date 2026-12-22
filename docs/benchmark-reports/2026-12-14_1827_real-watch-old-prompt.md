# Meal photo benchmark real-watch-old-prompt – 2026-12-14 18:27

- **Date:** 2026-12-14 18:27
- **Test name:** real-watch-old-prompt
- **Photos:** `real`
- **Meals:** 3 of 3 in labels.csv (the first 3 rows; 0 under 30 g carbs, 3 with 30 g or more; 3 with a user note)
- **Calls per meal per model:** 3
- **Models:** Sonnet (`claude-sonnet-5-5`), G3.7 Flash (`gemini-3.7-flash`), G3.6 Flash (`gemini-3.6-flash`), G3.5 Lite (`gemini-3.5-flash-lite`)
- **Calls:** 36 in 1 run(s); prompt and settings from `ai.models` (effort as configured)
- **Produced by:** `script/benchmark/run_photo_benchmark.cmd` → `PhotoBenchmarkTest` + `script/benchmark/report.py`

Carb error = |estimate − true carbs| per call. Bias > 0 means the model gives too many carbs (too much insulin). ">10 g" = share of calls more than 10 g off (about 1 U of insulin or more). Spread = mean difference between the highest and lowest answer for the same photo. Cost per photo is from the measured token usage and `script/benchmark/prices.csv`. Time = seconds until the model's answer arrived. The 95% interval shows how much the carb error could move with other photos; models whose intervals overlap are not clearly different.

## Models

| Model | Carb error | 95% interval | Carb error % | Bias | >10 g off | kcal error | Spread | Failed | $ per photo | Time avg | Time median | Time p90 |
|---|---|---|---|---|---|---|---|---|---|---|---|---|
| G3.5 Lite | 4.1 g | 1.7–8.3 g | 11% | -4.1 g | 0% | 20 | 1.7 g | 0/9 | $0.0016 | 1.8 s | 1.5 s | 2.6 s |
| G3.7 Flash | 6.0 g | 4.7–6.7 g | 18% | -6.0 g | 0% | 18 | 3.3 g | 0/9 | $0.0030 | 5.0 s | 3.9 s | 11.2 s |
| Sonnet | 7.8 g | 6.3–8.7 g | 22% | -3.6 g | 0% | 32 | 2.3 g | 0/9 | $0.020 | 2.9 s | 2.8 s | 4.8 s |
| G3.6 Flash | 8.6 g | 6.7–10.0 g | 25% | -8.6 g | 33% | 26 | 3.0 g | 0/9 | $0.0041 | 4.8 s | 4.6 s | 10.0 s |

## Small vs large meals (split at 30 g carbs)

| Model | Error < 30 g | Bias < 30 g | Error ≥ 30 g | Bias ≥ 30 g |
|---|---|---|---|---|
| G3.5 Lite | – | – | 4.1 g | -4.1 g |
| G3.7 Flash | – | – | 6.0 g | -6.0 g |
| Sonnet | – | – | 7.8 g | -3.6 g |
| G3.6 Flash | – | – | 8.6 g | -8.6 g |

## Combinations

The app sends the photo to all enabled models at once, waits for all of them, and uses the rounded mean. Below, that is simulated from the same calls: carbs are averaged per call round, the time is the slowest member's.

### Best 10 combinations of 2–3 models (by carb error)

| Models | Carb error | Bias | >10 g off | kcal error | $ per photo | Time avg | Time p90 |
|---|---|---|---|---|---|---|---|
| Sonnet + G3.7 Flash + G3.5 Lite | 4.6 g | -4.6 g | 0% | 15 | $0.025 | 5.1 s | 11.2 s |
| G3.7 Flash + G3.5 Lite | 4.9 g | -4.9 g | 0% | 16 | $0.0047 | 5.0 s | 11.2 s |
| Sonnet + G3.7 Flash | 5.0 g | -4.8 g | 0% | 13 | $0.023 | 5.1 s | 11.2 s |
| Sonnet + G3.5 Lite | 5.1 g | -3.6 g | 0% | 22 | $0.021 | 2.9 s | 4.8 s |
| Sonnet + G3.6 Flash + G3.5 Lite | 5.3 g | -5.3 g | 0% | 15 | $0.026 | 4.9 s | 10.0 s |
| Sonnet + G3.6 Flash | 6.0 g | -6.0 g | 11% | 14 | $0.024 | 4.9 s | 10.0 s |
| Sonnet + G3.7 Flash + G3.6 Flash | 6.0 g | -6.0 g | 0% | 10 | $0.027 | 6.5 s | 11.2 s |
| G3.7 Flash + G3.6 Flash + G3.5 Lite | 6.1 g | -6.1 g | 0% | 20 | $0.0088 | 6.5 s | 11.2 s |
| G3.6 Flash + G3.5 Lite | 6.4 g | -6.4 g | 0% | 23 | $0.0058 | 4.8 s | 10.0 s |
| G3.7 Flash + G3.6 Flash | 7.1 g | -7.1 g | 0% | 20 | $0.0071 | 6.5 s | 11.2 s |

### Most accurate within a budget (1–3 models)

| Budget per photo | Models | Carb error | Bias | >10 g off | kcal error | $ per photo | Time avg | Time p90 |
|---|---|---|---|---|---|---|---|---|
| ≤ $0.0020 | G3.5 Lite | 4.1 g | -4.1 g | 0% | 20 | $0.0016 | 1.8 s | 2.6 s |
| ≤ $0.0050 | G3.5 Lite | 4.1 g | -4.1 g | 0% | 20 | $0.0016 | 1.8 s | 2.6 s |
| ≤ $0.010 | G3.5 Lite | 4.1 g | -4.1 g | 0% | 20 | $0.0016 | 1.8 s | 2.6 s |
| ≤ $0.020 | G3.5 Lite | 4.1 g | -4.1 g | 0% | 20 | $0.0016 | 1.8 s | 2.6 s |
| any | G3.5 Lite | 4.1 g | -4.1 g | 0% | 20 | $0.0016 | 1.8 s | 2.6 s |

### All models together

| Models | Carb error | Bias | >10 g off | kcal error | $ per photo | Time avg | Time p90 |
|---|---|---|---|---|---|---|---|
| all models | 5.3 g | -5.3 g | 0% | 13 | $0.029 | 6.5 s | 11.2 s |
| all models, without low-confidence answers | 5.3 g | -5.3 g | 0% | 13 | $0.029 | 6.5 s | 11.2 s |

Without low-confidence answers: answers where the model said its confidence is low are left out of the average (all are kept when every answer of the round is low).

## Carb error by self-reported confidence

Does the model's own confidence (low / medium / high) predict its error? If low answers are not clearly worse, leaving them out of the average does not help.

| Model | Low: calls | Low: error | Low: bias | Medium: calls | Medium: error | Medium: bias | High: calls | High: error | High: bias |
|---|---|---|---|---|---|---|---|---|---|
| G3.5 Lite | 0 | – | – | 1 | 10.0 g | -10.0 g | 8 | 3.4 g | -3.4 g |
| G3.7 Flash | 0 | – | – | 0 | – | – | 9 | 6.0 g | -6.0 g |
| Sonnet | 0 | – | – | 9 | 7.8 g | -3.6 g | 0 | – | – |
| G3.6 Flash | 0 | – | – | 0 | – | – | 9 | 8.6 g | -8.6 g |

## Failed calls

None.

## Prices used

| Model id | Input $/1M | Output $/1M | Note |
|---|---|---|---|
| `claude-sonnet-5-5` | 2.00 | 10.00 | Anthropic list price (checked 2026-12-03) |
| `gemini-3.7-flash` | 0.75 | 3.75 | introductory price until 2026-12-31; 1.50 / 7.50 from 2027-01-01 |
| `gemini-3.6-flash` | 0.75 | 3.75 | introductory price until 2026-12-31; 1.50 / 7.50 from 2027-01-01 |
| `gemini-3.5-flash-lite` | 0.30 | 2.50 | Google AI Studio paid tier (checked 2026-12-03) |
