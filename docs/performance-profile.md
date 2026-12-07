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

After the shared glTF loader merged in PR #32, the A0 reference run used commit `8924350` on the same M4 Max.
The ordered indices and attribute bytes, material ranges and vertex counts had
identical fingerprints for all 14 A-set inputs before and after the loader change.
Each ratio divides MeshForge time by meshoptimizer time.

| Fixture | Cache MeshForge / meshopt (ms) | Ratio | Meshlets MeshForge / meshopt (ms) | Ratio |
|---|---:|---:|---:|---:|
| Bunny | 17.6 / 8.1 | 2.17× | 43.9 / 19.1 | 2.30× |
| Lucy | 27.7 / 12.2 | 2.27× | 66.8 / 28.9 | 2.31× |
| Dragon | 67.2 / 30.7 | 2.19× | 164.9 / 73.0 | 2.26× |
| Nefertiti | 27.5 / 12.6 | 2.18× | 65.0 / 28.5 | 2.28× |

The cone rerun reproduced all four culling fractions above. On the dragon, the
stage totals were 2.466 ms for normals at 180°, 3.486 ms for realtimeFast and
76.197 ms for realtime. The RevitHouse totals were 17.324, 22.336 and
125.696 ms.

### RevitHouse timing variance

Two runs with identical production code took 129.615 and 176.985 ms for realtime.
Vertex-cache optimization and compaction rose from 76.734 to 104.780 ms (+28.046 ms),
and normals rose from 6.731 to 16.434 ms (+9.703 ms). Weld moved from 41.764 to
40.731 ms. Both runs ended at 325,341 vertices. Each stage and the full pipeline
have separate medians, so the stage deltas do not sum to the 47.370 ms total delta.

