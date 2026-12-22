"""Download all Nutrition5k dishes that have an overhead photo, for PhotoBenchmarkTest.

    python -I script/benchmark/nutrition5k_download.py [out_dir]      (default: script/benchmark/test_meals_data_input)

Writes per dish <dish_id>.png (overhead RGB photo, 640x480), plus labels.csv:

    file,carbs_g,kcal,mass_g,fat_g,protein_g,split,usable,user_input

user_input is the user's description sent with the photo (e.g. "pierogi ruskie i smietana"); fill it in to test with
a description, leave it empty for none. A re-run keeps the user_input of the rows already in labels.csv.

Order of labels.csv (the benchmark takes the first N rows): rows already in an existing labels.csv keep their place,
then the dishes usable for a carb benchmark (at least MIN_CARBS g carbs and kcal that agree with the macros) from the
official RGB test split, then those from the train split, then all other dishes - each group in a fixed pseudo-random
order. Existing photos are kept, so the script can be re-run to resume. Only the standard library is used.
Data: Google's public Nutrition5k bucket (CC BY 4.0).
"""
import csv
import io
import json
import random
import sys
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

BUCKET = "nutrition5k_dataset"
BASE = f"https://storage.googleapis.com/{BUCKET}/nutrition5k_dataset"
METADATA = ["metadata/dish_metadata_cafe1.csv", "metadata/dish_metadata_cafe2.csv"]
SPLITS = {"test": "dish_ids/splits/rgb_test_ids.txt", "train": "dish_ids/splits/rgb_train_ids.txt"}
MIN_CARBS = 10
MAX_ATWATER_DIFF = 0.15
SEED = 5000
WORKERS = 16
COLUMNS = ["file", "carbs_g", "kcal", "mass_g", "fat_g", "protein_g", "split", "usable", "user_input"]


def fetch(path):
    with urllib.request.urlopen(f"{BASE}/{path}", timeout=120) as response:
        return response.read()


def overhead_dish_ids():
    """Dish ids that have imagery/realsense_overhead/<id>/rgb.png (listed through the GCS JSON API)."""
    ids, token = [], None
    params = {"prefix": "nutrition5k_dataset/imagery/realsense_overhead/", "matchGlob": "**/rgb.png",
              "fields": "items(name),nextPageToken", "maxResults": "1000"}
    while True:
        if token:
            params["pageToken"] = token
        url = f"https://storage.googleapis.com/storage/v1/b/{BUCKET}/o?" + urllib.parse.urlencode(params)
        with urllib.request.urlopen(url, timeout=120) as response:
            page = json.load(response)
        ids += [item["name"].split("/")[-2] for item in page.get("items", [])]
        token = page.get("nextPageToken")
        if not token:
            return ids


def load_metadata():
    dishes = {}
    for path in METADATA:
        for row in csv.reader(io.StringIO(fetch(path).decode("utf-8"))):
            # dish_id, total_calories, total_mass, total_fat, total_carb, total_protein, ingredients...
            dishes[row[0]] = {"kcal": float(row[1]), "mass_g": float(row[2]), "fat_g": float(row[3]),
                              "carbs_g": float(row[4]), "protein_g": float(row[5])}
    return dishes


def usable(dish):
    if dish["carbs_g"] < MIN_CARBS or dish["kcal"] <= 0:
        return False
    atwater = 4 * dish["carbs_g"] + 4 * dish["protein_g"] + 9 * dish["fat_g"]
    return abs(atwater - dish["kcal"]) / dish["kcal"] <= MAX_ATWATER_DIFF


def download(out, dish_id):
    target = out / f"{dish_id}.png"
    if not target.exists() or target.stat().st_size == 0:
        data = fetch(f"imagery/realsense_overhead/{dish_id}/rgb.png")
        tmp = target.with_suffix(".part")
        tmp.write_bytes(data)
        tmp.replace(target)


def main():
    out = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(__file__).with_name("test_meals_data_input")
    out.mkdir(parents=True, exist_ok=True)

    metadata = load_metadata()
    split_of = {}
    for split, path in SPLITS.items():
        for dish_id in fetch(path).decode("utf-8").split():
            split_of[dish_id] = split
    photos = set(overhead_dish_ids())
    dish_ids = sorted(d for d in photos if d in metadata)
    print(f"{len(photos)} dishes with an overhead photo, {len(dish_ids)} of them with nutrition data")

    labels_csv = out / "labels.csv"
    kept, user_input = [], {}
    if labels_csv.exists():
        with open(labels_csv, encoding="utf-8", newline="") as f:
            for r in csv.DictReader(f):
                dish_id = Path(r["file"]).stem
                if dish_id in metadata and dish_id not in user_input:
                    kept.append(dish_id)
                    user_input[dish_id] = r.get("user_input") or ""
    rest = [d for d in dish_ids if d not in set(kept)]
    groups = [[d for d in rest if usable(metadata[d]) and split_of.get(d) == "test"],
              [d for d in rest if usable(metadata[d]) and split_of.get(d) != "test"],
              [d for d in rest if not usable(metadata[d])]]
    for group in groups:
        random.Random(SEED).shuffle(group)
    order = kept + [d for group in groups for d in group]

    done = 0
    with ThreadPoolExecutor(WORKERS) as pool:
        for future in [pool.submit(download, out, d) for d in order]:
            future.result()
            done += 1
            if done % 250 == 0 or done == len(order):
                print(f"{done}/{len(order)} photos")

    with open(labels_csv, "w", newline="", encoding="utf-8") as f:
        writer = csv.writer(f)
        writer.writerow(COLUMNS)
        for d in order:
            m = metadata[d]
            writer.writerow([f"{d}.png", round(m["carbs_g"], 1), round(m["kcal"]), round(m["mass_g"]),
                             round(m["fat_g"], 1), round(m["protein_g"], 1), split_of.get(d, ""),
                             "yes" if usable(m) else "no", user_input.get(d, "")])
    print(f"Wrote {len(order)} meals to {labels_csv} "
          f"({sum(usable(metadata[d]) for d in order)} usable for the carb benchmark)")


if __name__ == "__main__":
    main()
