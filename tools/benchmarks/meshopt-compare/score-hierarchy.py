"""Gate the 14 P12 hierarchies against P10 and print one auditable row per asset."""
import csv
import math
import statistics
import sys
from collections import defaultdict
from pathlib import Path

scratch = Path(sys.argv[1])
reference = defaultdict(list)
with (Path(__file__).parent / "results/p10-clod.tsv").open() as source:
    for row in csv.DictReader(source, delimiter="\t"):
        reference[row["asset"]].append(row)


def samples(language, threads):
    data = defaultdict(list)
    with (scratch / f"{language}-{threads}.tsv").open() as source:
        for asset, *columns in csv.reader(source, delimiter="\t"):
            data[asset].append(columns)
    if data.keys() != reference.keys() or any(len(r) != 3 for r in data.values()):
        raise ValueError(f"Expected 3 complete corpus runs for {language} at {threads} threads")
    return data


def time_ms(rows):
    times = [float(row[-1]) for row in rows]
    if not all(math.isfinite(t) and t > 0 for t in times):
        raise ValueError(f"Invalid timing: {times}")
    return statistics.median(times)


java = {n: samples("java", n) for n in (1, 2, 8, 16)}
native = {n: samples("native", n) for n in (1, 16)}
out = csv.writer(sys.stdout, delimiter="\t", lineterminator="\n")
out.writerow("asset java_levels p10_levels java_clusters p10_clusters java_triangles p10_triangles "
             "java_mean_reduction_pct p10_mean_reduction_pct links violations crc32c "
             "java_1_ms native_1_ms java_16_ms native_16_ms".split())
for asset, levels in reference.items():
    rows = [r for measurements in java.values() for r in measurements[asset]]
    if any(r[:-1] != rows[0][:-1] for r in rows):
        raise ValueError(f"{asset}: non-deterministic hierarchy")
    depth, clusters, triangles, reduction, links, violations, crc = rows[0][:-1]
    rc = sum(int(r["new_clusters"]) for r in levels)
    rt = sum(int(r["new_triangles"]) for r in levels)
    rr = statistics.mean(float(r["reduction_pct"]) for r in levels[1:])
    if any((int(c), int(t)) != (rc, rt) for m in native.values() for c, t, _ in m[asset]):
        raise ValueError(f"{asset}: measured native topology differs from P10")
    if int(violations) or abs(int(clusters)-rc) > rc*.10 or abs(int(triangles)-rt) > rt*.10 or abs(float(reduction)-rr) > 10:
        raise ValueError(f"{asset}: hierarchy outside the P12 gates")
    times = [time_ms(m[n][asset]) for n in (1, 16) for m in (java, native)]
    out.writerow([asset, depth, len(levels), clusters, rc, triangles, rt, reduction, f"{rr:.6f}",
                  links, violations, crc, *(f"{ms:.3f}" for ms in times)])
