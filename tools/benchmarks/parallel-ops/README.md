# Parallel weld, normals and tangents

The default fixture is `fixtures/baseline/xyzrgb_dragon.obj` with 249,882 triangles.
The two tangent rows use smooth normals and an XY projection for missing UVs. Every
operation reads a fresh copy of its input. The fingerprint includes the TOOL-2 CRC of
indices and attribute words, the draw ranges and the weld remap when present.

Use JDK 25 and the project’s pinned dependencies. From the repository root, prepare
the classpath and run three checks at each of 1, 2, 8 and all available processors.

```sh
tool=tools/benchmarks/parallel-ops/run.sh
scratch=$(mktemp -d)
"$tool" prepare "$scratch"
python3 tools/benchmarks/meshopt-compare/determinism.py -- "$tool" check "$scratch"
```

For timings, invoke the command below through the shared bounded benchmark lock on
the M4 Max. Each operation runs in a fresh JVM. Load, copy, attribute preparation and
fingerprinting are outside the timer. Record the median of seven calls after three warm-ups in each JVM.
Repeat the loop in three fresh JVMs per operation and worker count, then take the
median of those three samples. An optional asset path after the scratch directory
selects a different mesh.

```sh
for processors in 1 8 16; do
  JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=$processors -Djava.util.concurrent.ForkJoinPool.common.parallelism=$processors" \
    "$lock_wrapper" "$tool" time "$scratch"
done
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
