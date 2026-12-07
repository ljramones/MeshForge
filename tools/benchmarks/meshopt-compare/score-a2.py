"""Score the 42 paired SIMP-2 observations. Per-mesh summaries are diagnostic."""
import csv
import math
import sys
from pathlib import Path
from statistics import geometric_mean


def load(path):
    corpus = Path(__file__).resolve().parents[2] / "corpus/corpus.tsv"
    with corpus.open() as source:
        assets = [Path(row["model"].split("|")[0]).name
                  for row in csv.DictReader(source, delimiter="\t") if row["set"] == "A"]
    with path.open() as source:
        rows = list(csv.DictReader(source, delimiter="\t"))
    expected = {(asset, ratio) for asset in assets for ratio in (.5, .1, .01)}
    keys = {(r["asset"], float(r["target"])) for r in rows}
    if keys != expected or len(rows) != len(expected):
        sys.exit("Expected exactly one row per acceptance asset and target")
    return assets, rows


def ratios(row):
    counts = [int(row[f"{impl}_triangles"]) for impl in ("java", "native")]
    if abs(counts[0] - counts[1]) > .02 * counts[1]:
        sys.exit(f"Unmatched resolution on {row['asset']} at {row['target']}: {counts}")
    result = []
    for metric in ("ms", "max", "rms"):
        values = [row[f"{impl}_{metric}"] for impl in ("java", "native")]
        if counts == [0, 0] and metric != "ms" and values == ["", ""]:
            result.append(None)
            continue
        if not all(values):
            sys.exit(f"Missing {metric} for a nonempty comparison on {row['asset']}")
        a, b = map(float, values)
        if not all(math.isfinite(x) and x >= 0 for x in (a, b)) or (metric == "ms" and min(a, b) <= 0):
            sys.exit(f"Invalid {metric} measurement on {row['asset']}")
        # A pair of exact outputs has unit relative error.
        result.append(a / b if b else (math.inf if a else 1.0))
    return result


def means(rows):
    result = []
    for column in zip(*(ratios(row) for row in rows)):
        values = [value for value in column if value is not None]
        if not values:
            result.append(math.nan)
        elif math.inf in values:
            result.append(math.inf)
        elif 0 in values:
            result.append(0)
        else:
            result.append(geometric_mean(values))
    return result


if __name__ == "__main__":
    assets, rows = load(Path(sys.argv[1]))
    print("asset\ttime\tmaximum\trms")
    for asset in assets:
        print(asset, *(f"{x:.6f}" for x in means([r for r in rows if r["asset"] == asset])), sep="\t")
    scores = means(rows)
    print("ALL", *(f"{x:.6f}" for x in scores), sep="\t")
    defined = sum(ratios(r)[1] is not None for r in rows)
    print(f"Speed pairs {len(rows)}. Defined surface-distance pairs {defined} of {len(rows)}.")
    for row in rows:
        if ratios(row)[1] is None:
            print(f"Undefined surface distance on {row['asset']} at {row['target']} (both returned zero triangles).")
    if not all(value <= limit for value, limit in zip(scores, (2, 1.2, 1.2))):
        sys.exit(1)
    # A complete pass requires a defined distance for every requested pair.
    sys.exit(0 if defined == len(rows) else 2)
