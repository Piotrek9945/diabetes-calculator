"""Build a dated markdown report from one or more PhotoBenchmarkTest runs.

    python -I script/benchmark/report.py --labels <photos>/labels.csv --name nutrition5k \
        --date "2026-12-03 12:40" --out docs/benchmark-reports \
        --run <run1>/results.csv <run1>/test.log [--run <run2>/results.csv <run2>/test.log ...]

Each run is the per-call CSV written by PhotoBenchmarkTest and the Gradle log of that test run (-i output); the log
holds the token usage the estimators print, which gives the cost. Several runs (e.g. Claude and Gemini measured
separately on the same photos) are merged, so a model must appear in only one run.

Writes <out>/<yyyy-mm-dd_hhmm>_<name>.md and a .csv with all calls next to it (characters not allowed in a file
name become _). Only the standard library is used.
"""
import argparse
import csv
import itertools
import json
import math
import random
import re
import statistics as st
from collections import Counter, defaultdict
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
BIG_CARB_ERROR = 10
LARGE_MEAL = 30
BUDGETS = [0.002, 0.005, 0.01, 0.02, None]
BOOTSTRAP = 1000


def read_labels(path):
    """file -> (carbs_g, kcal, user_input); user_input is the optional last column, "" when missing."""
    with open(path, encoding="utf-8", newline="") as f:
        return {r["file"]: (float(r["carbs_g"]), float(r["kcal"]), (r.get("user_input") or "").strip())
                for r in csv.DictReader(f)}


def read_prices(path):
    with open(path, encoding="utf-8") as f:
        return {r["model"]: (float(r["input_usd_per_mtok"]), float(r["output_usd_per_mtok"]), r["note"])
                for r in csv.DictReader(f)}


def read_model_ids(config):
    """label -> model id from ai.models in application.yml (model: line followed by label: line)."""
    text = config.read_text(encoding="utf-8")
    return {label.strip(): model for model, label in re.findall(r"model:\s*(\S+)\s*\n\s*label:\s*(.+)", text)}


def read_usage(log):
    """model id -> list of (input tokens, output tokens incl. thinking), one entry per answered API call."""
    usage = defaultdict(list)
    for line in log.read_text(encoding="utf-8", errors="replace").splitlines():
        m = re.search(r"Claude (\S+) usage: .*?inputTokens=(\d+), outputTokens=(\d+)", line)
        if m:
            usage[m.group(1)].append((int(m.group(2)), int(m.group(3))))
            continue
        m = re.search(r"Gemini (\S+) usage: (\{.*\})", line)
        if m:
            u = json.loads(m.group(2))
            usage[m.group(1)].append((u.get("promptTokenCount", 0),
                                      u.get("candidatesTokenCount", 0) + u.get("thoughtsTokenCount", 0)))
    return usage


def read_calls(path, run):
    with open(path, encoding="utf-8") as f:
        rows = [r for r in csv.DictReader(f) if r["model"] != "AVG"]
    return [{"run": run, "file": r["file"], "repeat": int(r["repeat"]), "model": r["model"],
             "carbs": int(r["carbs_g"]) if r["carbs_g"] else None, "kcal": int(r["kcal"]) if r["kcal"] else None,
             "seconds": int(r["millis"]) / 1000, "error": r["error"],
             # optional column (reports before 2026-12-03 15:00 have none)
             "confidence": (r.get("confidence") or "").strip().lower()} for r in rows]


def p90(values):
    values = sorted(values)
    return values[min(len(values) - 1, math.ceil(0.9 * len(values)) - 1)]


NAN = float("nan")


def num(value, spec, unit=""):
    """Formats a number; '–' when there was no data (NaN)."""
    return "–" if value is None or math.isnan(value) else f"{value:{spec}}{unit}"


def accuracy(points, labels):
    """points: list of (file, carbs, kcal) -> dict of carb/kcal error measures (NaN when there are no points)."""
    if not points:
        return {"mae": NAN, "mape": NAN, "bias": NAN, "big": NAN, "kcal": NAN}
    errors = [carbs - labels[f][0] for f, carbs, _ in points]
    return {"mae": st.mean(map(abs, errors)),
            # meals with (almost) no carbs would divide by zero
            "mape": st.mean([abs(e) / labels[f][0] * 100 for e, (f, _, _) in zip(errors, points)
                             if labels[f][0] >= 1] or [NAN]),
            "bias": st.mean(errors),
            "big": 100 * sum(abs(e) > BIG_CARB_ERROR for e in errors) / len(errors),
            "kcal": st.mean(abs(k - labels[f][1]) for f, _, k in points)}


