# MeshForge vs meshoptimizer

Runs MeshForge and [meshoptimizer](https://github.com/zeux/meshoptimizer) on the same meshes, and
measures both libraries' output with the same analyzers. meshoptimizer is called through LWJGL's
`lwjgl-meshoptimizer` bindings. The script downloads them into `~/.m2` for this tool only. No
MeshForge module depends on LWJGL, so the dependency guardrails still pass.

```bash
tools/benchmarks/meshopt-compare/run.sh                 # cache, fetch, overdraw and meshlets on fixtures/baseline
tools/benchmarks/meshopt-compare/run.sh cache a.obj b.glb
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
| `meshlets` | `MeshletClusters.buildMeshlets` (the packer's path), 64 vertices / 124 triangles | `buildMeshlets`, 64 / 124, cone weight 0 |

Metrics:

- **`acmr(fifo16)` / `atvr`:** meshoptimizer's `analyzeVertexCache` with a 16-entry FIFO cache.
  ACMR is average cache misses per triangle; ATVR is misses per vertex. Lower is better. The best
  possible ATVR is 1.0.
- **`mfAcmr(lru32)`:** MeshForge's `CacheMetrics.acmr` with a 32-entry LRU cache. MeshForge
  optimizes for this model.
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
- **`Ops.clusterizeMeshlets()` is not timed here.** It is quadratic in triangle count and takes
  about 80 s on the 69k-triangle bunny. See `docs/meshforge-review-2026-12-03.md`.

## Adding a comparison

Each comparison follows the same pattern:

1. Run the MeshForge op.
2. Run the meshoptimizer function on the same arrays, using `MemoryUtil` native buffers.
3. Measure both outputs with the same analyzer.

Good next candidates:
- `meshopt_simplify` against a future MeshForge simplifier.
- `meshopt_generateShadowIndexBuffer` for normals.
- `meshopt_encodeVertexBuffer` sizes against the `.mfgc` cache.
