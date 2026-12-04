# MeshForge vs meshoptimizer

Runs MeshForge and [meshoptimizer](https://github.com/zeux/meshoptimizer) on the same meshes, and
measures both libraries' output with the same analyzers. meshoptimizer is called through LWJGL's
`lwjgl-meshoptimizer` bindings. The script downloads them into `~/.m2` for this tool only. No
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