def bootstrap_mae(points, labels, seed=1):
    """95% interval of the carb MAE when the photos are resampled (shows how much is noise)."""
    by_file = defaultdict(list)
    for f, carbs, _ in points:
        by_file[f].append(abs(carbs - labels[f][0]))
    files = list(by_file)
    if not files:
        return NAN, NAN
    rng = random.Random(seed)
    maes = sorted(st.mean(e for f in rng.choices(files, k=len(files)) for e in by_file[f]) for _ in range(BOOTSTRAP))
    return maes[int(0.025 * BOOTSTRAP)], maes[int(0.975 * BOOTSTRAP) - 1]


def combine(models, calls_by_key, rounds, skip_low=False):
    """Average the answering models per round, as the app does. Time = slowest member (calls run in parallel).
    skip_low: leave out answers with confidence "low", unless every answer of the round is low."""
    points, times = [], []
    for f, repeat in rounds:
        members = [calls_by_key.get((m, f, repeat)) for m in models]
        answered = [c for c in members if c and c["carbs"] is not None]
        if skip_low:
            answered = [c for c in answered if c["confidence"] != "low"] or answered
        times.append(max(c["seconds"] for c in members if c))
        if answered:
            points.append((f, round(st.mean(c["carbs"] for c in answered)), round(st.mean(c["kcal"] for c in answered))))
    return points, times


