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
        a, b = (float(row[f"{impl}_{metric}"]) for impl in ("java", "native"))
        if not all(math.isfinite(x) and x >= 0 for x in (a, b)) or (metric == "ms" and min(a, b) <= 0):
            sys.exit(f"Invalid {metric} measurement on {row['asset']}")
        # A pair of exact outputs has unit relative error.
        result.append(a / b if b else (math.inf if a else 1.0))
    return result


def means(rows):
    columns = zip(*(ratios(row) for row in rows))
    return [math.inf if math.inf in col else 0.0 if 0 in col else geometric_mean(col) for col in columns]


if __name__ == "__main__":
    assets, rows = load(Path(sys.argv[1]))
    print("asset\ttime\tmaximum\trms")
    for asset in assets:
        print(asset, *(f"{x:.6f}" for x in means([r for r in rows if r["asset"] == asset])), sep="\t")
    scores = means(rows)
    print("ALL", *(f"{x:.6f}" for x in scores), sep="\t")
    sys.exit(0 if all(value <= limit for value, limit in zip(scores, (2, 1.2, 1.2))) else 1)
