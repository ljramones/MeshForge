# Performance Baseline and Gate

This project uses a benchmark baseline gate for high-confidence performance tracking.

## Baseline Source

- File: `perf/baseline.csv`
- Format:
  - `benchmark`: full JMH benchmark id
  - `baseline`: expected baseline score in `ms/op`
  - `tolerance`: allowed slowdown percentage before failure
  - `fixture`: optional JMH fixture parameter for a real-asset benchmark

## Geometry review measurements

Phase 5 added twelve forked JMH baselines covering four operations on three committed meshes. The verification run passed all twelve. The Phase 2 handedness change put tangent generation over its limit through Phase 5. Phase 5b repaired the regression and refreshed the synthetic cache, pipeline and weld references. [Measurements and reproduction](performance-profile.md)

## Earlier measurements

The December 2026 run includes the full CPU benchmark suite and a matched Metal and Vulkan geometry upload comparison. All five existing gate checks passed after the packing fix, including realtime packing at 1.243 ms/op. [Measurements and reproduction](meshforge-backend-benchmarks.md)

- Date: February 22, 2026 (full outside-suite run captured)
- Environment: outside sandbox, JDK 25.0.1, forked JMH runs
- Methodology update: `MeshOpsBenchmark` state setup uses `@Setup(Level.Iteration)` to avoid per-invocation fixture copy inflating op timings.
- Synthetic baseline references after the December geometry review:
  - `OptimizeVertexCacheBenchmark.optimizeAndMeasureAcmr`: `22.241 ms/op`
  - `MeshPipelineBenchmark.realtimePipeline`: `19.249 ms/op`
  - `MeshPackerBenchmark.packRealtime`: `1.242 ms/op`
  - `MeshOpsBenchmark.weld`: `2.584 ms/op`
  - `MeshOpsBenchmark.recalculateTangents`: `1.123 ms/op`

Note: baseline values above are policy-gated references in `perf/baseline.csv`; refresh only after explicit review.

## Run the Perf Gate

Run outside sandbox on a stable machine profile:

```bash
./scripts/perf-gate.sh
```

Optional overrides:

```bash
JMH_FORKS=3 JMH_WARMUP_ITER=7 JMH_MEASURE_ITER=12 ./scripts/perf-gate.sh
```

Perf gate output:
- writes JMH CSV to `perf/results/jmh-<timestamp>.csv`
- compares each baseline row against current run
- exits non-zero on regression

## Baseline Maintenance

Update baseline only when a performance change is intentional and reviewed.

Suggested process:
1. Run `./scripts/perf-gate.sh` and inspect `perf/results/*.csv`.
2. If improvements are real and consistent, update `perf/baseline.csv`.
3. Include benchmark evidence in commit/PR notes.

## Measurement Discipline

- Keep CPU power mode fixed.
- Avoid background load during benchmark runs.
- Use the same JVM version for baseline comparisons.
- Do not run `mvn test` and `-Pbench` benchmark compilation in parallel.