def money(value):
    return f"${value:.4f}" if value < 0.01 else f"${value:.3f}"


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run", nargs=2, action="append", required=True, metavar=("RESULTS_CSV", "TEST_LOG"))
    parser.add_argument("--labels", required=True, type=Path)
    parser.add_argument("--name", default="nutrition5k", help="test name, in the report title and file name")
    parser.add_argument("--date", help="when the benchmark ran, 'yyyy-mm-dd hh:mm' (default: now)")
    parser.add_argument("--out", type=Path, default=ROOT / "docs" / "benchmark-reports")
    parser.add_argument("--prices", type=Path, default=Path(__file__).with_name("prices.csv"))
    parser.add_argument("--config", type=Path, default=ROOT / "src" / "main" / "resources" / "application.yml")
    args = parser.parse_args()

    date = datetime.strptime(args.date, "%Y-%m-%d %H:%M") if args.date else datetime.now()
    labels = read_labels(args.labels)
    prices = read_prices(args.prices)
    model_ids = read_model_ids(args.config)
    calls, usage = [], defaultdict(list)
    for run, (results, log) in enumerate(args.run, 1):
        calls += read_calls(Path(results), run)
        for model, entries in read_usage(Path(log)).items():
            usage[model] += entries

    models = list(dict.fromkeys(c["model"] for c in calls))
    calls_by_key = {(c["model"], c["file"], c["repeat"]): c for c in calls}
    rounds = sorted({(c["file"], c["repeat"]) for c in calls})
    used = sorted({c["file"] for c in calls})
    with_note = sum(1 for f in used if labels[f][2])
    repeats = max(c["repeat"] for c in calls)

    def cost(model):
        model_id = model_ids.get(model)
        if model_id not in prices or not usage.get(model_id):
            return None
        price_in, price_out, _ = prices[model_id]
        return st.mean(i * price_in / 1e6 + o * price_out / 1e6 for i, o in usage[model_id])

    stats = {}
    for m in models:
        mine = [c for c in calls if c["model"] == m]
        points = [(c["file"], c["carbs"], c["kcal"]) for c in mine if c["carbs"] is not None]
        per_photo = defaultdict(list)
        for f, carbs, _ in points:
            per_photo[f].append(carbs)
        times = [c["seconds"] for c in mine]
        stats[m] = {**accuracy(points, labels), "calls": len(mine), "failed": len(mine) - len(points),
                    "ci": bootstrap_mae(points, labels),
                    "spread": st.mean([max(v) - min(v) for v in per_photo.values() if len(v) > 1] or [NAN]),
                    "cost": cost(m), "t_mean": st.mean(times), "t_median": st.median(times), "t_p90": p90(times),
                    "small": accuracy([p for p in points if labels[p[0]][0] < LARGE_MEAL], labels),
                    "large": accuracy([p for p in points if labels[p[0]][0] >= LARGE_MEAL], labels)}
    def by_error(item):
        return (math.isnan(item["mae"]), item["mae"])

    ranked = sorted(models, key=lambda m: by_error(stats[m]))

    combos = []
    for size in (1, 2, 3):
        for members in itertools.combinations(models, size):
            points, times = combine(members, calls_by_key, rounds)
            costs = [stats[m]["cost"] for m in members]
            combos.append({"members": members, **accuracy(points, labels),
                           "cost": None if None in costs else sum(costs),
                           "t_mean": st.mean(times), "t_p90": p90(times)})
    all_points, all_times = combine(models, calls_by_key, rounds)
    all_costs = [stats[m]["cost"] for m in models]
    everything = {"members": ("all models",), **accuracy(all_points, labels),
                  "cost": None if None in all_costs else sum(all_costs),
                  "t_mean": st.mean(all_times), "t_p90": p90(all_times)}
    has_confidence = any(c["confidence"] for c in calls)
    without_low = None
    if has_confidence:
        low_points, _ = combine(models, calls_by_key, rounds, skip_low=True)
        without_low = {**everything, "members": ("all models, without low-confidence answers",),
                       **accuracy(low_points, labels)}

    n_small = sum(1 for f in used if labels[f][0] < LARGE_MEAL)
    lines = [
        f"# Meal photo benchmark {args.name} – {date:%Y-%m-%d %H:%M}",
        "",
        f"- **Date:** {date:%Y-%m-%d %H:%M}",
        f"- **Test name:** {args.name}",
        f"- **Photos:** `{args.labels.parent.name}`",
        f"- **Meals:** {len(used)} of {len(labels)} in labels.csv (the first {len(used)} rows; {n_small} under "
        f"{LARGE_MEAL} g carbs, {len(used) - n_small} with {LARGE_MEAL} g or more; {with_note} with a user note)",
        f"- **Calls per meal per model:** {repeats}",
        f"- **Models:** " + ", ".join(f"{m} (`{model_ids.get(m, '?')}`)" for m in models),
        f"- **Calls:** {len(calls)} in {len(args.run)} run(s); prompt and settings from `ai.models` "
        f"(effort as configured)",
        "- **Produced by:** `script/benchmark/run_photo_benchmark.cmd` → `PhotoBenchmarkTest` + "
        "`script/benchmark/report.py`",
        "",
        "Carb error = |estimate − true carbs| per call. Bias > 0 means the model gives too many carbs (too much "
        "insulin). "
        f"\">{BIG_CARB_ERROR} g\" = share of calls more than {BIG_CARB_ERROR} g off (about 1 U of insulin or more). "
        "Spread = mean difference between the highest and lowest answer for the same photo. Cost per photo is from "
        "the measured token usage and `script/benchmark/prices.csv`. Time = seconds until the model's answer arrived. "
        f"The 95% interval shows how much the carb error could move with other photos; models whose intervals overlap "
        f"are not clearly different.",
        "",
        "## Models",
        "",
        "| Model | Carb error | 95% interval | Carb error % | Bias | >10 g off | kcal error | Spread | Failed | "
        "$ per photo | Time avg | Time median | Time p90 |",
        "|---|---|---|---|---|---|---|---|---|---|---|---|---|",
    ]
    for m in ranked:
        s = stats[m]
        lines.append(f"| {m} | {num(s['mae'], '.1f', ' g')} | {num(s['ci'][0], '.1f')}–{num(s['ci'][1], '.1f', ' g')} | "
                     f"{num(s['mape'], '.0f', '%')} | {num(s['bias'], '+.1f', ' g')} | {num(s['big'], '.0f', '%')} | "
                     f"{num(s['kcal'], '.0f')} | {num(s['spread'], '.1f', ' g')} | "
                     f"{s['failed']}/{s['calls']} | {money(s['cost']) if s['cost'] is not None else '?'} | "
                     f"{s['t_mean']:.1f} s | {s['t_median']:.1f} s | {s['t_p90']:.1f} s |")

    lines += ["", f"## Small vs large meals (split at {LARGE_MEAL} g carbs)", "",
              f"| Model | Error < {LARGE_MEAL} g | Bias < {LARGE_MEAL} g | Error ≥ {LARGE_MEAL} g | "
              f"Bias ≥ {LARGE_MEAL} g |",
              "|---|---|---|---|---|"]
    for m in ranked:
        s = stats[m]
        lines.append(f"| {m} | {num(s['small']['mae'], '.1f', ' g')} | {num(s['small']['bias'], '+.1f', ' g')} | "
                     f"{num(s['large']['mae'], '.1f', ' g')} | {num(s['large']['bias'], '+.1f', ' g')} |")

    def combo_row(c):
        return (f"| {' + '.join(c['members'])} | {num(c['mae'], '.1f', ' g')} | {num(c['bias'], '+.1f', ' g')} | "
                f"{num(c['big'], '.0f', '%')} | {num(c['kcal'], '.0f')} | {money(c['cost']) if c['cost'] is not None else '?'} | {c['t_mean']:.1f} s | "
                f"{c['t_p90']:.1f} s |")

    header = ["| Models | Carb error | Bias | >10 g off | kcal error | $ per photo | Time avg | Time p90 |",
              "|---|---|---|---|---|---|---|---|"]
    lines += ["", "## Combinations",
              "",
              "The app sends the photo to all enabled models at once, waits for all of them, and uses the rounded "
              "mean. Below, that is simulated from the same calls: carbs are averaged per call round, the time is the "
              "slowest member's.",
              "", "### Best 10 combinations of 2–3 models (by carb error)", ""] + header
    lines += [combo_row(c) for c in sorted((c for c in combos if len(c["members"]) > 1 and not math.isnan(c["mae"])),
                                           key=by_error)[:10]] or ["| (fewer than 2 models) | | | | | | | |"]
    lines += ["", "### Most accurate within a budget (1–3 models)", "",
              "| Budget per photo | " + header[0][2:], "|---|" + header[1][1:]]
    for budget in BUDGETS:
        affordable = [c for c in combos if c["cost"] is not None and not math.isnan(c["mae"])
                      and (budget is None or c["cost"] <= budget)]
        if affordable:
            best = min(affordable, key=lambda c: c["mae"])
            lines.append(f"| {'any' if budget is None else '≤ ' + money(budget)} " + combo_row(best))
    lines += ["", "### All models together", ""] + header + [combo_row(everything)]
    if without_low:
        lines.append(combo_row(without_low))
        lines += ["", "Without low-confidence answers: answers where the model said its confidence is low are left "
                  "out of the average (all are kept when every answer of the round is low)."]

    lines += ["", "## Carb error by self-reported confidence", ""]
    if not has_confidence:
        lines.append("No confidence in these results (recorded since 2026-12-03 15:00).")
    else:
        lines += ["Does the model's own confidence (low / medium / high) predict its error? If low answers are not "
                  "clearly worse, leaving them out of the average does not help.", "",
                  "| Model | Low: calls | Low: error | Low: bias | Medium: calls | Medium: error | Medium: bias | "
                  "High: calls | High: error | High: bias |",
                  "|---|---|---|---|---|---|---|---|---|---|"]
        for m in ranked:
            cells = []
            for level in ("low", "medium", "high"):
                pts = [(c["file"], c["carbs"], c["kcal"]) for c in calls
                       if c["model"] == m and c["carbs"] is not None and c["confidence"] == level]
                a = accuracy(pts, labels)
                cells += [str(len(pts)), num(a["mae"], ".1f", " g"), num(a["bias"], "+.1f", " g")]
            lines.append(f"| {m} | " + " | ".join(cells) + " |")

    failures = Counter((c["model"], c["error"]) for c in calls if c["carbs"] is None)
    lines += ["", "## Failed calls", ""]
    lines += [f"- {m}: {error} ({n}×)" for (m, error), n in failures.most_common()] or ["None."]

    lines += ["", "## Prices used", "", "| Model id | Input $/1M | Output $/1M | Note |", "|---|---|---|---|"]
    for m in models:
        model_id = model_ids.get(m)
        if model_id in prices:
            price_in, price_out, note = prices[model_id]
            lines.append(f"| `{model_id}` | {price_in:.2f} | {price_out:.2f} | {note} |")

    args.out.mkdir(parents=True, exist_ok=True)
    name = re.sub(r'[\\/:*?"<>|\s]+', "_", args.name.strip()).strip("._") or "nutrition5k"
    stem = f"{date:%Y-%m-%d_%H%M}_{name}"
    report = args.out / f"{stem}.md"
    report.write_text("\n".join(lines) + "\n", encoding="utf-8")
    with open(args.out / f"{stem}.csv", "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(["run", "file", "repeat", "model", "model_id", "true_carbs_g", "carbs_g", "true_kcal", "kcal",
                         "seconds", "error", "confidence"])
        for c in calls:
            writer.writerow([c["run"], c["file"], c["repeat"], c["model"], model_ids.get(c["model"], ""),
                             labels[c["file"]][0], c["carbs"] if c["carbs"] is not None else "",
                             labels[c["file"]][1], c["kcal"] if c["kcal"] is not None else "", c["seconds"],
                             c["error"], c["confidence"]])
    print(f"Report: {report}")


if __name__ == "__main__":
    main()
