"""Run one P12 corpus sample in fresh JVMs. Run the corpus controller in the foreground under the shared benchmark lock."""
import argparse
import os
from pathlib import Path
import re
import subprocess

parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument("mode", choices=["java", "native"])
parser.add_argument("scratch", type=Path, help="prepared directory with classes, loader.cp, models and native library")
parser.add_argument("--threads", type=int, help="defaults to the processor count from TOOL-2")
args = parser.parse_args()
scratch = args.scratch.resolve()
options = os.environ.get("JAVA_TOOL_OPTIONS", "")
found = re.search(r"-XX:ActiveProcessorCount=(\d+)", options)
threads = args.threads or (int(found[1]) if found else os.cpu_count())
timed = args.mode == "native" or threads in (1, 16)
java = ["java", "--enable-preview", "--enable-native-access=ALL-UNNAMED", "--add-modules", "jdk.incubator.vector",
        f"-XX:ActiveProcessorCount={threads}", "-Xmx12g", "-cp",
        str(scratch / "classes") + os.pathsep + (scratch / "loader.cp").read_text().strip()]
rows = []
for path in (scratch / "models").read_text().splitlines():
    if args.mode == "native":
        command = ["ClusterReference", str(scratch / "hierarchy-timing.so"), "clod", path]
    else:
        command = ["HierarchyCompare", str(threads), "time" if timed else "check", path]
    result = subprocess.run(java + command, check=True, text=True, stdout=subprocess.PIPE)
    line = result.stdout.splitlines()[-1]
    print(line, flush=True)
    rows.append(line)
# Keep independent samples for median times and verify every repeat in the scoring step.
with (scratch / f"{args.mode}-{threads}.tsv").open("a") as output:
    print(*rows, sep="\n", file=output)
