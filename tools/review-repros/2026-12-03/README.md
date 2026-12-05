# Repro programs for the 2026-12-03 review

These are standalone programs that reproduced the findings in
`docs/meshforge-review-2026-12-03.md`. Each one runs against the current build and prints what
happens.

Use them in two ways:
- As the starting point for a regression test. Turn the case into a JUnit test in the owning
  module before fixing it.
- To check a fix. After the fix, the printed output should show correct behaviour.

```bash
tools/review-repros/2026-12-03/run.sh core/Repro1.java              # all cases in the file
tools/review-repros/2026-12-03/run.sh core/Repro1.java submeshGap   # one case
tools/review-repros/2026-12-03/run.sh loader/Perf.java              # defaults to fixtures/
```

How `run.sh` sets up each run:
- It compiles the four modules if they haven't been compiled, and builds the classpath.
- It gives programs that write test files a fresh temp directory.
- Its default Java heap limit is `-Xmx1g`. Set `REPRO_JAVA_OPTS` to override it.

Keep these standalone programs alongside the JUnit regressions in the owning modules.

## Which program covers which finding

| Program | Findings | Cases |
|---|---|---|
| `core/Repro1.java` | F1, F4, F5, F6, F7, F8, D3, D9 | `submeshGap`, `submeshOverlap`, `normalsSeam`, `normalsCube`, `tangentZeroUv`, `weldChain`, `weldDegenerate`, `unsigned`, `cone`, `meshletMaterial`, `tangent3` |
| `core/Repro2.java` | P2, P3, P1 | `weld`, `cluster`, `vcache`. `nonfiniteWeld` exercises the standalone weld. |
| `core/Repro3.java` | F6 | Ridge with and without a UV seam, through `Pipelines.realtime` |
| `core/Repro4.java` | D1, P1 | Input mutation by `Pipelines.realtime`; vertex-cache timing at 180k triangles |
| `core/Repro5.java` | F1 | `removeDegenerates` and `optimizeMeshletOrder` with an uncovered triangle |
| `core/Repro6.java` | F7 | Tangents on a mirrored-UV plane |
| `loader/StlRepro.java` | L1, L9 | ASCII STL read through a path; `vertex\t` lines |
| `loader/ObjRepro.java` | L2, L6, L11 | UVs and normals, negative indices, continuation lines, concave faces, long and huge numbers |
| `loader/GltfRepro.java` | L4, L5, L9, R4, R5, D5 | External `.bin`, normalized and quantized accessors, sparse, missing bufferView, strips, index count not a multiple of 3, `view-overflow-aioobe`, two meshes |
| `loader/MeshoptRepro.java` | L3, R4 | Spec-conformant meshopt streams, missing filters and modes, two successive octahedral inputs through the import boundary |
| `loader/MergeRepro.java` | L10 | Missing WEIGHTS on one primitive; shared accessor duplication |
| `loader/PlyOffRepro.java` | L7, L8, R4 | Property and element order, face prefix property, binary PLY, OFF variants |
| `loader/Perf.java` | strengths, D5 | Direct and registry OBJ, binary STL, glTF timings. Its argument is `fixtures/`. |
| [Historical cache repro](https://github.com/ljramones/MeshForge/blob/7d97f21/tools/review-repros/2026-12-03/pack-cache-mgi/Cache.java) | F2, R1, R6 | Sidecar collision, older-mtime replacement, corrupt ordinal, inconsistent vertex count, out-of-range index, read-only directory |
| `pack-cache-mgi/Mgi.java` | R2, R3, F9 | Truncated directory (1b), meshlet offset (6), NaN through the trusted path, dropped attributes and material IDs |
| `pack-cache-mgi/Pack.java` | F3, F11, P4, P5, D2 | Packer byte parity, workspace reuse padding, stride padding, index 0xFFFF, index byte size, empty index array, meshlet spec through the loader |
| `pack-cache-mgi/Plan.java` | F12 | Stale `RuntimePackPlan` after mesh edits |
| `pack-cache-mgi/Meshlet.java` | F4, D4 | Material ownership and reuse of the stored partition |
| `pack-cache-mgi/Joints.java` | F10 | UNORM8 weight sums; joint index above 255 |
| `pack-cache-mgi/Quant.java` | F10, strengths | F16 UV error; Half and octahedral exhaustive checks |
| `pack-cache-mgi/Bench.java` | P5 | Scalar normal packing and historical SIMD comparison on revisions that provide it |

## Cases held back from standalone programs

The local review branch at `afd86ad` preserves the original inputs. The Phase 0 split keeps
ordinary exception cases, the stale cache and sidecar collision (F2), and the attribute and
material round trip (F9). MGI 1b uses a short directory with the original cube's valid chunk
count to exercise premature EOF with a small allocation.

| Phase | Finding | Original program and case | JUnit test (Phases 1 and 4) | Expected exception |
|---|---|---|---|---|
| 1 | R1 | `Cache.java` · `3b` | [`RuntimeGeometryCacheIOTest#rejectsSubmeshCountBeyondPayload`](https://github.com/ljramones/MeshForge/blob/7d97f21/meshforge-runtime/src/test/java/org/dynamisengine/meshforge/runtime/cache/RuntimeGeometryCacheIOTest.java) | `IOException` |
| 1 | R2 | `Mgi.java` · `1` | [`MgiReaderValidationTest#rejectsChunkCountBeyondDirectory`](../../../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 1 | R2 | `Mgi.java` · `2` | [`MgiReaderValidationTest#rejectsVertexCountBeyondStream`](../../../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 1 | R2 | `Mgi.java` · `3` | [`MgiReaderValidationTest#rejectsSchemaCountBeyondTable`](../../../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 1 | R2 | `Mgi.java` · `4` | [`MgiReaderValidationTest#rejectsSubmeshCountBeyondTable`](../../../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 4 | R5 | `GltfRepro.java` · `deep-nesting` | [`GltfMeshLoaderTest#rejectsNestingBeyondLimit`](../../../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `GltfRepro.java` · `view-overflow-oom` | [`GltfMeshLoaderTest#rejectsBufferViewOutsideBuffer`](../../../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `GltfRepro.java` · `meshopt-bomb` | [`GltfMeshLoaderTest#rejectsUnsupportedMeshoptViewBeforeAllocation`](../../../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `MeshoptRepro.java` · `meshopt-bomb` | [`GltfMeshLoaderTest#rejectsUnsupportedMeshoptExtensionBeforeDecode`](../../../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `PlyOffRepro.java` · `ply-huge-count` | [`PlyMeshLoaderTest#rejectsVertexCountBeyondLimit`](../../../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/PlyMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `PlyOffRepro.java` · `off-huge-count` | [`OffMeshLoaderTest#rejectsVertexCountBeyondLimit`](../../../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/OffMeshLoaderTest.java) | `IOException` |

Use a small bounded fixture for before-fix evidence. On fixed code also exercise the original
overflow-scale field values from `afd86ad` at the allocation boundary, with a three-second
`assertTimeoutPreemptively`. Where the JVM exposes per-thread allocation counters, measure inside
the timeout worker and require less than 1 MiB plus the input size. R1 expects `IOException`
from the cache reader. R2 expects `MgiValidationException`, which remains unchecked. The runtime
loader rebuilds on either failure at the cache-read boundary. An invalid source asset still
surfaces to the caller.

Phase 1 covers Cache 3b and MGI cases 1–4. Phase 4 retains both meshopt cases, both glTF
buffer-view fields, the PLY and OFF counts and both sides of the JSON depth limit. Use the
reviewer's original values for the corresponding fixed validation paths in that phase.
