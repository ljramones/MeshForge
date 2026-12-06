# MeshForge vs meshoptimizer

Runs MeshForge and [meshoptimizer](https://github.com/zeux/meshoptimizer) on the same meshes, and
measures both libraries' output with the same analyzers. meshoptimizer is called through LWJGL's
`lwjgl-meshoptimizer` bindings. The script downloads them into the Maven repository selected by `MAVEN_REPO` or `MAVEN_REPOSITORY` (default `~/.m2/repository`) for this tool only. No
MeshForge module depends on LWJGL, so the dependency guardrails still pass.

```bash
tools/benchmarks/meshopt-compare/run.sh                 # cache, fetch, overdraw and meshlets on fixtures/baseline
tools/benchmarks/meshopt-compare/run.sh cache a.obj b.glb
tools/benchmarks/meshopt-compare/run.sh stages          # normals and both realtime pipelines, fresh mesh per run
tools/benchmarks/meshopt-compare/run.sh creases         # 60° and 180° normals, alternating order, median of 31 after 15 warmups
tools/benchmarks/meshopt-compare/run.sh cone            # seeded camera/meshlet culling comparison
tools/benchmarks/meshopt-compare/run.sh weld            # weld then cache, on RevitHouse.obj (a triangle soup)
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
| `meshlets` | `MeshletClusters.buildMeshlets` (the packer's path), 64 vertices / 124 triangles | `buildMeshlets`, 64 / 124, cone weight 0 |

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
| sloppy | simplifySloppy at the same three targets. |
| lod | Four successive half-size reductions, with triangle counts, cumulative reported error and sampled distance to the original surface. |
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
python3 tools/benchmarks/meshopt-compare/determinism.py -- \
  tools/benchmarks/meshopt-compare/run.sh cache-crc fixtures/baseline/cow.obj
```

The determinism driver reruns the operation in fresh JVMs three times per thread
count (1, 2, 8 and all available cores). It compares the ordered sequence of CRC32Cs
and fails on the first mismatch. The cache probe hashes indices and the actual
component bytes of every output attribute. Collect reported timings under the shared
M4 Max benchmark lock.
