# Parallel weld, normals and tangents

The default fixture is `fixtures/baseline/xyzrgb_dragon.obj` with 249,882 triangles.
The two tangent rows use smooth normals and an XY projection for missing UVs. Every
operation reads a fresh copy of its input. The fingerprint includes the TOOL-2 CRC of
indices and attribute words, the draw ranges and the weld remap when present.

Use JDK 25 and the project’s pinned dependencies. Set `lock_wrapper` to the host’s
shared bounded benchmark-lock wrapper. From the repository root, prepare the classpath,
then run the full determinism sweep in the foreground through the wrapper. The sweep
checks each of 1, 2, 8 and all available processors three times.

```sh
tool=tools/benchmarks/parallel-ops/run.sh
scratch=$(mktemp -d)
"$tool" prepare "$scratch"
"$lock_wrapper" python3 tools/benchmarks/meshopt-compare/determinism.py -- "$tool" check "$scratch"
```

For scaling, use separate classpaths built from P8 and pre-P8 main. Set
`main_checkout` to the local control checkout. Run the measurement on the M4 Max
through the shared foreground lock. Each operation runs in a fresh JVM. Load,
copy, attribute preparation and fingerprinting stay outside the timer. Each cell
is the median of three JVM medians (three warm-ups and seven measured calls per
JVM). The report includes both default-pool controls and the percent change in
P8 time against main. The TSV preserves the three samples and the output CRC.
Supply `--asset PATH` to select a different mesh.

```sh
main_scratch=$(mktemp -d)
"$tool" prepare "$main_scratch" "$main_checkout"
"$lock_wrapper" python3 tools/benchmarks/parallel-ops/scaling.py \
  "$scratch" "$main_scratch" "$scratch/scaling.tsv"
```

The JMH guard results use the limits in `perf/baseline.csv` and the standard two
forks, five warm-up iterations and ten measurements per fork. To reproduce the
default-pool sweep, run `scripts/perf-gate.sh` under the same benchmark lock. For
the one-processor comparison, set both CPU options before invoking the wrapper.
Run the same benchmarks on pre-P8 main and on P8 with that setting.

The [guard table](guards.tsv) retains the first sweep and the separate normals
checks on the final kernel. Each number is in ms/op. The default-pool result uses
the final normals check where available. RevitHouse is diagnostic under the
repository's existing guard policy. Blank cells mark combinations that were not
measured.

### Matched measurements on main and P8

The paired run uses the affected weld, normal, tangent and realtime pipeline
rows, plus shadow indices (shared vertex identity code) and the standalone
tangent-repair control. Both sides read the same OBJ files and use the compiled
JMH test classes from main. Only the core and loader production class
directories switch. Run each benchmark and fixture four times under one
acquisition of the shared lock, alternating main and P8. The historical rows in
`matched.tsv` used main, P8, P8, main. Each invocation
starts one fresh JVM fork. Retain both fork means for each revision.

Use JDK 25 and the classpath from `scripts/run-jmh.sh`. Run from main’s repository
root so both builds resolve the same fixtures. Give the two main test directories
and the selected production directories precedence over the Maven dependencies.

```sh
java --enable-preview --add-modules jdk.incubator.vector -cp "$classpath" \
  org.openjdk.jmh.Main "$benchmark_regex" -f 1 -wi 5 -i 10 -t 1 -foe true \
  -rf json -rff "$fork_result"
```

Add `-p fixture="$fixture"` to select a real mesh. The published run uses the
default common pool. For the one-processor run, set
`JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=1 -Djava.util.concurrent.ForkJoinPool.common.parallelism=1"`
for both sides. JMH uses the timing intervals declared by each benchmark.