Five instrumented, locked JVMs at `7668e23` returned median pipeline times of
125.49–132.12 ms in the original sampling window. Three used the default initial
heap and two pre-touched a fixed 4 GiB heap. All five showed a median of zero
milliseconds in safepoints during a measured pipeline. The original slow run lacks
CPU and pause telemetry, and these controls did not reproduce it. RevitHouse is
diagnostic only until the cause is established. [Stage traces and reproduction](https://github.com/ljramones/MeshForge/issues/31)

### Metric self-tests

| Fixture or change | Result |
|---|---|
| Unit quad compared to itself | Maximum and RMS distance both 0 |
| Quad translated 0.5 perpendicular to its plane | Maximum and RMS both 0.353553390593 source diagonals, matching 0.5 / √2 within 10⁻⁶ relative |
| Remove half the quad | One new boundary edge |
| Renumber vertices and duplicate a UV seam | Zero new boundary edges |
| Rotate normals 90°, shift UVs by 0.25 | RMS normal angle 90°, RMS UV difference 0.25 |
| Change an index byte | CRC32C changes from `60d32165` to `e759b3c2` |
| Change output attributes | CRC32C becomes `56c5adf6` |
| Rerun the cow vertex-cache op in fresh JVMs | CRC32C `18c10cb3` across all 12 runs at 1, 2, 8 and 16 threads |

The BVH checks also passed for face interiors, points outside a triangle edge and
a degenerate triangle. Run `tools/benchmarks/meshopt-compare/run.sh self-test` to
reproduce the geometry checks.

### First A-set reference measurements

The following tables use LWJGL 3.4.1 and the 14 A-set files. Each reports the median
of seven single-threaded runs after three warmups on the M4 Max. Meshlet order
measures local reordering of an existing partition. Spatial measures building a new
one. Overdraw measures optimization after cache reordering at threshold 1.05. Box
areas use each mesh's squared coordinate units. Coverage is the projected fraction
in each of three views. [Comparison parameters](../tools/benchmarks/meshopt-compare/README.md#milestone-a-comparisons)

### Meshlet order

| Fixture | MeshForge | meshoptimizer ms | meshoptimizer Meshlets | meshoptimizer FIFO16 ACMR | meshoptimizer Sum of box surface areas |
|---|---|---:|---:|---:|---:|
| RevitHouse (welded) | not implemented | 6.085 | 5199 | 0.849903 | 45610.296 |
| beast | not implemented | 0.954 | 691 | 0.803135 | 532803.63 |
| cow | not implemented | 0.064 | 61 | 0.801861 | 663.87974 |
| Lucy (baseline) | not implemented | 1.743 | 1038 | 0.800410 | 16515667 |
| nefertiti | not implemented | 1.756 | 1026 | 0.794963 | 2390414.5 |
| Bunny | not implemented | 1.172 | 721 | 0.805014 | 0.35444402 |
| suzanne | not implemented | 0.010 | 10 | 0.793388 | 54.284529 |
| teapot | not implemented | 0.068 | 69 | 0.815348 | 335.62522 |
| Dragon (baseline) | not implemented | 4.549 | 2580 | 0.801682 | 271943.77 |
| XYZ RGB Dragon (full) | not implemented | 117.183 | 74274 | 0.802997 | 285581.86 |
| Intel Sponza | not implemented | 64.072 | 41073 | 0.818494 | 50324.628 |
| ToyCar | not implemented | 1.722 | 1389 | 0.889853 | 0.071839865 |
| A Beautiful Game | not implemented | 21.788 | 18424 | 0.913033 | 9.5830519 |
| Sphere (1M) | not implemented | 14.934 | 10751 | 0.829674 | 79.344792 |

### Spatial meshlets

| Fixture | MeshForge | meshoptimizer ms | meshoptimizer Meshlets | meshoptimizer FIFO16 ACMR | meshoptimizer Sum of box surface areas |
|---|---|---:|---:|---:|---:|
| RevitHouse (welded) | not implemented | 40.581 | 7463 | 1.256319 | 41284.740 |
| beast | not implemented | 7.882 | 1060 | 0.895726 | 379272.06 |
| cow | not implemented | 0.507 | 94 | 0.866988 | 466.01862 |
| Lucy (baseline) | not implemented | 12.887 | 1627 | 0.870091 | 12960589 |
| nefertiti | not implemented | 12.781 | 1618 | 0.792301 | 1780779.7 |
| Bunny | not implemented | 8.641 | 1126 | 0.758535 | 0.26725645 |
| suzanne | not implemented | 0.072 | 16 | 0.980372 | 40.924428 |
| teapot | not implemented | 0.562 | 105 | 1.016930 | 229.07964 |
| Dragon (baseline) | not implemented | 35.912 | 4054 | 0.819811 | 206405.34 |
| XYZ RGB Dragon (full) | not implemented | 1683.842 | 116761 | 0.764630 | 204485.33 |
| Intel Sponza | not implemented | 425.935 | 63086 | 0.916814 | 29255.229 |
| ToyCar | not implemented | 15.702 | 2261 | 1.217467 | 0.042643806 |
| A Beautiful Game | not implemented | 179.746 | 28124 | 1.071830 | 4.6930688 |
| Sphere (1M) | not implemented | 168.695 | 16281 | 0.845201 | 64.326147 |

### Overdraw

| Fixture | MeshForge | meshoptimizer ms | meshoptimizer FIFO16 ACMR | meshoptimizer Overfetch | meshoptimizer Overdraw | meshoptimizer Coverage (X, Y, Z) |
|---|---|---:|---:|---:|---:|---:|
| RevitHouse (welded) | not implemented | 69.766 | 0.734 | 1.140 | 1.270 | 0.1713, 0.7133, 0.1538 |
| beast | not implemented | 0.553 | 0.704 | 1.334 | 1.067 | 0.1514, 0.1525, 0.2403 |
| cow | not implemented | 0.040 | 0.698 | 1.000 | 1.058 | 0.1274, 0.2014, 0.2888 |
| Lucy (baseline) | not implemented | 1.482 | 0.698 | 2.019 | 1.146 | 0.1812, 0.2223, 0.0886 |
| nefertiti | not implemented | 1.554 | 0.693 | 1.479 | 1.011 | 0.3504, 0.3360, 0.2497 |
| Bunny | not implemented | 0.896 | 0.712 | 1.667 | 1.024 | 0.4633, 0.4721, 0.6028 |
| suzanne | not implemented | 0.007 | 0.706 | 1.002 | 1.082 | 0.2927, 0.3480, 0.3691 |
| teapot | not implemented | 0.043 | 0.706 | 1.000 | 1.036 | 0.2245, 0.3342, 0.2624 |
| Dragon (baseline) | not implemented | 3.924 | 0.698 | 1.892 | 1.096 | 0.1348, 0.2078, 0.2012 |
| XYZ RGB Dragon (full) | not implemented | 91.847 | 0.714 | 1.585 | 1.090 | 0.1349, 0.2078, 0.2040 |
| Intel Sponza | not implemented | 681.404 | 0.719 | 1.242 | 1.543 | 0.2781, 0.5680, 0.5112 |
| ToyCar | not implemented | 1.820 | 0.830 | 1.452 | 1.093 | 0.2226, 0.7090, 0.1718 |
| A Beautiful Game | not implemented | 48.119 | 0.783 | 1.242 | 1.150 | 0.0611, 1.0000, 0.0800 |
| Sphere (1M) | not implemented | 5.709 | 0.654 | 1.376 | 1.001 | 0.7529, 0.7581, 0.7401 |

### P2 normal weighting and tangent generation

The P2 calibration used a 256 × 256 grid on the Apple M4 Max with Temurin 25.0.4,
two JMH forks, five warmups and ten measurements per fork under the shared lock.
Times are milliseconds per operation.

| Operation | Calibration | Gate baseline |
|---|---:|---:|
| Area-weighted normals at 60° | 1.231 | 1.231 |
| Angle-weighted normals at 60° | 1.644 | 1.644 |
| Area- and angle-weighted normals at 60° | 1.702 | 1.702 |
| Raw MikkTSpace | 20.143 | 20.143 |
| Upstream C MikkTSpace, same grid | 56.524 | Reference |
| Fast Lengyel tangents | 1.104 | 1.123 |
| Generated-frame repair | 0.404 | 0.404 |

The tangent-generation rows use the same rich grid. The repair benchmark restores
a parallel fallback at every 32nd vertex before each invocation. Each row allows
the existing synthetic gate tolerance of 15%. The historical Lengyel baseline
follows the explicit fast operation. The full realtime preset generates MikkTSpace
only for a mesh with UVs and missing tangents. [C comparison](../tools/benchmarks/mikk-compare/README.md)

The C reference used the JMH rich-grid fixture directly (131,072 triangles)
and Apple Clang 21.0.0 with `-O2 -ffp-contract=off`.
Two fresh single-threaded processes averaged 56.418 and 56.631 ms/op on the M4
Max under the shared lock. Each ran five 500 ms warmups and ten 800 ms
measurements. The timer covers `genTangSpaceDefault` and in-memory corner writes.
Java took 0.356× the C time. The comparison found zero component error and zero
splits across all 393,216 corners in each run. [Timing command](../tools/benchmarks/mikk-compare/README.md)

## Phase A1 attribute-aware simplification

Draft implementation at `7370e35`, 16-core M4 Max, Temurin 25.0.4 and LWJGL 3.4.1.
The locked comparison used the A0 ToyCar input (108,936 triangles and three
material ranges). Each timing is a median of seven single-threaded calls after
three warmups in a fresh JVM. Distances come from the A0 symmetric surface sampler
and are expressed in source bounding-box diagonals. The attribute pass weighs
each normal and UV0 component by one. [Full results and current state](https://github.com/ljramones/MeshForge/pull/35)

| At 50% | Triangles (Java / native) | Time (ms) | Time ratio | Maximum Hausdorff (Java / native) | Error ratio |
|---|---:|---:|---:|---:|---:|
| Positions | 54,470 / 54,468 | 116.963 / 18.934 | 6.18× | 0.001551020 / 0.000940781 | 1.65× |
| Positions, normals and UV0 | 54,470 / 54,467 | 163.197 / 25.185 | 6.48× | 0.002114955 / 0.001295784 | 1.63× |

The targets are 2× time and 1.1× maximum distance. At 50% with attributes, normal
RMS was 5.889° / 5.664°, UV RMS was 0.02383 / 0.01983, and the A0 crack checker
counted 0 / 1,071 new boundary edges (Java / native). At the 10% and 1% requests,
retargeting to native material counts still left 20,878 / 11,256 and 19,354 / 9,546
triangles. These last two pairs have different resolutions.

In a separate JFR recording of 45 attribute-aware 50% reductions, 32.1% of 1,126
main-thread samples fell in rebuilding/classifying topology, 20.6% in sorting
candidates and 18.8% in enumerating and ranking them. The largest material's third
pass accepted collapse errors from 0.0000193 through 0.431943 before rebuilding
its candidates. Meshoptimizer cuts a pass short when its error rises above a
goal derived from the remaining triangle budget. The trace identifies a difference
in collapse selection. It does not isolate a single cause for the surface-error gap.

The first draft stopped at ToyCar. The replacement below uses the same acceptance thresholds.

### A1 meshoptimizer port

On December 6, the M4 Max ran all 14 A-set assets at 50%, 10% and 1% through the
ported kernel at `c289cff` and LWJGL 3.4.1’s published macOS ARM64 binary. The shared
benchmark lock covered both libraries in the same process. Each time is the median of
seven calls after three warmups. The 60 paired rows include 42 positions-only and 18
attribute-aware comparisons. Normal and UV0 weights are one per component where present.
[All counts, timings, surface errors, topology measurements and CRCs](../tools/benchmarks/meshopt-compare/results/a1-simplify.tsv)

| Acceptance check | Result |
|---|---|
| Achieved triangles within 2% of the requested mesh-wide ratio | 44/60. Four comparisons triggered the prescribed per-material retarget. Only RevitHouse at 1% still differed from native by over 2% (17,198 versus 15,918). |
| Sampled maximum Hausdorff ≤1.1× native | 47/59 comparable resolutions passed. RevitHouse’s unmatched row measured 0.55×. The worst was the million-triangle sphere at 50%, positions only, 0.000556516 versus 0.000200024 source diagonals (2.78×). |
| Attribute-aware RMS ≤1.1× native | Normals passed 15/15 applicable rows. UV0 passed 14/15. On beast at 10%, UV RMS was 0.0997745 versus 0.0844407 (1.18×). |
| Time ≤2× native | 36/57 gated rows passed. The three RevitHouse timings are diagnostic. Suzanne at 50% took 0.152 versus 0.059 ms (2.58×). The 50% positions-only sphere took 354.322 versus 145.614 ms (2.43×). |
| Zero new boundary edges by welded endpoints | 29/60 rows added edges in MeshForge and 28/60 in native. The metric includes replacements of unlocked boundary segments. |
| Zero new edges with more than two incident faces | 44/60 rows added edges in MeshForge and 46/60 in native. The input beast is a closed two-manifold. At 50% positions-only, Java produced an edge shared by four faces between source vertices 17,143 and 17,778. |
| Winding retained at each accepted collapse | Source-space double-precision assertions flagged a reversed or flattened surviving face in 32/60 configurations. The audit stopped each failing material at its first violation and continued with the next material. There were 112 failing material runs. |
| Determinism | Twelve fresh JVM runs of the public 50% ToyCar op produced CRC32C `ca33072b`, three runs each at 1, 2, 8 and 16 processors. |

The ToyCar pass trace compares all three materials, both attribute modes and both border
settings. With floating-point contraction disabled in the native source build, all 18
locked-border runs matched Java after every pass and had identical final index hashes.
With borders unlocked, 14/18 matched exactly. The four differences begin late in the
largest material at the 10% and 1% requests. Adding only MeshForge’s two existing
contract protections to a diagnostic C++ build reproduced every Java pass and hash.
The trace also records the normal ARM64 C++ build and the index hashes from the shipped
binary. [ToyCar pass evidence and method](../tools/benchmarks/meshopt-compare/README.md#a1-simplifier-pass-comparison)

| ToyCar with normals and UV0 | Triangles, Java / native | Time, Java / native (ms) | Sampled maximum Hausdorff ratio |
|---|---:|---:|---:|
| 50% | 54,466 / 54,467 | 47.714 / 25.773 | 1.0995× |
| 10% | 11,302 / 11,256 | 63.719 / 36.386 | 1.0102× |
| 1% | 9,542 / 9,546 | 62.961 / 35.150 | 1.0000× |

On the 50% positions-only beast, the strict-float C++ source and Java produced the
same ordered indices (FNV-1a `836c9414`). Compiling that same C++ source with ARM64
floating-point contraction reproduced the shipped binary’s indices (`ab4513f0`).
The two collapse orders differ by two triangles. Sampled maximum Hausdorff was 1.79×,
while RMS distance differed by about 1%. This experiment isolates the compiler’s
arithmetic on this fixture. The upstream kind and flip checks also permit incidence above
two. For the winding audit, the Java assertion checks only accepted collapses and uses
original source positions, since coordinate normalization can change the orientation of
a nearly collinear face.

In a separate locked JFR run of 100 warmed ToyCar attribute reductions at 50%, the
main thread contributed 1,300 execution samples. Candidate selection and ranking
accounted for 386 leaf samples (29.7%), constructing attribute quadrics for 146
(11.2%), and evaluating attribute error for 127 (9.8%). No new performance baseline
was installed for this draft. A1 stopped at the full-corpus review.

### A1 strict-float sphere check and revised parity gates

The 50% sphere check used the generated 1,000,000-triangle PLY in sparse mode, with
unlocked borders and pruning off. Each library received the same positions and indices;
the attribute run also supplied three normal components and UV0 with unit weights.
The C++ reference was the LWJGL 3.4.1 source compiled with
`clang++ -O2 -ffp-contract=off`. Each pass count matched, and a byte comparison of
all 1,500,000 little-endian output indices passed in both modes.

| Mode | Triangles after each pass, same in Java and strict C++ | SHA-256 of each final index buffer |
|---|---|---|
| Positions | 769720, 662322, 594038, 549278, 522560, 509792, 503582, 500000 | `c79aff2428dfd8a96b5822ba93f2f9e366872988652396bc534f2ef43bb2a7be` |
| Normals and UV0 | 784240, 663616, 588330, 540186, 517866, 500000 | `a526569851b3054d66a914e0463e8d55d3d409063e7fcfcfae9de6d043ea9f0a` |

Identical source and output triangles give identical sampled distances. The original
1.60× sphere RMS gap was against the shipped ARM64 binary, whose contracting
floating-point arithmetic selects a different collapse order. Over the 60 paired
rows, the geometric means of the Java/native ratios are **0.992838× maximum
Hausdorff**, **0.976445× RMS Hausdorff** and **1.950913× time**. The respective
owner limits are 1.05×, 1.05× and 2×. [All paired measurements](../tools/benchmarks/meshopt-compare/results/a1-simplify.tsv)

All three topology totals across the 60 comparisons meet the 1.1× ceiling.

| Measure | MeshForge | meshoptimizer | Ratio |
|---|---:|---:|---:|
| New boundary edges | 125,800 | 122,451 | 1.027× |
| New non-manifold edges | 9,177 | 9,303 | 0.986× |
| Flagged face events | 784 | 918 | 0.854× |

Per-mesh counts are report-only. Dragon PLY had 47/37 new boundary edges.
Cow, teapot and ToyCar had 3/2, 3/1 and 44/38 new non-manifold edges.
[Per-mesh counts](../tools/benchmarks/meshopt-compare/results/a1-topology-by-mesh.tsv)

The flagged-face observer counts each accepted collapse that reverses or flattens
a surviving face once per affected face. Edge counts use the shipped LWJGL binary.
Face counts use the instrumented ARM64 C++ build. Beast recorded 5/0 events and
Sponza recorded 107/81. The instrumented reference matched all six shipped index
hashes on beast and 2,008 of 2,430 on Sponza. As a cross-check, strict-float C++
recorded 792 events across the acceptance set (784/792 = 0.990×).
[Counts by ratio, mode and reference build](../tools/benchmarks/meshopt-compare/results/a1-flagged-faces.tsv)

The public `RealMeshBenchmark.simplify` operation at 50% took 17.198 ms on bunny,
59.528 ms on the baseline dragon and 100.397 ms on welded RevitHouse (diagnostic).
The M4 Max run used two forks with five warmups and ten measurements each. The
fixture gates use the same 20% tolerance as the other real-mesh operations.

### A2 grid simplification and LOD chains

The M4 Max comparison uses Temurin 25.0.4, meshoptimizer v1.0 from LWJGL 3.4.1,
and the 14 A-set meshes at 50%, 10% and 1%. Each mesh starts in a fresh JVM.
Both implementations get the same compacted draw, vertex order, preallocated
destination and target. The time column is the median of seven calls after three
warmups under the shared benchmark lock. Surface scoring runs separately.

Across all 42 pairs, the geometric-mean time ratio fell from 4.410488×
(`b2297fe`) to 3.697253× (`2df1e96`). ARCH-4 now owns the 2× speed gate. Across paired runs, Java time fell 15.2% and native time rose 1.2%.
The full Stanford dragon measured 2.485× across its three targets, and Suzanne
measured 24.538×. Each pair contributes equally to the gate.
[All paired counts, times, distances and fingerprints](../tools/benchmarks/meshopt-compare/results/a2-sloppy.tsv)

Profiling both implementations showed that ordinary calls write straight to the
destination. Both create normalized position scratch. On the bunny at 50%, Java
allocated 2,264,824 bytes of scratch in total, compared with 2,106,840
bytes requested by the native allocator. Java used two full hash-table arrays
to number cells, then allocated a separate array for the chosen vertices.
It also scanned the entire index stream to recount surviving triangles after
the grid search had already counted them.

On welded RevitHouse, 54 of 148 Java execution samples were in the survivor count,
39 were on the quadric accumulation loop and 13 were in grid encoding. At
`2df1e96`, the grid search passes its survivor count to the output filter.
A single table refers to original grid keys and the representative map reuses
the grid key array. The 50% bunny now takes 2,073,880 scratch bytes. At all
nine profiled points, Java scratch is within 5% of native. All 42 Java output
fingerprints matched the preceding implementation.
[Per-call Java and native scratch measurements](../tools/benchmarks/meshopt-compare/results/a2-grid-allocations.tsv)

All 42 requested points produced identical triangle counts in both libraries.
At Suzanne's 1% target both outputs were empty, so the distance to the source
surface is undefined. The other 41 pairs gave geometric means of 0.997689× for
maximum and 1.001114× for RMS distance. Raising Suzanne's target from 10 to 12
triangles produced 12 triangles in both libraries with the same index and vertex
CRC32C (`da025e95`). Using that diagnostic point yields 42-pair means of
0.997744× maximum and 1.001087× RMS.

A separate diagnostic added 150 untimed calls to each library before measuring
the 50% target. Java warmup explains part of the gap on small draws. The
acceptance table uses the original three warmups throughout.

| Asset | Three warmups, Java / native ms | 150 additional warmups, Java / native ms |
|---|---:|---:|
| Suzanne | 0.5033 / 0.0157 | 0.0975 / 0.0127 |
| Cow | 0.9688 / 0.0881 | 0.2206 / 0.0799 |
| Stanford bunny | 7.2064 / 1.9735 | 4.6082 / 1.8458 |

On the 256×256 synthetic grid, the new JMH rows measured 5.278 ms/op for
50% sloppy simplification and 75.244 ms/op for the full four-level LOD chain.
Both used two forks with five warmup and ten measurement iterations per fork.

Encoding, decoding and re-encoding the four-level cooked payload produced identical
MGI bytes for Suzanne (UINT16, 19,907 bytes, CRC32C `f4c792ff`), ToyCar (UINT32,
4,108,433 bytes, `9bd612ba`) and the baseline dragon (UINT32, 7,309,445 bytes,
`9ee66504`). Each read retained the base vertices, material ranges, level indices
and accumulated errors.

The 14 LOD chains cover 56 levels and 3,644 material draws. Every level kept
its base draw order, used only vertices from its preceding draw, and reported
nondecreasing accumulated error. Of those draws, 2,367 finished within 2% of
their target and 1,277 recorded a stall. RevitHouse accounted for 889 stalls,
Intel Sponza for 374, A Beautiful Game for 13, and ToyCar for one. These runs
used the default four ratios and the attribute-aware simplifier. A separate
regression exercises the optional grid fallback.
[Per-level counts, errors and distances for both libraries](../tools/benchmarks/meshopt-compare/results/a2-lod.tsv)

### P3 skin preparation and deforming bounds

The single-threaded JMH calibration used Temurin 25.0.4+7 on the M4 Max under
the shared lock, with two forks, five warmups and ten measurements per fork.
The fixture has 66,049 vertices, six positive influences split across two
authored sets, and one position morph target.

| Operation | Gate baseline (ms/op) | Tolerance |
|---|---:|---:|
| Four influences, renormalized float | 2.153 | 15% |
| Four influences, exact-sum U8 | 2.453 | 15% |
| Deforming AABB and sphere | 2.805 | 15% |

Run `tools/benchmarks/meshopt-compare/spheres.sh` for the checked-in pose and morph
fixtures. It tests the emitted U8 codes against independent float skinning at
animation key times and midpoints, then compares both sphere fits on the same
vertices, morph endpoints and supplied pose boxes. Pass `--geometry` followed by
mesh paths for a comparison of the bind mesh and morphs alone.

## P4 meshoptimizer stream decoding

Single-thread JMH on the M4 Max with JDK 25.0.1 and the shared benchmark lock, two forks,
five one-second warmups and ten one-second measurement iterations per fork. The scalar
Java decoder writes into a reusable destination array. The input arrays come from the
Intel Sponza gltfpack output. Both index modes use the same 8,701,866 indices.
The scalar native v1.0 encoder produced both format versions from the same arrays.

| Stream | Decoded bytes | Format v0, GB/s | Format v1, GB/s | Minimum, GB/s |
|---|---:|---:|---:|---:|
| Positions | 15,894,104 | 1.313 | 1.826 | 1.000 |
| Triangle buffer | 34,807,464 | 3.842 | 4.189 | 1.000 |
| Index sequence | 34,807,464 | 2.101 | 2.110 | 1.000 |

Native scalar filter parity uses commit `73583c335e541c139821d0de2bf5f12960a04941`
with SIMD and floating-point contraction disabled. Across the three glTF assets the
largest M4 Max NEON difference was one signed-normal quantization step. In the filter
vectors, octahedral and colour outputs differed by at most one step, quaternion by
zero steps, and exponential by zero ULPs. [Comparison tool](https://github.com/ljramones/DynamisGltf/tree/v1.1.0/tools/meshopt-reference)

## A3 overdraw and meshlet locality

Measured on an Apple M4 Max with Temurin 25.0.4+7. The two ordering kernels are at
`a8f46cf`. Each pair used identical input in a fresh JVM under the shared benchmark
lock. The reported times are the median of seven single-threaded runs after three
warm-ups. The split uses meshoptimizer's measured time for each operation separately.

| MeshForge time / meshoptimizer time | All 14 | Native >5 ms (5) | Native ≤5 ms (9) |
|---|---:|---:|---:|
| Overdraw, threshold 1.05 | 1.565× | 0.461× | 3.085× |
| Meshlet-local ordering, 64 vertices / 124 triangles | 1.544× | 1.501× | 1.568× |

Overdraw decreased on all 14 inputs. Its geometric mean fell 3.45% from the cache-only
order while FIFO-16 ACMR rose 3.90%. The largest ACMR increase was 4.56% on the full
Stanford dragon, within the 5% limit. The largest relative overdraw difference from
meshoptimizer was 0.000833% on RevitHouse, within the 2% limit. MeshForge computes
the model centroid once for all material draws and reuses the vertex-cache workspace.
This matters on RevitHouse (444 draws) and the Intel Sponza scene. Short-run warm-up
is tracked under ARCH-4. [All 14 overdraw comparisons](../tools/benchmarks/meshopt-compare/results/a3-overdraw.tsv)

Both orderings produced identical local triangle and vertex streams for all 157,306
paired meshlets (14,583,141 triangles), hence identical FIFO-16 ACMR on every meshlet.
Each local vertex was numbered in order of first use. On the production partitions,
bunny, Lucy, dragon and Nefertiti kept their earlier counts (733, 1,047, 2,609 and
1,034) and cone rejection rates (30.8%, 8.2%, 12.2% and 22.8%). Five meshes passed the
independent membership, winding, draw, stream, limit and sphere checks with zero false
culls in 100,000 camera tests. On Suzanne and ToyCar, TOOL-2 reproduced both output
CRCs three times at each of 1, 2, 8 and 16 threads.
[All 14 locality comparisons](../tools/benchmarks/meshopt-compare/results/a3-meshlet-order.tsv)

The first A3 full-builder measurement on the baseline dragon was 175.0 ms against
the existing 171.6 ms ceiling. In one locked A2/A3/A3/A2 session the medians were
166.0, 172.6, 174.6 and 166.8 ms. JFR attributed 440 of 837 MeshForge execution
samples to three lines of frontier-candidate scanning and 163 to centroid-tree
selection. The final builder counts missing local vertices from their signs and
partitions on integer keys that preserve `Float.compare` order, including signed
zero. In the same alternating check, A2 measured 165.2 and 169.8 ms, and the
final A3 builder measured **134.2 and 135.0 ms**. Every production partition kept
its previous A3 descriptor, vertex remap, local triangle and global index CRC.
[Production partition fingerprints](../tools/benchmarks/meshopt-compare/results/a3-partition-crc.tsv)

The new JMH overdraw baselines are 1.178 ms/op for bunny and 6.330 ms/op for the
baseline dragon. Welded RevitHouse measured 7.008 ms/op and remains diagnostic.
The synthetic cache-ordered grid took 1.167 ms/op and the local 124-triangle
ordering case took 0.006003 ms/op. [JMH gates](../perf/baseline.csv)

All 31 enforced JMH rows passed. The seven RevitHouse rows were recorded as
diagnostics under issue #31. The final real-mesh builder took 144.234 ms/op on
the baseline dragon. The older stage checks measured 2.343 ms for dragon
normals at 180°, 3.537 ms for the fast preset and 82.629 ms for the full preset.
Cache-only FIFO-16 ACMR stayed at 0.693 / 0.678 / 0.679 / 0.676 on the four
original fixtures. [All 38 guard measurements](../tools/benchmarks/meshopt-compare/results/a3-jmh.tsv)

## Milestone A release measurements

The 2.0.0-alpha.3 preview packages the measured A3 implementation at bake 16. The release report brings together the A0 reference runs, A1 and A2 simplification errors, LOD checks, A3 ordering times and the determinism runs. It also distinguishes the 31 enforced JMH rows from the seven diagnostic RevitHouse rows. ARCH-4 carries forward the sloppy simplifier and small-mesh timing measurements. [A0–A4 results and per-mesh tables](releases/2.0.0-alpha.3.md#corpus-and-performance)

## P7 shadow indices and exact weld

Apple M4 Max, Temurin 25.0.4+7, rebased MeshForge implementation at `c02c1f1` (A3 bake 16), LWJGL 3.4.1 meshoptimizer. Each of the 14 original A-set meshes ran in a fresh JVM with three warm-ups and seven single-threaded measurements under the shared benchmark lock. Both operations matched every native output entry, including first-reference IDs and unused vertices in the remap. The counts below are common to both implementations. RevitHouse uses its imported triangle soup so the comparison exercises its duplicates.

The exact timing measures generation of the vertex remap on each side. The Java time includes reading authoring attributes and morph rows. Native times start with input in direct buffers. The JMH weld guard includes rewriting the geometry.

| Mesh | Shadow unique | Java / native (ms) | Exact unique | Java / native (ms) | Shadow / remap CRC32C |
|---|---:|---:|---:|---:|---|
| RevitHouse.obj | 252,101 | 10.82950 / 8.02513 | 252,101 | 10.11771 / 8.10746 | `1bced9ea` / `96694c90` |
| beast.obj | 32,311 | 0.49000 / 0.30329 | 33,963 | 0.64275 / 0.34871 | `42933aab` / `48c0838b` |
| cow.obj | 2,903 | 0.12171 / 0.01838 | 2,903 | 0.09058 / 0.01883 | `cf2388df` / `81f9aeae` |
| lucy.obj | 49,987 | 1.14621 / 0.81746 | 49,987 | 1.20121 / 0.76388 | `1f3fc2f6` / `8a3bbc44` |
| nefertiti.obj | 49,971 | 1.19854 / 0.82321 | 49,971 | 1.03317 / 0.86275 | `fe20c159` / `83f2aa50` |
| stanford-bunny.obj | 34,834 | 0.65000 / 0.42071 | 34,834 | 0.65771 / 0.40963 | `0a758698` / `41f1eec9` |
| suzanne.obj | 505 | 0.05746 / 0.00433 | 507 | 0.13267 / 0.00454 | `8e9b2f61` / `706b3d08` |
| teapot.obj | 3,325 | 0.13483 / 0.02179 | 3,325 | 0.10313 / 0.02038 | `9d1bc426` / `07045625` |
| xyzrgb_dragon.obj | 124,943 | 2.60683 / 1.92729 | 124,943 | 2.47213 / 1.76788 | `d53a9906` / `6011a11b` |
| dragon.ply | 3,609,600 | 107.97988 / 85.46050 | 3,609,600 | 101.94350 / 80.67225 | `737b3727` / `518001f7` |
| NewSponza_Main_glTF_003.gltf | 1,932,326 | 46.84196 / 36.99104 | 2,034,442 | 96.26908 / 63.02646 | `e31c974f` / `3c203148` |
| ToyCar.glb | 56,394 | 1.43821 / 1.14296 | 77,429 | 1.93754 / 1.19917 | `b86caa36` / `3287fd6e` |
| ABeautifulGame.glb | 749,176 | 17.31933 / 11.59875 | 942,684 | 32.42817 / 18.09529 | `cf5b9b98` / `e195d02b` |
| sphere-1m.ply | 500,002 | 6.95554 / 5.63238 | 500,502 | 11.80504 / 6.17788 | `cde5ae6d` / `56261bc9` |

| Geometric mean of Java / meshoptimizer | All 14 | Native >5 ms (5) | Native ≤5 ms (9) |
|---|---:|---:|---:|
| Position-only shadow indices | 2.020× | 1.318× | 2.560× |
| Exact vertex remap | 2.227× | 1.525× | 2.749× |

Every large-mesh pair passed 2×. On cow, Suzanne and teapot both operations exceeded 2× with native times below 0.022 ms. ARCH-4 tracks these rows. The determinism checker ran the beast fixture three times at each of 1, 2, 8 and 16 active processors. Shadow indices, exact remap and welded geometry produced CRC32C `42933aab`, `48c0838b` and `865685a3` throughout.

On the 256 × 256 rich grid, two-fork JMH calibration measured 0.844 ms/op for the shadow
buffer and 4.227 ms/op for the complete welded mesh. A separate two-fork gate run measured
0.834 and 4.241 ms/op against limits of 0.971 and 4.861 ms/op. Each fork used five warm-up
iterations and ten measurements under the shared lock.

Run `tools/benchmarks/meshopt-compare/run.sh shadow` under the shared benchmark lock.

## B1 heap-segment experiment

The B1 prototype at `56a1143` is based directly on the P7 merge `a0389aa`. Each authored attribute and owned index array has one heap-backed memory segment. The prototype exercises typed component reads and writes, bulk attribute copies, normal generation, bounds, overdraw, weld position reads, and the input streams of both P7 operations. Several other kernels still use their original raw-array accessors. The owner subsequently retained heap arrays and int sizes and approved caller-supplied packing destinations.

Measurements used Temurin 25.0.4+7 on the M4 Max under the shared benchmark lock. The unchanged baseline file has 40 rows. Thirty passed and seven RevitHouse rows are diagnostic. Three exceeded their limits. The complete grid-weld benchmark includes both generating the remap and compacting the mesh. [All 40 guard values](../tools/benchmarks/meshopt-compare/results/b1-heap-guards.tsv)

| JMH operation | Baseline ms/op | Limit ms/op | Segments ms/op |
|---|---:|---:|---:|
| Grid normals at 60°, area weighting | 1.231 | 1.415650 | 1.427723 |
| Grid normals at 60°, angle weighting | 1.644 | 1.890600 | 1.945317 |
| Complete exact weld | 4.227 | 4.861050 | 7.669415 |
| Position-only shadow indices | 0.844 | 0.970600 | 0.883931 |

The main forked JMH run used five warm-ups and ten measurements per fork, with two forks. In a separate, alternating four-JVM comparison, the area-weighted grid normal took 1.204 and 1.166 ms/op on P7, and 1.434 and 1.390 on segments. One segment repeat fell below the gate. On the same fixture, timing the stages separately located most of the difference in processing faces and normalizing their groups. That phase took 0.362–0.425 ms/op on P7 and 0.568–0.571 on segments. The position-matching pass took 0.370–0.394 and 0.407–0.417 ms/op, respectively. Enqueuing faces took 0.256–0.259 ms/op throughout. The stage measurements locate the overhead in the face loop. They do not identify an individual JVM instruction as its cause.

| Dragon guard | P7 ms | Segments ms | Limit ms |
|---|---:|---:|---:|
| Normals at 180° | 2.338 | 2.892 | 3.300 |
| Realtime fast | 3.377 | 4.232 | 4.290 |
| Realtime | 84.036 | 84.832 | 90.200 |
| Vertex cache | 67.8 | 68.7 | 72.05 |
| Meshlet builder | 135.9 | 134.7 | 171.6 |

FIFO16 ACMR on bunny, Lucy, dragon and Nefertiti was 0.693, 0.678, 0.679 and 0.676 in both runs. Cone-culled shares were 30.8%, 8.2%, 12.2% and 22.8%. The diagnostic RevitHouse vertex-cache pass following weld measured 83.6 ms on P7 and 80.3 ms on segments.

### P7 operations on the new storage

Shadow-index generation and exact weld now read source indices and attribute keys from the segments, including the raw float bit patterns that distinguish signed zero and NaN payloads. All 28 outputs matched meshoptimizer entry-for-entry, including first-reference IDs and unused entries. All output fingerprints also matched unmodified P7. Each mesh ran in a fresh JVM at three warm-ups and seven measured calls. Large pairs are those for which native time exceeded 5 ms. [All paired results, unique counts and CRCs](../tools/benchmarks/meshopt-compare/results/b1-heap-shadow.tsv)

| MeshForge time / meshoptimizer time | P7 all 14 | Segments all 14 | P7 large (5) | Segments large (5) | P7 small (9) | Segments small (9) |
|---|---:|---:|---:|---:|---:|---:|
| Shadow indices | 2.002× | 3.524× | 1.285× | 1.831× | 2.562× | 5.069× |
| Exact remap | 2.136× | 3.798× | 1.516× | 2.543× | 2.584× | 4.746× |

The full weld on the rich grid reproduced in alternating fresh JVMs at 4.206 and 4.273 ms/op on P7, versus 7.614 and 7.726 ms/op on segments. A separate JFR run sampled both identity generation and attribute compaction on each build. Of 897 sampled benchmark-worker stacks on segments, 460 included the remap path and 405 included compaction or attribute access. On P7 these counts were 498 and 364 out of 890. The sample counts describe where the benchmark worker spent its time during each run.

The large-pair exact-remap mean exceeded 2×. In a separate run with 20 warm-ups and 31 measured calls per mesh, key construction and hash-table processing both grew. The following are independently measured stage medians in milliseconds. Total also includes initialization of the output remap.

| Exact remap fixture | P7 keys | Segment keys | P7 table | Segment table | P7 total | Segment total |
|---|---:|---:|---:|---:|---:|---:|
| Million-triangle sphere | 2.360 | 4.933 | 9.146 | 13.124 | 11.919 | 18.241 |
| A Beautiful Game | 5.700 | 11.964 | 26.470 | 37.528 | 32.267 | 49.552 |

The prototype passed all 359 reactor tests with BrainStem present, including P7, golden bakes and the new segment aliasing and copy-isolation test. The primitive-array implementation resumed after this prototype. Bake 16 and MGI 2.1 still apply.

## B1 single-backing experiments

Both storage candidates exceeded the complete-weld limit and the large-mesh exact-remap limit. The storage migration stopped here. B1 continued at the packing boundary.

The exact-weld rich grid exercised two segment types at bytecode offset 115 of `VertexIdentity.Words.writeAttribute`. C2 compilation 917 profiled 604,870 float-backed reads and 264,196 int-backed reads, inlined both `getAtIndex` targets and inlined both backing-address accessors. The fixture exercised seven float or integer channels. Short and byte segments did not occur at this site. All segment accesses in the measured runtime use the JDK’s static-final `JAVA_FLOAT`, `JAVA_INT`, `JAVA_SHORT` or `JAVA_BYTE` at the call site. [HotSpot inlining output](../tools/benchmarks/meshopt-compare/results/b1-weld-inlining.txt)

The experiment base is `e1d018f` (the runtime tree at `56a1143`), with P7 `a0389aa` as the array control. JMH 1.37 used Temurin 25.0.4+7 on the M4 Max. Each series alternated fresh forks of P7 and the candidate twice, with five 500 ms warm-ups and ten 800 ms measurements per fork. The table uses the arithmetic mean of the two fork scores. Each native comparison ran in a fresh JVM per mesh with three warm-ups and seven measurements. The large subset uses the paired native median above 5 ms. The shared host lock covered every timed invocation.

The experiments changed the allocation of mesh-owned indices, attributes and morph streams. A uses an eight-byte-aligned `long[]` segment sliced to the logical byte length. B uses eight-byte-aligned native allocations in an automatic arena for each mesh or morph target. Both use the same readers, fixed layouts and remap algorithm. P7’s temporary hash tables, word arrays and returned remaps keep their original representation. Corpus ingress was captured once through the existing loader, including vertex formats, channel bytes, indices, material ranges and morph deltas. Each candidate restored those bytes outside the timing and checked the backing of each stream. The legacy array-only parts of the dragon pipeline export arrays as needed. The public weld and the normal loops read the tested buffers directly. These are storage experiments for the guard check.

| Guard (ms/op or ms) | Limit | A, long array | B, automatic arena |
| --- | --- | --- | --- |
| Grid area normals | 1.415650 | 1.548398 | 1.469247 |
| Grid angle normals | 1.890600 | 2.050992 | 1.902334 |
| Grid shadow indices | 0.970600 | 0.724364 | 1.332226 |
| Complete grid weld | 4.861050 | 7.101188 | 6.913272 |
| Dragon normals at 180° | 3.300 | 3.158 | 2.943 |
| Dragon realtimeFast | 4.290 | 4.945 | 4.476 |
| Dragon realtime | 90.200 | 85.997 | 85.732 |
| Dragon vertex cache | 72.050 | 67.000 | 68.200 |
| Dragon meshlet builder | 171.600 | 137.000 | 137.200 |

Each grid result has two independent candidate forks and two interleaved P7 controls. On the original per-type prototype the area-normal repeats measured 1.371 and 1.385 ms/op, and the angle-normal repeats measured 1.813 and 1.827 ms/op. All four fell inside their limits. A exceeded both grid-normal limits in both forks. B exceeded the area-normal limit in both forks. Its angle-normal forks straddled the limit at 1.923 and 1.882 ms/op. [Individual fork scores, controls and guard limits](../tools/benchmarks/meshopt-compare/results/b1-backing-guards.tsv)

| Operation | Paired meshes | P7 arrays | A | B |
| --- | --- | --- | --- | --- |
| Shadow indices | All 14 | 2.101× | 3.707× | 2.985× |
| Shadow indices | Native >5 ms (5) | 1.340× | 2.088× | 1.440× |
| Exact remap | All 14 | 2.269× | 4.034× | 3.443× |
| Exact remap | Native >5 ms (5) | 1.514× | 2.551× | 2.108× |

Both experiments matched every native shadow index and exact remap entry on all 14 meshes, as well as all 28 P7 output CRCs. The synthetic complete weld produced CRC32C `8a206157` and both normal modes produced `7b5b4f14` on all three backings tested in that grid comparison (P7 arrays, A and B). FIFO16 ACMR remained 0.693 / 0.678 / 0.679 / 0.676 on bunny, Lucy, dragon and Nefertiti. Cone-culling rates were 30.8% / 8.2% / 12.2% / 22.8%. [Per-mesh times and fingerprints](../tools/benchmarks/meshopt-compare/results/b1-backing-p7.tsv)

## B1 caller-supplied packing

The owner retained primitive-array working storage and int sizes. Source and destination checks on the six built-in presets cover the same vertex, index, LOD and descriptor writers used by the ByteBuffer path. All five packed bake goldens agreed on both destinations, including bake 16's OBJ CRC32C `c0356e37`. In the warmed allocation test, a mesh with half-float UVs and 16-bit joints wrote 3,145,740 bytes into the caller's arena, allocated 2,176 heap bytes of bookkeeping and added zero direct-buffer capacity. The packed buffers alias the caller's segment.

At `fe8c934`, all 33 enforced JMH rows passed. The seven RevitHouse rows are diagnostic under [#31](https://github.com/ljramones/MeshForge/issues/31). Each benchmark ran under the shared lock on the M4 Max with Temurin 25.0.4+7, using two forks, five 500 ms warm-ups and ten 800 ms measurements per fork. [All JMH rows](../tools/benchmarks/meshopt-compare/results/b1-packing-guards.tsv)

| Dragon operation | P7 (ms) | B1 (ms) | Limit (ms) |
| --- | --- | --- | --- |
| Normals at 180° | 2.338 | 2.387 | 3.3 |
| Realtime fast | 3.377 | 3.443 | 4.29 |
| Realtime | 84.036 | 83.248 | 90.2 |
| Vertex cache | 67.8 | 68.3 | 72.05 |
| Meshlets | 135.9 | 135.1 | 171.6 |

FIFO16 ACMR on bunny, Lucy, dragon and Nefertiti was 0.693 / 0.678 / 0.679 / 0.676. Cone-culling rates were 30.8% / 8.2% / 12.2% / 22.8%. All 28 shadow and exact-remap arrays matched meshoptimizer and the P7 fingerprints. [Before and after timings](../tools/benchmarks/meshopt-compare/results/b1-packing-p7.tsv)

The geometric mean of paired MeshForge/meshoptimizer times across all 14 meshes was 2.057× for shadow indices and 2.269× for exact remap. On the five pairs per operation where meshoptimizer took over 5 ms, the means were 1.319× and 1.539×. In the separate RevitHouse diagnostic, weld took 33.5 ms and the subsequent vertex-cache operation took 83.0 ms at LRU32 ACMR 0.683.

The clean release-bundle build passed all 361 tests with BrainStem present. The packing change retains bake version 16 and MGI 2.1.

## P11 cluster partitioning

On the M4 Max with Eclipse Temurin 25.0.4+7, the Java port at `c96cd02` matched P10's
group count and median group size on all 14 acceptance meshes. All 157,935 draw-local
group IDs matched upstream meshoptimizer v1.0 at `73583c3`. Both implementations used
the same P10 leaf meshlets and exact-position representatives, targeting 16 meshlets per
group. The committed TSV gives counts, medians, exact matches, assignment CRC32Cs and
both single-thread times for every mesh. [Per-mesh results](../tools/benchmarks/meshopt-compare/results/p11-partition.tsv)

| Native partition time | Meshes | Geometric mean of Java / native |
|---|---:|---:|
| All | 14 | 0.962× |
| Above 5 ms | 4 | 0.930× |
| At most 5 ms | 10 | 0.975× |

Every individual ratio met the 2× limit. The highest was 1.184× on RevitHouse.
The TOOL-2 determinism checker reproduced all 14 assignment CRC32Cs in each of three
fresh JVMs at 1, 2, 8 and 16 active processors. The timing run used a fresh JVM per mesh
under the shared benchmark lock.
[Reproduction commands and timing method](../tools/benchmarks/meshopt-compare/cluster-reference.md#comparing-the-p11-port)

The separate JMH guard uses MeshForge’s existing meshlet descriptors from a 256 × 256
grid and includes reading and flattening them. The two-fork calibration measured
1.807 ms/op. An independent two-fork run measured 1.806 ms/op against the 2.078 ms/op
limit. Both used five warm-up and ten measurement iterations per fork under the lock.

## P12 cluster hierarchy

MeshForge at `9c708b2`, Apple M4 Max, Eclipse Temurin 25.0.4+7 and scalar meshoptimizer
`73583c3`. All 14 meshes met the hierarchy gates. The largest differences from P10 were
2.593% for total clusters, 1.202% for total triangles and 1.468 percentage points for
mean per-level triangle reduction. None of the 3,068,405 child-to-parent error comparisons
decreased. Full hierarchy CRC32Cs matched across three fresh JVMs at each of 1, 2, 8 and
16 processors. [Per-mesh results](../tools/benchmarks/meshopt-compare/results/p12-hierarchy.tsv)

| Available processors | Java, sum of per-mesh medians | Native, sum of per-mesh medians |
|---|---:|---:|
| 1 | 23.713 s | 14.415 s |
| 16 | 12.476 s | 14.429 s |

The Java build was 1.90× faster across the corpus at 16 processors than at one.
The upstream native reference used its serial builder in both configurations. Each median
covers three independent JVMs under the shared lock, with one warm-up on the same asset.
[Timing protocol](../tools/benchmarks/meshopt-compare/hierarchy-compare.md)

## B2 single-thread vertex cache and meshlets

At `05a7eef`, the vertex-cache optimizer remembers the adjacency slot for each triangle corner. Removing a corner updates the slot of the corner moved into its place. This costs one additional temporary `int` per input index. Repeated corners retain first-match removal order. The operation remaps the owned index output in place. For dense meshes, the LRU metrics track each vertex’s last reference and evict from the index stream in one forward pass.

Both gates use the baseline XYZRGB dragon, 125,066 vertices and 249,882 triangles. Times are single-thread medians of seven calls after three warm-ups on the M4 Max with Temurin 25.0.4+7 under the shared benchmark lock. The before run used the B1 runtime and the same measurement code. The cache row includes triangle order, vertex remapping, attribute compaction and the MeshForge operation’s two LRU metrics. The meshlet builders both received the MeshForge cache-ordered index and position arrays at the 64-vertex / 124-triangle limits.

| Dragon operation | B1 Java / native (ms) | B2 Java / native (ms) | B1 ratio | B2 ratio | Limit |
|---|---:|---:|---:|---:|---:|
| Vertex cache and fetch | 66.6 / 30.7 | 59.4 / 29.8 | 2.169× | 1.993× | 2× |
| Meshlet builder | 139.013 / 73.728 | 136.912 / 73.431 | 1.885× | 1.864× | 2× |

The B2 run included bunny, Lucy, dragon and Nefertiti. Across the four paired meshes, the geometric means were 1.913× for vertex cache and 1.951× for meshlets. All four native medians exceeded 5 ms in both comparisons. [Paired baseline timings](../tools/benchmarks/meshopt-compare/results/b2-dragon-and-baseline.tsv)

TOOL-2 ran the dragon in three fresh JVMs at each of 1, 2, 8 and 16 processors. All twelve runs matched B1 for cache-ordered geometry (`ada0cc3b`), clustered geometry (`4d682ffa`) and the concatenated meshlet descriptors, vertex remaps and local triangles (`4cf4a3df`). The clean Maven reactor with BrainStem passed 363 tests, including the five packed bake goldens.

The rebased checkout at `2cc01ec` passed all 373 tests, including ten added by P11 and P12. All 241 pre-existing production classes in the core, loader and MGI modules matched the measured B2 build byte for byte. This comparison excludes module descriptors.

The initial JMH run had 32 passes, two misses and seven RevitHouse diagnostics. The two rows that missed their limits received separate four-run checks under the shared benchmark lock.

| Guard (ms/op) | Limit | Initial B2 | Control | B2 repeat 1 | B2 repeat 2 | Control | Outcome |
|---|---:|---:|---:|---:|---:|---:|---|
| Dragon weld | 2.294400 | 2.422580 | 2.297132 | 2.228924 | 2.248933 | 2.249057 | Both repeats passed |
| Cluster partition | 2.078050 | 2.244007 | 1.982249 | 2.158209 | 1.992520 | 2.045018 | Passed rule 4 |

The weld control was B1 (`fe8c934`), and the partition control was P12 main (`3a54aa9`). The weld operation and the partition classes respectively matched their controls byte for byte. For partitioning, B2 averaged 2.07536 ms/op and main averaged 2.01363 ms/op. B2 was 3.07% slower, within the 5% allowance in Milestone B rule 4. [Partition investigation #52](https://github.com/ljramones/MeshForge/issues/52)

The separate RevitHouse weld and subsequent cache operation took 35.4 and 65.4 ms, at LRU32 ACMR 0.683. Each JMH score used two forks with five warm-ups and ten measurements per fork. [All JMH rows](../tools/benchmarks/meshopt-compare/results/b2-guards.tsv)

Dragon normals at 180°, realtimeFast, realtime, vertex cache and meshlets took 2.306, 3.749, 75.905, 59.4, 136.9 ms respectively. FIFO16 ACMR held at 0.693 / 0.678 / 0.679 / 0.676 on bunny, Lucy, dragon and Nefertiti. Cone-culling rates held at 30.8% / 8.2% / 12.2% / 22.8%.

### B2 tracked comparisons

Both implementations ran 150 untimed calls before seven timed calls in each fresh JVM. Ratios are geometric means of paired MeshForge/meshoptimizer times. The large subset uses the native median from the same run. Counts are in parentheses. [Per-mesh medians and output checks](../tools/benchmarks/meshopt-compare/results/b2-tracked.tsv)

| Tracked operation and selection | All selected pairs | Native >5 ms |
|---|---:|---:|
| Simplifier, 50% positions-only outliers | 2.289× (2) | 2.236× (1) |
| Simplifier, 50% sphere with normals and UV0 | 2.370× (1) | 2.370× (1) |
| Sloppy simplifier, full A set | 2.951× (42) | 2.495× (16) |
| Sloppy simplifier, full Stanford dragon at all three targets | 2.580× (3) | 2.580× (3) |
| Overdraw, nine A3 small-mesh pairs | 1.836× (9) | — |
| Meshlet locality, Suzanne | 2.234× (1) | — |
| Shadow indices, 14 meshes | 1.494× (14) | 1.356× (5) |
| Exact remap, 14 meshes | 1.812× (14) | 1.391× (5) |
| Shadow indices, cow / Suzanne / teapot | 2.258× (3) | — |
| Exact remap, cow / Suzanne / teapot | 3.304× (3) | — |

All 42 sloppy simplifier pairs reproduced the recorded triangle counts. The shadow indices and exact remaps matched native output entry by entry and matched all 28 B1 fingerprints.

## B3 regional meshlet construction

At `e783680`, draws with at least 262,144 triangles group triangle centroids on a 32 × 32 × 32 grid. A stable Morton ordering keeps nearby triangles together before splitting the draw into regions of up to 65,536 triangles. Region boundaries and descriptor order depend only on the input. Smaller draws retain the B2 builder.

On the full Stanford dragon (7,219,045 triangles), each timing is the median of three fresh JVMs on the M4 Max with Temurin 25.0.4+7 under the shared benchmark lock. Each process loaded the same index and position arrays, warmed the entire operation once, then timed one call. In every timing JVM, `availableProcessors()` returned 16. The coordinating call ran on the supplied fixed-size pool, including in the one-worker baseline. Region ordering, construction and assembly are timed. The native row uses the existing single-thread meshoptimizer comparison through LWJGL 3.4.1, including its buffer copies and result summary. [Raw samples](../tools/benchmarks/meshopt-compare/results/b3-meshlet-scaling.tsv)

| Builder | Workers | Median ms | Speed-up over one region worker | Meshlets |
|---|---:|---:|---:|---:|
| B2 serial builder | 1 | 4,624.381 | — | 75,579 |
| MeshForge regions | 1 | 4,086.127 | 1.00× | 76,270 |
| MeshForge regions | 8 | 736.811 | 5.55× | 76,270 |
| MeshForge regions | 16 | 537.113 | 7.61× | 76,270 |
| meshoptimizer | 1 | 2,119.487 | — | 74,256 |

With one worker, the region builder took 538.254 ms less than the B2 serial builder on the same input, an 11.64% reduction. The B2 builder produced 75,579 meshlets. Spatial grouping increased the count by 0.914%, within the 1% limit. An earlier trial that split the original triangle order produced 79,098 meshlets (+4.66%). The spatial builder's packed descriptors, vertex remaps and local triangles had CRC32C `43b028ec` at 1, 2, 8 and 16 workers. A separate two-worker audit tested two seeded camera positions per meshlet. Of 152,540 samples, cone culling rejected 42,012, and a triangle-facing check found zero false culls.

On the one-million-triangle sphere, TOOL-2 ran three fresh JVMs at each of 1, 2, 8 and 16 active processors through the default pipeline. All twelve runs produced CRC32Cs `a863f297` for cache-ordered geometry, `d3b3d69f` for clustered geometry and `20c7ef8e` for packed meshlets. The clean reactor passed all 374 tests with BrainStem present, including the five bake goldens. [Benchmark procedure](../tools/benchmarks/meshopt-compare/README.md#b3-meshlet-scaling)

### B3 draw scheduling and simplification

Vertex cache, meshlet construction, simplification and P12 hierarchy groups use the same indexed executor runner as P8. MeshForge assembles independently computed results in draw and region order. The vertex-cache optimizer processes large draws in input-order blocks of up to 65,536 triangles, then computes a single vertex remap. Meshlets and simplification group triangle centroids in Morton order. All three operations can schedule multiple material draws when the input contains at least 262,144 triangles. A smaller individual draw keeps the serial triangle ordering.

The simplifier locks every exact position shared across regions, including distinct vertex IDs at attribute seams. At targets of 25% or more, its finishing pass gathers triangles touching the shared positions and unlocks the seam. A draw-wide pass handles any remaining reductions. At lower targets, the first pass retains at least 25% of the source geometry, leaving enough interior geometry for the draw-wide pass. Each pass uses the remaining absolute error budget and reports the accumulated error in the caller’s units.

The Java 25 reactor at `d0fb7b9` passed all 378 tests with BrainStem present, including the five bake goldens. Multidraw regression tests cover executor submission, nested single-worker calls, draw ownership, gaps, explicit vertex protection, locked geometric borders and aliased output. TOOL-2 verified both the full Stanford dragon and the million-triangle sphere after the simplifier’s parallel preparation change. All eight CRC32Cs matched across three fresh JVMs at each of 1, 2, 8 and 16 active processors. [TOOL-2 results](../tools/benchmarks/meshopt-compare/results/b3-determinism.tsv)

The A1 surface and topology checks covered all 14 meshes at 50%, 10% and 1%. Nine comparisons contained a draw above the 262,144-triangle region threshold. These were both modes of the million-triangle sphere and the positions-only Stanford dragon at all three targets. The other 51 Java fingerprints matched A1. Every native fingerprint matched A1. Boundary and non-manifold counts compare against the shipped LWJGL binary. The flagged-face column uses A1’s instrumented native reference. [All 60 comparisons](../tools/benchmarks/meshopt-compare/results/b3-simplify-quality.tsv)

| Simplifier quality | Regional draws, 9 pairs | Full corpus, 60 pairs | Limit |
|---|---:|---:|---:|
| Maximum Hausdorff, geometric mean of Java/native | 0.9754× | 0.9711× | 1.05× |
| RMS Hausdorff, geometric mean of Java/native | 0.8231× | 0.9380× | 1.05× |
| New boundary edges, Java / native | 38 / 37 | 125,791 / 122,451 | 1.10× |
| New non-manifold edges, Java / native | 170 / 572 | 8,795 / 9,303 | 1.10× |
| Flagged surviving faces, Java / native | 62 / 163 | 714 / 918 | 1.10× |

The baseline XYZRGB dragon and ABeautifulGame (49 material draws) also reproduced B2’s four fingerprints for simplified geometry, cache ordering, clustered geometry and packed meshlet streams. ABeautifulGame exceeds the scheduling threshold in total while each of its draws stays below the region threshold.

### B3 full-dragon scaling

All runs used the same 7,219,045-triangle Stanford dragon and normal 16-processor JVMs. Each cell is the median of three fresh JVMs. Each JVM warmed the operation once. The denominator is the same region implementation running on a one-worker executor. [Individual samples and fingerprints](../tools/benchmarks/meshopt-compare/results/b3-full-dragon-scaling.tsv)

| Operation | 1 worker ms | 8 workers ms | 16 workers ms | 8-worker speed-up | 16-worker speed-up | Native 1 thread ms |
|---|---:|---:|---:|---:|---:|---:|
| Meshlet construction | 5,946.852 | 1,286.992 | 1,084.883 | 4.62× | 5.48× | 2,954.028 |
| Simplification to 50% | 1,634.655 | 356.659 | 262.840 | 4.58× | 6.22× | 1,391.395 |
| Vertex cache and fetch | 1,009.286 | 301.186 | 245.080 | 3.35× | 4.12× | — |

The meshlet samples above include the external VM workload that was active during the rerun. The earlier accepted meshlet run and B2 serial measurement appear in the preceding meshlet table. The raw meshlet stream retained CRC32C `43b028ec` in both sessions. The final culling audit again found zero false culls in 42,012 rejections.

The final simplifier returned 3,609,523 triangles at every worker count with index CRC32C `2b47704e`. Its sixteen-worker wall time was 18.9% of meshoptimizer’s one-thread time. Vertex-cache optimization, including remapping, attribute compaction and cache metrics, reduced LRU32 ACMR from 1.076823 to 0.677681. Its geometry CRC32C was `df55d8d0` at every worker count.

### B3 baseline dragon guards

The first two timing columns use the 249,882-triangle XYZRGB dragon. The initial run overlapped another project's heavy VM workload. After that workload joined the shared lock, all five absolute guards passed. The vertex-cache and meshlet rows used the same comparison run. Java and native took 59.1 / 31.5 ms for vertex cache and 138.555 / 72.784 ms for the meshlet builder.

| Measurement | Initial ms | Repeat ms | Limit ms |
|---|---:|---:|---:|
| Normals at 180° | 2.573 | 2.612 | 3.300 |
| Realtime fast | 3.713 | 3.659 | 4.290 |
| Realtime | 122.079 | 74.735 | 90.200 |
| Vertex cache | 69.8 | 59.1 | 72.05 |
| Meshlet builder | 200.508 | 138.555 | 171.6 |

On bunny, Lucy, the baseline dragon and Nefertiti, FIFO16 ACMR remained 0.693 / 0.678 / 0.679 / 0.676 and the cone-culled shares remained 30.8% / 8.2% / 12.2% / 22.8%. The RevitHouse diagnostic took 52.3 ms to weld and a further 91.9 ms to optimize the vertex cache, with LRU32 ACMR 0.683.

All 34 gated JMH rows passed. Eleven met their absolute limits in the first run and 21 in repeats. The two remaining rows qualified under Milestone B rule 4. All 37 compiled classes in the packing package and its subpackages matched main byte for byte. The packing controls alternated main, B3, main and B3 under a single lock per row. Grid realtime packing averaged 1.67% above main and bunny packing averaged 2.87% above main. The other seven rows are RevitHouse diagnostics. Each JMH result used two forks with five warm-up and ten measurement iterations per fork. [Initial scores, controls and repeats](../tools/benchmarks/meshopt-compare/results/b3-guards.tsv)

The default `MeshContext` constructor changed to select an executor. Every benchmark that constructs this context inside its timed call had to meet its absolute limit, including rows whose geometry kernel matched main. The realtime pipeline initially took 31.460 ms/op and passed on repeat at 14.438 ms/op against a limit of 22.136 ms/op.

### B3 tracked simplifier comparisons

On A1’s two tracked meshes, both implementations ran 150 untimed calls before the seven timed calls. The table gives the median time at a 50% target. MeshForge used its default executor and meshoptimizer ran on one thread.

| Mesh | Attributes | Output triangles | MeshForge ms | meshoptimizer ms | Java/native | MeshForge CRC32C |
|---|---|---:|---:|---:|---:|---|
| Suzanne | Positions | 484 | 0.197 | 0.065 | 3.031× | `34394a29` |
| Suzanne | Weighted attributes | 484 | 0.222 | 0.100 | 2.220× | `787366a6` |
| Million-triangle sphere | Positions | 500,000 | 38.922 | 147.215 | 0.264× | `dae11576` |
| Million-triangle sphere | Weighted attributes | 500,000 | 60.777 | 222.831 | 0.273× | `32b0e90b` |

The geometric mean of the four Java/native time ratios was 0.835×. For the two pairs with a native median over 5 ms, it was 0.269×.
