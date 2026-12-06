# MeshForge Performance Profile

Updated December 3, 2026

This document describes how performance is measured and what is currently prioritized.

## December 2026 geometry review

These CPU measurements cover mesh preparation and packing on Apple Silicon with Temurin 25.0.4. The before column uses the Phase 4b merge `a1b8712`. Cache times are medians of seven runs after three warmups. The welded RevitHouse comparison uses three runs after one warmup.

| Fixture | Vertex-cache before (ms) | After (ms) | FIFO16 misses per triangle before | After |
|---|---:|---:|---:|---:|
| Stanford bunny | 166.4 | 17.5 | 0.696 | 0.693 |
| Lucy | 304.1 | 26.6 | 0.678 | 0.678 |
| Dragon | 749.5 | 66.4 | 0.680 | 0.679 |
| Nefertiti | 287.6 | 27.7 | 0.677 | 0.676 |
| RevitHouse, after welding | 1186.5 | 84.7 | — | — |

The nine-vertex search frontier scores live adjacent triangles. Each of RevitHouse’s 444 draws builds adjacency for just the vertices it references. The weld leaves 249,283 vertices for cache optimization. Its LRU32 misses per triangle went from 0.675 to 0.683.

### Pipeline profiles

Each run starts with a fresh copy outside the timer. Values are medians of nine measured runs after six warmups.

| Mesh and operation | Before (ms) | After (ms) |
|---|---:|---:|
| Dragon, normals at 180° | 23.48 | 2.19 |
| Dragon, realtimeFast | 23.52 | 3.46 |
| Dragon, realtime | 1022.48 | 78.29 |
| RevitHouse, realtimeFast | 50.51 | 21.80 |
| RevitHouse, realtime | 1194.69 | 118.02 |

The dragon acquired 5,631 crease vertices during full realtime preparation. On the old optimizer a controlled run with the same 249,882 triangles took 761.2 ms after smooth normals and 984.5 ms after 60° normals. The changed connectivity accounts for most of the earlier full-pipeline slowdown.

| Dragon full pipeline | Before (ms) | After (ms) | Output vertices |
|---|---:|---:|---:|
| Validate | 0.33 | 0.30 | 125,066 |
| Remove degenerates | 0.53 | 0.53 | 125,066 |
| Weld | 2.39 | 2.36 | 125,066 |
| Generate 60° normals | 22.76 | 9.75 | 130,697 |
| Optimize vertex cache and compact | 995.08 | 65.22 | 130,574 |
| Compute bounds | 0.25 | 0.24 | 130,574 |

### Meshlet culling

Each rate uses 200,000 camera/meshlet samples, seed 42, distances of 1.5–5 mesh radii and limits of 64 vertices and 124 triangles. The comparison runs both libraries on the same vertex-cache-optimized source order. A separate five-mesh test included cameras inside the bounds and checked individual triangles for every rejected meshlet. It found zero false culls in 100,000 samples.

| Mesh | Before | After | meshoptimizer at cone weight 0.25, same input |
|---|---:|---:|---:|
| Stanford bunny | 26.9% | 30.8% | 31.5% |
| Lucy | 3.7% | 8.2% | 8.3% |
| Dragon | 8.0% | 12.2% | 12.4% |
| Nefertiti | 17.5% | 22.8% | 22.9% |

Tighter cones add work during clustering. On the dragon’s cache-optimized index stream the builder went from 142.9 ms to 157.3 ms, with 2,609 meshlets in the new partition.

### Reproduce the measurements

```bash
tools/benchmarks/meshopt-compare/run.sh cache
tools/benchmarks/meshopt-compare/run.sh weld
tools/benchmarks/meshopt-compare/run.sh cone
tools/benchmarks/meshopt-compare/run.sh stages
JMH_FILTER='.*RealMeshBenchmark.*' scripts/run-jmh.sh
```

The JMH fixture baseline covers cache optimization, welding, meshlet construction and packing on the bunny, dragon and pre-welded RevitHouse. Each case uses one fork, three one-second warmups and five one-second measurements. The performance gate selects each fixture by its JMH parameter. A second run passed all twelve fixture gates. Four of five synthetic gates passed. The tangent gate measured 2.205 ms on Phase 4b and 2.208 ms on Phase 5, above its existing 1.291 ms limit. [Fixture baselines](../perf/baseline.csv)

### Tangent generation and synthetic gates

The independent reviewer timed the tangent benchmark at 1.11 ms on the review commit,
1.12 ms after Phase 1 and 2.15 ms after the Phase 2 handedness split. Phase 5b accumulates
tangent directions and classifies corner handedness in a single triangle pass. Each vertex
needs at most two frames, so its dense index addresses both groups directly. A mirrored
seam allocates the remapped index buffer on its first actual split.

On the same Apple Silicon host, one fork with three warmups and five measurements passed
all 17 gate rows. The synthetic times below are JMH average time in milliseconds per operation.
The cache, pipeline and weld references use the measured Phase 5 scores rounded to three decimals.

