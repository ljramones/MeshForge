"""Measure the dragon operations on P8 and main. Run in the foreground under the shared lock."""
import argparse
import csv
import math
import os
from pathlib import Path
from statistics import median
import subprocess


OPERATIONS = {
    "weld": "Tolerance weld",
    "exact": "Exact weld",
    "crease": "Crease normals",
    "smooth": "Smooth area-angle normals",
    "mikk": "MikkTSpace",
    "lengyel": "Lengyel tangents",
}
TOOL = Path(__file__).resolve().with_name("run.sh")


def measure(scratch, processors, asset):
    env = os.environ.copy()
    # Keep the default-pool control independent of the explicitly sized runs.
    env.pop("JAVA_TOOL_OPTIONS", None)
    if processors != "default":
        env["JAVA_TOOL_OPTIONS"] = (
            f"-XX:ActiveProcessorCount={processors} "
            f"-Djava.util.concurrent.ForkJoinPool.common.parallelism={processors}"
        )
    result = subprocess.run([TOOL, "time", scratch, asset], env=env, text=True,
                            stdout=subprocess.PIPE, check=True)
    rows = {}
    for op, vertices, crc, ms in csv.reader(result.stdout.splitlines(), delimiter="\t"):
        elapsed = float(ms)
        if op in rows or not math.isfinite(elapsed) or elapsed <= 0:
            raise ValueError(f"Invalid timing row for {op}")
        rows[op] = ((int(vertices), crc), elapsed)
    if rows.keys() != OPERATIONS.keys():
        raise ValueError(f"Unexpected operations: {list(rows)}")
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("p8", type=Path, help="prepared scratch directory for P8")
    parser.add_argument("main", type=Path, help="prepared scratch directory for main")
    parser.add_argument("samples", type=Path, help="TSV output for individual fork medians")
    parser.add_argument("--asset", type=Path, default=Path("fixtures/baseline/xyzrgb_dragon.obj"))
    args = parser.parse_args()
    scratch = {"P8": args.p8.resolve(), "main": args.main.resolve()}
    if scratch["P8"] == scratch["main"]:
        parser.error("use a separate prepared directory for each revision")
    samples = {}
    fingerprints = {}
    for repeat in range(3):
        paired = ["main", "P8"] if repeat % 2 == 0 else ["P8", "main"]
        order = [(rev, "default") for rev in paired] + [("P8", n) for n in (1, 8, 16)]
        for rev, processors in order:
            for op, (fingerprint, ms) in measure(scratch[rev], processors, args.asset.resolve()).items():
                if fingerprints.setdefault(op, fingerprint) != fingerprint:
                    raise ValueError(f"Output mismatch: {op}, {rev}, processors={processors}")
                samples.setdefault((op, rev, processors), []).append(ms)

    with args.samples.open("w", newline="") as f:
        writer = csv.writer(f, delimiter="\t", lineterminator="\n")
        writer.writerow(["operation", "revision", "processors", "sample_1_ms", "sample_2_ms",
                         "sample_3_ms", "median_ms", "crc32c"])
        for (op, rev, processors), values in samples.items():
            writer.writerow([op, rev, processors, *[f"{v:.4f}" for v in (*values, median(values))],
                             fingerprints[op][1]])

    print("| Operation | P8 1 (ms) | P8 8 (ms) | P8 16 (ms) | Speed-up at 8 | Speed-up at 16 "
          "| Main default (ms) | P8 default (ms) | Default change vs main |")
    print("|---|---:|---:|---:|---:|---:|---:|---:|---:|")
    for op, label in OPERATIONS.items():
        one, eight, sixteen, default = (median(samples[op, "P8", n]) for n in (1, 8, 16, "default"))
        control = median(samples[op, "main", "default"])
        print(f"| {label} | {one:.3f} | {eight:.3f} | {sixteen:.3f} | {one/eight:.2f}× "
              f"| {one/sixteen:.2f}× | {control:.3f} | {default:.3f} | {(default/control-1)*100:+.1f}% |")


if __name__ == "__main__":
    main()
