"""Turns the server's benchmark capture (ai.capture-dir) into a photo benchmark directory.

Usage: python -I capture_to_labels.py <capture_dir> <out_dir>

Takes the rows of <capture_dir>/requests.csv that have ref_carbs and ref_kcal (the values the user typed in the app
with "Dodaj wartości"), copies the photos the models got (images/sent, from above and from the side) to <out_dir> and
writes <out_dir>/labels.csv (file,side_file,carbs_g,kcal,user_input) for run_photo_benchmark.cmd. Label photos and the
follow-up rounds with answers are skipped. The photos and notes are personal data: keep <out_dir> outside the
repository.
"""
import csv
import os
import shutil
import sys


def main(capture_dir: str, out_dir: str) -> None:
    os.makedirs(out_dir, exist_ok=True)
    rows = []
    with open(os.path.join(capture_dir, "requests.csv"), encoding="utf-8", newline="") as f:
        for r in csv.DictReader(f):
            if not r.get("ref_carbs") or not r.get("ref_kcal"):
                continue
            if r.get("has_label") == "true" or r.get("questions_allowed") == "false":
                continue
            top = copy(capture_dir, r["photo_sent"], out_dir)
            side = copy(capture_dir, r["side_sent"], out_dir) if r.get("side_sent") else ""
            rows.append([top, side, r["ref_carbs"], r["ref_kcal"], r.get("note", "")])
    with open(os.path.join(out_dir, "labels.csv"), "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, lineterminator="\n")
        w.writerow(["file", "side_file", "carbs_g", "kcal", "user_input"])
        w.writerows(rows)
    print(f"{len(rows)} meals with reference values -> {os.path.join(out_dir, 'labels.csv')}")


def copy(capture_dir: str, relative: str, out_dir: str) -> str:
    name = os.path.basename(relative)
    target = os.path.join(out_dir, name)
    if not os.path.exists(target):
        shutil.copyfile(os.path.join(capture_dir, relative), target)
    return name


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(sys.argv[1], sys.argv[2])
