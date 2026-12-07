# MeshForge vs meshoptimizer

Runs MeshForge and [meshoptimizer](https://github.com/zeux/meshoptimizer) on the same meshes, and
measures both libraries' output with the same analyzers. meshoptimizer is called through LWJGL's
`lwjgl-meshoptimizer` bindings. The script downloads them into the Maven repository selected by `MAVEN_REPO` or `MAVEN_REPOSITORY` (default `~/.m2/repository`) for this tool only. No
MeshForge module depends on LWJGL, so the dependency guardrails still pass.

On the shared M4 Max, run every timing and every job expected to use more than about four cores for longer than about a minute through the same bounded lock wrapper. Run the controller in the foreground so it holds the lock until its workers exit. This covers 16-thread determinism sweeps and corpus-wide hierarchy or meshlet runs. Ordinary Maven builds and tests can run directly. In the examples, `lock_wrapper` is the path to the shared host’s bounded Python lock wrapper. [Cross-session coordination](../../../docs/meshforge-parallel-track-work-order.md#coordination-between-the-two-sessions)

```bash
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh                 # cache, fetch, overdraw and meshlets on fixtures/baseline
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh cache a.obj b.glb
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh stages          # normals and both realtime pipelines, fresh mesh per run
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh creases         # 60° and 180° normals, alternating order, median of 31 after 15 warmups
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh cone            # seeded camera/meshlet culling comparison
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh weld            # weld then cache, on RevitHouse.obj (a triangle soup)
```

Requirements: JDK 25 and Maven. The first run compiles `meshforge` and `meshforge-loader` if they
have not been compiled yet.

## What each line means

| Line | MeshForge side | meshoptimizer side |
|---|---|---|
| `as loaded` | Index order straight from the loader | (same input) |
| `MeshForge cache` | `Ops.optimizeVertexCache()`, which also reorders vertices by first use | |
| `meshopt cache` | | `optimizeVertexCache`, then `optimizeVertexFetchRemap`, per submesh |
| `meshopt +overdraw` | | Same, with `optimizeOverdraw(threshold 1.05)` in between |
| `MeshForge cluster op on original input` | `Ops.clusterizeMeshlets(64, 124)` on the original triangle order, restored outside the timing window | |
| `meshlets on MeshForge cache order` | Builder on the cache-optimized MeshForge output, 64 vertices / 124 triangles | Builder on the identical index and position arrays, cone weight 0 |
| `meshlets` | `MeshletClusters.buildMeshlets` (the packer's path), 64 vertices / 124 triangles | `buildMeshlets`, 64 / 124, cone weight 0 |

For the B2 tracked rows, set `JAVA_TOOL_OPTIONS=-Dmeshopt.warmups=150` to run 150 untimed calls per side. The default is three. Use `-Dsimplify.target=0.5` or `-Dsloppy.target=0.5` to select one ratio. For TOOL-2, add `-Dcache.verifyMeshlets=true` to the `cache-crc` run to fingerprint clustered geometry, descriptors, vertex remaps and local triangles.

Metrics:

- **`acmr(fifo16)` / `atvr`:** meshoptimizer's `analyzeVertexCache` with a 16-entry FIFO cache.
  ACMR is average cache misses per triangle; ATVR is misses per vertex. Lower is better. The best
  possible ATVR is 1.0.
- **`mfAcmr(lru32)`:** MeshForge's `CacheMetrics.acmr` with a 32-entry LRU cache.
- **`overfetch`:** `analyzeVertexFetch` with 32-byte vertices. 1.0 means each vertex byte is
  fetched once.
- **`overdraw`:** `analyzeOverdraw`, measured from several viewpoints. 1.0 means no pixel is shaded
  twice.

## Caveats

- **Not JMH.** Timings are the median of 7 runs after 3 warmups, in one JVM. Use them for orders of
  magnitude, not for small differences.
- **meshoptimizer timings include copying arrays into native memory on every run.** That
  overstates its time slightly.
- **Weld semantics differ.** `weld` compares MeshForge's epsilon weld with meshoptimizer's
  exact-match remap, so the vertex counts can differ slightly.

## Phase 3 meshlet results

Apple Silicon, JDK 25, December 3, 2026. Each time is the median of seven runs after three
warmups. The clustering op was timed on the original OBJ index order. The last two columns
count meshlets after each library's vertex-cache optimization. Limits were 64 vertices and
124 triangles.

| Fixture | MeshForge cluster op | MeshForge count | meshoptimizer count |
|---|---:|---:|---:|
| Stanford bunny | 39.5 ms | 739 | 719 |
| Lucy | 58.5 ms | 1,072 | 1,045 |
| Dragon | 144.7 ms | 2,644 | 2,583 |
| Nefertiti | 57.7 ms | 1,049 | 1,024 |

## Adding a comparison

Each comparison follows the same pattern:

1. Run the MeshForge op.
2. Run the meshoptimizer function on the same arrays, using `MemoryUtil` native buffers.
3. Measure both outputs with the same analyzer.

Good next candidates:
- `meshopt_simplify` against a future MeshForge simplifier.
- `meshopt_generateShadowIndexBuffer` for normals.
- `meshopt_encodeVertexBuffer` sizes against the `.mfgc` cache.

## Milestone A comparisons

Fetch the corpus once with `tools/corpus/fetch.sh`. With no paths the six modes below
read the A set from the manifest. Each file goes through the MeshForge loader. The
RevitHouse input is welded with epsilon 1e-6 before either library sees it.
[Manifest and credits](../../corpus/README.md)

| Mode | Native operation and output |
|---|---|
| simplify | Compare MeshForge and meshoptimizer per material at 50%, 10% and 1%, positions only and with unit weights on every supplied normal and UV0 component. If the output counts differ by more than 2%, retarget the Java call to each native material count. Report both achieved counts and the number of stalled Java ranges. |
| sloppy | Compare the two grid simplifiers at 50%, 10% and 1%. Each receives the same draw-local vertices in original ID order. Both outputs map back to LOD 0 for surface measurements. |
| lod | Compare four successive reductions against fractions of the same fetch-optimized LOD 0. Both paths cache-optimize each draw before the next reduction. Report triangle counts, accumulated per-draw error in model units (maximum over draws), and sampled maximum/RMS Hausdorff distance to LOD 0 relative to its diagonal. |
| overdraw | Vertex-cache optimization by material, optimizeOverdraw at threshold 1.05, FIFO16 ACMR, vertex fetch, overdraw and directional coverage. |
| meshlet-order | optimizeMeshlet on 64/124 meshlets, local FIFO16 ACMR and summed box surface area. The original local indices and vertices are restored before every timed run. |
| spatial | buildMeshletsSpatial with 64 vertices, 32 minimum and 124 maximum triangles, and fill weight 0.5. Reports count, local FIFO16 ACMR and summed box surface area. |

Medians cover seven single-threaded invocations after three warmups. The measurements
exclude corpus loading, distance queries and allocation of input and output buffers.
The MeshForge column identifies each operation awaiting its implementation phase.

The distance sampler draws uniform points by triangle area, using seed 42 and
`clamp(4 × triangles, 100000, 4000000)` points in each direction. It queries a
triangle BVH and reports the maximum and combined RMS as fractions of the source
bounding-box diagonal. Attribute scores project samples from the output onto the
source and interpolate both surfaces' normals and UV0. A missing stream yields
`NaN` for its score. The boundary checker welds positions by exact coordinate equality
for edge counting, including vertices duplicated by UV seams.

```sh
tools/benchmarks/meshopt-compare/run.sh self-test
python3 "$lock_wrapper" python3 tools/benchmarks/meshopt-compare/determinism.py -- \
  tools/benchmarks/meshopt-compare/run.sh cache-crc fixtures/baseline/cow.obj
```

The determinism driver reruns the operation in fresh JVMs three times per thread
count (1, 2, 8 and all available cores). It compares the ordered sequence of CRC32Cs
and fails on the first mismatch. The cache probe hashes indices and the actual
component bytes of every output attribute. Collect reported timings under the shared
M4 Max benchmark lock.

### A2 scoring and profiling

Pair the two implementations by asset and fraction. Use all 42 pairs for the geometric mean of
each speed, sampled maximum and sampled RMS ratio. Keep asset-level results with the gate.
For timing only, pass `-Dsloppy.timingsOnly=true` to the JVM and hold the shared benchmark
lock. Use `-Dsloppy.qualityOnly=true` in a separate JVM for the seeded surface measurements.
Both switches use the same draw-local vertices, targets and output buffers. For a diagnostic at a
single requested fraction, set `-Dsloppy.target=FRACTION`. The default runs all three targets.
For a separate JIT warmup diagnostic, `-Dsloppy.extraWarmups=N` adds N untimed calls to both
implementations. Leave it at zero for acceptance.

If the aggregate time exceeds 2×, run a separate JVM with `-Dsloppy.allocations=true`.
It reports Java thread allocations and bytes requested by the shipped native library's allocator
for the same draw. Neither count includes caller-provided input and destination buffers.
Set `-Dsloppy.profileRepeats=N` and enable JFR to collect CPU and allocation samples separately
from the timing gate. For LOD determinism, run TOOL-2's checker with `-Dlod.verifyOnly=true`.
The LOD comparison checks each draw against its predecessor, validates stall reasons and
prints CRC32Cs alongside the surface results.

### A1 simplifier pass comparison

The Java engine ports the index-only sparse simplifier from meshoptimizer 1.0 as
vendored in LWJGL 3.4.1. Both implementations traverse each material independently.
The ToyCar trace uses relative error with an unrestricted budget, pruning off, and
either positions alone or unit weights for all three normal and both UV0 components.
Each row lists the triangle count after each successful pass and an FNV-1a hash
over the final ordered vertex indices. [ToyCar traces](results/a1-toycar-passes.tsv)

To reproduce the native pass counts, print `result_count / 3` immediately after
`result_count = remapIndexBuffer(...)` in the tagged source. Its unmodified SHA-256
is `b1eaac72c40c674b7d79aab9dda137371d619621a6ee9cfbaf1a6c1b323df8ee`.
The strict reference uses `clang++ -O2 -ffp-contract=off`, matching Java's float
arithmetic. The ARM64 reference uses `clang++ -O2` with compiler contraction.
The last columns come from the published LWJGL macOS ARM64 binary.
The normal corpus timing and surface comparisons use the published native binary.
[Simplifier source](https://github.com/LWJGL/lwjgl3/blob/3.4.1/modules/lwjgl/meshoptimizer/src/main/c/simplifier.cpp)

MeshForge retains two protections in addition to the upstream strict-seam policy.
A collapse cannot flatten a tetrahedron into a pair of coincident triangles. A
disconnected final triangle goes through the component pruner, which respects explicit
locks and the component diameter in the caller's error budget. The package-private
pass observer and the native sheet goldens in `SimplifierPassTest` exercise the
scheduler independently of corpus downloads.

For the 50% sphere parity check, apply the same sparse, unlimited-error trace to
`sphere-1m.ply`. Write the surviving **original** indices as little-endian uint32
and compare the buffers directly. Both the positions-only and the five-component
mode end with 1,500,000 indices. [Expected pass counts and SHA-256s](../../../docs/performance-profile.md#a1-strict-float-sphere-check-and-revised-parity-gates)

The optional final observer on the package-private `MeshSimplifier.simplify`
receives the number of flagged surviving faces for each accepted collapse having
one or more flags. Sum its values across an entire material run. For an independent
C++ measurement, observe immediately after the lock and flip checks in
`performEdgeCollapses`, before updating the remap. In the welded one-ring of the
source, map the two neighbours through the current pass remap. Exclude faces that
collapse or had zero source area. Compute both cross products from the original
positions (through `sparse_remap`) in double precision with FP contraction off
and count nonpositive normal dot products. Keep the simplifier’s own build flags
for selection. Compare each instrumented native output against the shipped binary;
the evidence records how many material index hashes match.

Recompute the A2 SIMP-2 gates with
`python3 tools/benchmarks/meshopt-compare/score-a2.py tools/benchmarks/meshopt-compare/results/a2-sloppy.tsv`.

Run the scorer from the repository root.

```sh
python3 tools/benchmarks/meshopt-compare/score-a2.py tools/benchmarks/meshopt-compare/results/a2-sloppy.tsv
```

The table retains both original timing columns for the pre-profile run. Blank distance cells
identify two empty outputs. The scorer prints the number of defined pairs and exits with
status 1 when a threshold is exceeded, or 2 when only distance coverage is incomplete.

### A3 analyzer parity

Run `tools/benchmarks/meshopt-compare/run.sh analyzers` with the A corpus installed.
The comparison checks both libraries on the same original draw using a 16-entry FIFO
vertex cache, 32-byte vertices and three orthographic overdraw projections. Transform
and fetch-byte counts must match exactly. The tolerance for the ratios and raster
counts is 1%. The mode takes optional mesh paths and returns an error on a mismatch.
[Fourteen-mesh comparison](results/a3-analyzers.tsv)

### A3 optimizer comparison

Run the `overdraw` and `meshlet-order` modes on the A corpus. Use a fresh JVM per
mesh and mode under the shared benchmark lock for timing. Each time is the median of
seven runs after three warm-ups. Asset loading, vertex-cache preparation, meshlet
construction, input restoration and quality measurements are outside the timed blocks.

The overdraw columns give Java and meshoptimizer milliseconds followed by FIFO-16 ACMR
and overdraw for the cache-optimized input, the Java output and the native output.
Both receive identical material draws and threshold 1.05. The locality columns give
the two times, meshlet count, triangle count and FIFO-16 ACMR. The harness checks
both output streams against meshoptimizer for every meshlet from the same partition
and verifies first-use vertex numbering. Both modes emit an output CRC32C.
Set `-Dordering.verifyOnly=true` to run the checks without collecting timings.

## B3 meshlet scaling

Run `run.sh meshlet-scaling regions WORKERS /path/to/dragon.ply` under the shared benchmark lock. Use the full Stanford dragon and collect three fresh processes each at one, eight and all workers. Use `run.sh meshlet-scaling native 1 /path/to/dragon.ply` on the same input for the single-thread meshoptimizer reference. Each process warms the whole operation once and times one further call. Report the median per setting and divide the one-worker region median by the corresponding multi-worker median.

The driver submits the coordinating call to the fixed-size executor that runs its region jobs. Every process uses the host JVM processor count. The time includes region preparation and partition assembly. Loading and hashing the packed descriptors, remaps and triangle streams run outside the timer. Set `-Dmeshlet.auditCulling=true` to check every rejected meshlet against its individual triangles for two seeded cameras per meshlet, one inside and one outside its sphere. The optional `before` mode calls the original public partition signature and is for running the compiled driver with the pre-B3 MeshForge classes first on the runtime classpath.

For the separate TOOL-2 correctness run, use the cache and meshlet pipeline on a draw above the threshold. For example, after building the reactor, run the following with the pinned corpus available.

```bash
JAVA_TOOL_OPTIONS=-Dcache.verifyMeshlets=true python3 "$lock_wrapper" python3 tools/benchmarks/meshopt-compare/determinism.py -- \
  bash tools/benchmarks/meshopt-compare/run.sh cache-crc "$MESHFORGE_CORPUS/sphere-1m.ply"
```

### B3 vertex cache and simplification

Use the full Stanford dragon from the pinned corpus. For each worker count, run each command in three fresh JVMs under the shared benchmark lock. All timing JVMs must see the host processor count. The cache benchmark copies the source before starting the timer and reports the full operation including vertex remap, attribute compaction and LRU metrics. The simplification benchmark uses the same source positions, indices and 50% target for both builders. The native row times the single-thread LWJGL call with the input and output buffers already allocated.

```bash
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh simplify-scaling regions 1 .5 "$MESHFORGE_CORPUS/dragon.ply"
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh simplify-scaling regions 8 .5 "$MESHFORGE_CORPUS/dragon.ply"
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh simplify-scaling regions 16 .5 "$MESHFORGE_CORPUS/dragon.ply"
python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh simplify-scaling native 1 .5 "$MESHFORGE_CORPUS/dragon.ply"
JAVA_TOOL_OPTIONS=-Dcache.workers=8 python3 "$lock_wrapper" tools/benchmarks/meshopt-compare/run.sh cache-crc "$MESHFORGE_CORPUS/dragon.ply"
```

TOOL-2 sets the processor count for correctness checks. The commands below check simplified geometry, cache-ordered geometry, clustered geometry and packed meshlet descriptors, vertex IDs and triangles. Set the final worker count in the timing commands to the host’s actual processor count.

```bash
JAVA_TOOL_OPTIONS='-Dcache.verifySimplify=true -Dcache.verifyMeshlets=true' \
  python3 "$lock_wrapper" python3 tools/benchmarks/meshopt-compare/determinism.py -- \
  bash tools/benchmarks/meshopt-compare/run.sh cache-crc "$MESHFORGE_CORPUS/dragon.ply" "$MESHFORGE_CORPUS/sphere-1m.ply"
```

For A1 quality checks, run the pinned 14 meshes at 50%, 10% and 1% with positions and, where available, weighted normals and UV0. This mode counts source-space winding events during the production collapses, including the finishing pass. Supplying the A1 TSV lets it reuse a surface score when the full geometry CRC32C and triangle count match that row. It computes the surface and edge metrics for every new fingerprint. Omitting the TSV recomputes all surface scores.

```bash
JAVA_TOOL_OPTIONS="-Dsimplify.qualityOnly=true -Dsimplify.qualityBaseline=$PWD/tools/benchmarks/meshopt-compare/results/a1-simplify.tsv" \
  python3 "$lock_wrapper" bash tools/benchmarks/meshopt-compare/run.sh simplify
```