| Synthetic benchmark | Phase 5 | Phase 5b | Baseline | Allowed |
|---|---:|---:|---:|---:|
| Tangent generation | 2.208 | 1.246 | 1.123 | 1.291 |
| Vertex cache and ACMR | 22.241 | 22.224 | 22.241 | 25.577 |
| Full realtime pipeline | 19.249 | 18.760 | 19.249 | 22.136 |
| Weld | 2.584 | 2.627 | 2.584 | 2.972 |

### Phase 6 crease normals and tangent headroom

Tangent generation reuses one corner handedness test when all authored normals are equal.
The 256×256 rich-grid benchmark measured 1.127 ms/op on the M4 Max with Temurin 25.0.4.
The existing tangent gate allows 1.29145 ms/op.

Crease normals process independent position ranges concurrently. Each range visits its
faces in input order, and the final remap numbers split vertices in corner order. The
CRC32C regressions cover indices and all attributes for tangents on the rich grid, Sponza
and Holodeck. Separate CRCs cover vertex counts, indices and normal bits for both meshes below.

| Fixture | 60° normals (ms) | 180° normals (ms) | Ratio | Vertices at 60° |
|---|---:|---:|---:|---:|
| Dragon | 3.914 | 2.247 | 1.742 | 130,697 |
| RevitHouse after weld | 6.083 | 4.018 | 1.514 | 326,052 |

The paired benchmark alternates the angles, copies each input outside the timer, and reports
the median of 31 runs per angle after 15 warmups. Run it with
`tools/benchmarks/meshopt-compare/run.sh creases`. The forked JMH suite separately tracks
`RealMeshBenchmark.normals60` on all three baseline fixtures.

## Priority

1. Correctness and deterministic output
2. Fail-fast validation boundaries
3. Throughput on large real fixtures
4. Allocation control in hot paths

## Measurement Rules

- Use forked JMH runs for publishable numbers.
- Run outside sandbox for stable control socket/profiler behavior.
- The real-fixture benchmarks copy mutable geometry at `Level.Invocation`, outside the timed operation.

Run:

```bash
./scripts/run-jmh.sh
```

Filtered run:

```bash
JMH_FILTER='.*MeshOpsBenchmark.*' ./scripts/run-jmh.sh
```

Perf gate:

```bash
JMH_JAVA_OPTS='--add-modules jdk.incubator.vector' ./scripts/perf-gate.sh
```

## Current Baseline Source

Authoritative gate baseline:
- `perf/baseline.csv`

Methodology and latest tracked values:
- `docs/perf-baseline.md`

February 2026 gate CSV snapshot:
- `perf/results/jmh-20260222-191649.csv`

## Notes on welding and packing

Welding searches neighboring cells and compares each candidate to the first surviving representative. Realtime normal packing uses the Vectrix scalar encoders in both packers. `MeshPackerBenchmark` and `RealMeshBenchmark.pack` exercise interleaved packing.

The current `MeshPacker` supports interleaved packing. The API also declares a multi-stream layout mode.

## Milestone A measurement baseline

Measured on the 16-core M4 Max, Temurin 25.0.4, at MeshForge `a05ff52`. The
`cache`, `cone` and `stages` modes each ran in a fresh JVM under the shared
benchmark lock. Cache times cover the complete op including first-use vertex
compaction. The meshlet timings cover the builders on their cache-optimized inputs.

| Baseline fixture | Cache MeshForge / meshopt (ms) | Ratio | Meshlets MeshForge / meshopt (ms) | Ratio | Cone culled MeshForge / meshopt (weight 0.25) |
|---|---:|---:|---:|---:|---:|
| Bunny | 17.3 / 8.4 | 2.06× | 45.6 / 20.1 | 2.27× | 30.8% / 31.5% |
| Lucy | 29.1 / 13.5 | 2.16× | 68.5 / 30.1 | 2.28× | 8.2% / 8.3% |
| Dragon | 70.4 / 29.8 | 2.36× | 170.6 / 75.5 | 2.26× | 12.2% / 12.4% |
| Nefertiti | 28.9 / 13.2 | 2.19× | 68.0 / 29.7 | 2.29× | 22.8% / 22.9% |

Dragon measured 2.391 ms for normals at 180°, 3.401 ms for realtimeFast and
76.288 ms for realtime. On RevitHouse the stage totals were 16.125 ms, 23.294 ms
and 129.615 ms. [Comparison tool](../tools/benchmarks/meshopt-compare/README.md)

The A0 tooling rerun measured the following medians with the same inputs and lock.
The vertex-cache and meshlet implementations are the same in both builds.

| Fixture | Cache MeshForge / meshopt (ms) | Ratio | Meshlets MeshForge / meshopt (ms) | Ratio |
|---|---:|---:|---:|---:|
| Bunny | 17.0 / 7.9 | 2.15× | 43.5 / 19.0 | 2.29× |
| Lucy | 26.8 / 12.3 | 2.18× | 66.9 / 29.1 | 2.30× |
| Dragon | 68.9 / 29.9 | 2.30× | 164.1 / 72.3 | 2.27× |
| Nefertiti | 27.9 / 12.2 | 2.29× | 64.2 / 28.9 | 2.22× |
