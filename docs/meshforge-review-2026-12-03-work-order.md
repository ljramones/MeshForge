# Work order: fixes from the 2026-12-03 MeshForge review

Status: Issued 2026-12-03. Owner review comes after Phase 5b.

| | |
|---|---|
| Implementer | Codex |
| Reviewer | Claude, against this document and `docs/meshforge-review-2026-12-03.md` |
| Inputs | `docs/meshforge-review-2026-12-03.md`, which defines the finding IDs (F, L, R, P, D, M, T) and the file and line of each problem |
| Repro programs | `tools/review-repros/2026-12-03/` (README maps programs to IDs) |
| Comparison tool | `tools/benchmarks/meshopt-compare/run.sh` |

Every finding below was reproduced against commit `4c7714e`. Since then `main` has changed only
documentation, so all findings still apply.

## Rules

1. **One phase, one pull request.** Phase 4 may be split in two. Branch from current `main`.
   Merge only after CI is green.
2. **Test first.**
   - For each ID, add a JUnit test in the module that owns the code. Base it on the repro.
   - Run the test before the fix and record that it failed.
   - Every fixed ID must end with a test that would catch it again.
3. **Stay in scope.**
   - Fix only the IDs listed for the phase.
   - If you find a new problem, list it in the pull request as a new finding and leave it unfixed.
4. **Use the defaults in the "Decisions" section.** If you must deviate, say so in the pull
   request and explain why.
5. **No new runtime dependencies.**
   - LWJGL, DynamisGPU and noise libraries stay out of `meshforge*/src/main`.
   - `scripts/ci_guardrails.sh` must pass.
   - JDK classes are fine (for example `java.util.zip.CRC32C`).
6. **Version file formats.**
   - Any change to the bytes of a packed payload or cache bumps `BAKE_VERSION` (added in Phase 1).
   - Any change to the `.mfgc` layout bumps `RuntimeGeometryCacheIO.VERSION`.
   - Any change to the MGI layout bumps `MgiVersion`. Readers keep accepting MGI 1.0.
7. **Keep docs true.** Update the format docs, `API.md` and `docs/releases/` in the same pull
   request as the change.
8. **Prove the repository state.** At the end of every phase, the pull request or your report must
   include all of the following:
   - the merged pull request URL;
   - the output of `git fetch && git status -sb` on `main`, showing a clean tree in sync with
     `origin/main`;
   - `git log --oneline -5 origin/main`;
   - the tails of `mvn -B clean verify` and `scripts/ci_guardrails.sh`;
   - for each ID: the test name, and the repro output after the fix.

   Do not report a phase as committed, merged or done unless that output shows it.
9. **Keep the review artifacts.** Do not delete `tools/review-repros/2026-12-03/` or edit
   `docs/meshforge-review-2026-12-03.md`. Record progress in the status table at the end of this
   file.

## Phase 0. Land the review artifacts

Publish the review snapshot in one PR based on current `origin/main`. The local
`review/meshforge-2026-12-03` at `afd86ad` is the immutable reviewer's copy. Use its
files as the source, without bringing the review branch's commits into the PR history.

Acceptance on `origin/main`:

- The docs index links the review and this work order. The comparison tool lives in
  `tools/benchmarks/meshopt-compare/` and the standalone review programs in
  `tools/review-repros/2026-12-03/`.
- Publish every ordinary case from each mixed program, including cache cases 3, 3c and 3d,
  MGI cases 1b and 6, glTF `view-overflow-aioobe` and OBJ `hugeexp`. MGI 1b uses the cube's
  actual chunk count and a truncated directory so its allocation stays small. Preserve F2 and F9.
- Omit only the eleven standalone cases listed below. The repro README maps them to the same
  regressions. Restoring the standalone examples after their respective fixes merge is optional.

| Phase | Finding | Original program and case | JUnit test (Phases 1 and 4) | Expected exception |
|---|---|---|---|---|
| 1 | R1 | `Cache.java` · `3b` | [`RuntimeGeometryCacheIOTest#rejectsSubmeshCountBeyondPayload`](../meshforge-runtime/src/test/java/org/dynamisengine/meshforge/runtime/cache/RuntimeGeometryCacheIOTest.java) | `IOException` |
| 1 | R2 | `Mgi.java` · `1` | [`MgiReaderValidationTest#rejectsChunkCountBeyondDirectory`](../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 1 | R2 | `Mgi.java` · `2` | [`MgiReaderValidationTest#rejectsVertexCountBeyondStream`](../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 1 | R2 | `Mgi.java` · `3` | [`MgiReaderValidationTest#rejectsSchemaCountBeyondTable`](../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 1 | R2 | `Mgi.java` · `4` | [`MgiReaderValidationTest#rejectsSubmeshCountBeyondTable`](../meshforge-mgi/src/test/java/org/dynamisengine/meshforge/mgi/MgiReaderValidationTest.java) | `MgiValidationException` |
| 4 | R5 | `GltfRepro.java` · `deep-nesting` | [`GltfMeshLoaderTest#rejectsNestingBeyondLimit`](../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `GltfRepro.java` · `view-overflow-oom` | [`GltfMeshLoaderTest#rejectsBufferViewOutsideBuffer`](../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `GltfRepro.java` · `meshopt-bomb` | [`GltfMeshLoaderTest#rejectsUnsupportedMeshoptViewBeforeAllocation`](../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `MeshoptRepro.java` · `meshopt-bomb` | [`GltfMeshLoaderTest#rejectsUnsupportedMeshoptExtensionBeforeDecode`](../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/GltfMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `PlyOffRepro.java` · `ply-huge-count` | [`PlyMeshLoaderTest#rejectsVertexCountBeyondLimit`](../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/PlyMeshLoaderTest.java) | `IOException` |
| 4 | R4 | `PlyOffRepro.java` · `off-huge-count` | [`OffMeshLoaderTest#rejectsVertexCountBeyondLimit`](../meshforge-loader/src/test/java/org/dynamisengine/meshforge/loader/OffMeshLoaderTest.java) | `IOException` |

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

## Phase 1. Files on disk: runtime cache and MGI

**IDs:** F2, R1, R6, R7, F9, R2, R3. Also correct the `docs/releases/1.2.0.md` statement that the
cache format is unchanged (D10). It went from version 1 to version 2.

Phase 1 comes first because it adds `BAKE_VERSION`, which every later phase relies on.

**Acceptance:**
- **Cache file location:** the cache for `lucy.obj` is `lucy.obj.mfgc`. `lucy.obj` and `lucy.off`
  no longer collide.
- **Stale caches are rejected.**
  - A cache is stale when the stored source size or the stored source mtime differs from the
    source file. "Differs" means not equal, not just newer.
  - A cache is also stale when its `BAKE_VERSION`, pipeline identity or pack spec hash differs.
  - The `Cache.java` repro case "older-mtime replacement" now rebuilds.
- **Corrupt caches are rebuilt.**
  - A corrupt `.mfgc` (any case in `Cache.java`) is detected, discarded and rebuilt.
  - `load()` never throws for a corrupt cache.
  - A payload that is internally inconsistent fails validation: byte counts don't match counts ×
    stride, an index is out of range, or a submesh is out of range.
- **Read-only directories:** a read-only asset directory still returns the rebuilt payload. The
  write failure goes to `System.Logger` at WARNING.
- **Cache file permissions** are 0644, or inherit the directory's default. The temp file is fsynced
  before the atomic move.
- **MGI:**
  - TANGENT, JOINTS, WEIGHTS and COLOR round-trip.
  - String material IDs round-trip through a material-name table.
  - A missing material (`null`) is distinct from slot 0.
  - The version is 1.1, and 1.0 files still read.
- **Hostile MGI files:** malformed binary inputs covered by R2 raise `MgiValidationException` before
  allocating beyond the file size. Exercise the four mapped cases with bounded fixtures and the original overflow-scale field values.
- **Trusted fast path:** non-finite positions and positions outside the stored bounds are rejected,
  in one O(n) pass.
- **Inflate:** `RuntimePayloadCompression` inflate stops at `expectedBytes` and rejects anything
  larger.

## Phase 2. Core and packing correctness

**IDs:** F1, F3, F6, F7, F8, F10, F11, F12, D3, D9. Bump `BAKE_VERSION`.

**Acceptance:**
- **Golden bake:** Bake a committed OBJ containing UVs with `RuntimeGeometryLoader`,
  `MeshLoaders.defaultsFast()` and `Packers.realtime()`. The runtime JUnit suite checks the CRC32C
  of the serialized vertex, index and submesh data and the ordinal dictionaries. Append a fingerprint
  beside `BAKE_VERSION` on each byte-changing bump. The fast OBJ parser starts importing the
  fixture's UVs in Phase 4 (L2).
- **Cache policy:** Document precisely which freshness checks the public three-argument
  `RuntimeGeometryCachePolicy.shouldRebuild` performs and which require a configured loader.
- **F1:**
  - Ops that respect submeshes pass uncovered index spans through unchanged.
  - `ValidateOp` rejects overlapping submeshes with a clear message.
  - All of `Repro1 submeshGap|submeshOverlap` and `Repro5` behave correctly.
- **F3:** a reused `RuntimePackWorkspace` produces the same bytes as a fresh one (`Pack.java` B
  reports 0 differing bytes).
- **F6:**
  - Normals are accumulated per position, not per vertex index.
  - Threshold mode splits vertices whose face clusters differ.
  - The `Meshes.cube` corners and `Repro3` (UV seam on a smooth ridge) come out correct.
- **F7 and D9:**
  - Mirrored-UV seams get tangents with the correct sign. `Repro6` gives (±0.87, ±0.5, 0) with
    matching w.
  - The fallback tangent is orthogonalised against the normal.
  - `ValidateOp` accepts `realtime()` output.
  - F32x3 tangents are either handled or rejected with a clear error.
- **F8:**
  - Weld is non-transitive: `Repro1 weldChain` keeps vertices more than ε apart.
  - Triangles that become degenerate during the remap are removed.
- **F10:**
  - UNORM8 weights sum to exactly 255.
  - Joints widen to U16 automatically when the maximum is above 255.
  - UVs follow the UV decision below.
- **F11:** UINT16 is used only when the maximum index is below 0xFFFF, and index byte sizes are
  padded to a multiple of 4.
- **F12:** a `RuntimePackPlan` either snapshots the mesh or detects that the mesh changed after
  planning.
- **D3:** U8 and U16 attribute views read back unsigned values, and F16 views store real half
  floats.

## Phase 3. Meshlets

**IDs:** F4, F5, P2, D4. This covers the meshlet part of M3.

**Acceptance:**
- **Standalone weld carry-over:** compute grid width using finite positions. Skip every vertex
  containing NaN or infinity during spatial lookup and insertion, leaving it unwelded.
  Cover direct `Ops.weld` usage with `assertTimeoutPreemptively`. The reviewer measured 8–9 s
  with one non-finite dragon vertex and about 3 ms for finite input.
- **Per material:** meshlets are built per submesh (`Meshlet.java` and `Repro1 meshletMaterial`).
- **meshoptimizer layout:**
  - Each meshlet has a vertex list (`int[]`) and u8 local triangle indices.
  - Bounds are a sphere centre and radius, plus a cone apex, axis and cutoff, with the culling test
    documented the same way as `meshopt_computeMeshletBounds`.
  - `Repro1 cone` no longer rejects a front-facing meshlet.
  - Positions are read using the attribute's component count.
- **One meshlet builder:**
  - The op and the packer use the same builder, which follows vertex adjacency and falls back to
    the nearest seed.
  - `ClusterizeMeshletsOp` stores its meshlets on the mesh (or in an op result), and the packer
    consumes them instead of re-deriving them.
- **Targets**, measured with `meshopt-compare` and `Repro2 cluster`:
  - `Ops.clusterizeMeshlets()` on stanford-bunny takes ≤ 200 ms (baseline 83 s).
  - Meshlet counts with 64 vertices / 124 triangles are within 3% of meshoptimizer's (bunny: 719,
    so ≤ 741).
- **Formats:** MGI meshlet chunks and the GPU visibility payload carry the new data. Bump
  `MgiVersion` and `BAKE_VERSION` as needed.

## Phase 4. Loaders

May be split into two pull requests, (a) and (b).

**IDs, in this order:**
1. Silent data loss first: L5, L9, L10.
2. Then rejected files: L1, L2, L3, L4, L6, L7, L8, L11.
3. Robustness: R4 and R5.

**Acceptance:**
- **Cache identity:** Replace the random identity in `MeshLoaders.Builder.build()` with a versioned,
  deterministic identity derived from the sorted extension-to-loader-class map, or deprecate the
  unnamed builder and direct callers to an explicit stable identity. Cover cross-run reuse, ordering
  and distinct configurations. Bump the built-in registry identities when their loader output changes.
  Update the golden bake and bake version when the imported OBJ UVs change packed output.
- Every case in `StlRepro`, `ObjRepro`, `GltfRepro`, `MergeRepro`, `PlyOffRepro` and
  `MeshoptRepro` either loads correctly or fails with an `IOException` that names the file. The
  details below say which.
- **L1:** ASCII STL is detected as ASCII when `84 + 50 × count != fileSize`, and is loaded through
  a path.
- **L2 (OBJ):**
  - Load `vt` and `vn`, deduplicating (v, vt, vn) tuples with an open-addressing map. No boxing.
  - Each `usemtl` starts a submesh.
  - Negative indices and `\` continuation work.
  - Then delete `ObjMeshLoader` and make `defaults()` the single registry, with the fast OBJ loader
    and glTF.
- **L3:** remove the LZ4-based meshopt path and its tests. A file that uses `EXT_` or
  `KHR_meshopt_compression` fails with "meshopt compression is not supported yet". Porting the
  real codec is a separate, later item.
- **L4 (glTF):**
  - External `.bin` URIs resolve relative to the file and must stay inside its directory.
  - Normalized u8/u16/i8/i16 accessors and KHR_mesh_quantization load.
  - Accessors without a bufferView are zero-filled.
  - Strips and fans are converted to triangle lists; points and lines are skipped and counted.
  - `extensionsRequired` is checked against a supported list.
  - Multi-mesh files load through `MeshLoaders.load` with the default scene's world transforms
    baked in. Winding is flipped when the determinant is negative.
  - `loadMeshes` keeps its local-space behaviour.
- **L6:** polygons are ear-clipped in the plane of the Newell normal. Triangles and convex quads
  keep the fast fan.
- **L7:** PLY reads the header into element and property descriptors, and supports ASCII, binary
  little-endian and binary big-endian.
- **L8:** OFF accepts the `ST`/`C`/`N`/`4`/`n` prefixes and counts on the header line.
- **L11:** fall back to `Double.parseDouble` when a number has more than 18 significant digits or
  |exponent| > 350.
- **R4:**
  - All size calculations use `long` or `*Exact`.
  - Counts are checked against the remaining bytes before allocating.
  - `MeshLoadOptions` gains limits with defaults: `maxVertices` 50M, `maxIndices` 150M,
    `maxDecodedBytes` 2 GiB.
  - The five R4 cases in the Phase 0 table fail promptly with `IOException` in the normal suite.
- **R5:**
  - MiniJson has a depth limit of 64.
  - Missing required fields raise `IOException`.
  - `MeshLoaders.load` wraps any `RuntimeException` as `IOException("<path>: ...")`.
  - `LoaderStressFuzzTest` uses structured mutations of the valid fixtures, not just random ASCII.

## Phase 4b. Loader conformance

Load Sponza and Holodeck with their source triangle counts, corner attributes and material ranges.
Expose triangulation diagnostics. Give unindexed glTF triangles a drawable range, omit empty
ranges from skipped modes and invalidate sidecars when an external buffer changes. Run the six
licensed Khronos fixtures in the normal suite with exact counts and a 0.2% winding tolerance.

## Phase 5. Performance

**IDs:** P1, P3, P4, P5, P6, P7, P8, T3. Bump `BAKE_VERSION`, because P4 and P6 change the baked
bytes.

**Targets.** Run `meshopt-compare` before and after, and paste both outputs into the pull
request. The baselines are in the review.
- **Normals carry-over:** use a fresh deep copy per timed run, outside the timed section.
  Replace per-vertex `Position` records, `HashMap<Position, Group>` and group objects with
  open-addressed exact-position deduplication on float bits, an `int[]` shadow index and flat
  accumulation arrays. Replace boxed keys and lists in `CornerGroups`. Keep all Phase 2 normals
  regressions unchanged, including hard edges, UV seams and copied morph deltas.

  | Reviewer measurement | Phase 1 | Phase 2 | Phase 5 target |
  |---|---:|---:|---:|
  | Dragon `normals(180)` | 1.8 ms | 22.6 ms | ≤ 4 ms |
  | Dragon `realtimeFast()` | 2.3 ms | 22.3 ms | ≤ 5 ms |
  | RevitHouse `realtimeFast()` | 7.4 ms | 53.8 ms | Report before/after |

  Profile full `realtime()` on the dragon. It rose from 802 to 1,024 ms while vertex-cache
  time held steady. Report time and vertex counts by stage to test whether normal splits explain
  the change. RevitHouse went from 1,063 to 762 ms over the same revisions.
- **Cone-culling effectiveness.** Add a cone mode to `tools/benchmarks/meshopt-compare` using
  the reviewer's `/private/tmp/claude-501/-Users-larrymitchell-Dynamis-Layer2-Geometry-Animation-MeshForge/b1228417-3f13-498a-8fad-45ada1a63ade/scratchpad/p3check/ConeCompare.java`. Use 200,000 camera/meshlet samples, seed 42, camera
  distances 1.5–5× the mesh radius and meshlet limits 64/124. Compare the culled fraction.

  | Mesh | MeshForge (Phase 3) | meshoptimizer weight 0 | meshoptimizer weight 0.25 |
  |---|---:|---:|---:|
  | bunny | 26.9% | 31.1% | 31.6% |
  | lucy | 3.7% | 5.6% | 8.4% |
  | dragon | 8.0% | 11.0% | 12.5% |
  | nefertiti | 17.5% | 22.0% | 22.7% |

  Target within 10% relative of the weight-0.25 result on **each** mesh. Start with axis, cutoff
  and apex construction in `meshopt_computeMeshletBounds`. Assess normal coherence during
  clustering if needed. Retain the conservative-culling test and require zero false culls.
- **P1 (vertex cache):**
  - xyzrgb_dragon takes ≤ 100 ms (baseline 801 ms; meshoptimizer 31.5 ms).
  - `acmr(fifo16)` on each of the four baseline meshes stays within 1% of the 2026-12-03 values
    (0.696, 0.678, 0.680, 0.677).
  - RevitHouse after `run.sh weld` takes ≤ 150 ms (baseline 1,028 ms).
- **P3 (weld):** in `Repro2 weld`, coordinates near 3000 take at most 2× the time of coordinates
  near 1.
- **P4:** the default alignment is 4. The `realtime` stride for pos+normal+uv is 20 bytes.
- **P5:** remove `SimdNormalPacker`. `MeshPacker` and `RuntimeMeshPacker` are byte-identical on the
  `realtime` and octa specs; add a test.
- **P6:** `RuntimeGeometryLoader` bakes with the full `realtime` pipeline.
- **P7 and P8:**
  - Provide non-copying internal access or `writeTo` methods for meshlet vertex and triangle
    indices so packing and upload avoid the copies in `Meshlet.vertices()` and `triangles()`.
  - Replace the position-array snapshot in `MeshletPartition` with a CRC32C fingerprint for edit detection.
  - The index buffer is copied once per pack.
  - glTF uses `ByteBuffer` slices instead of copying each bufferView.
  - MGI uses bulk get/put.
  - `MorphTarget` gains non-copying accessors for internal use.
  - `MeshBuilder` and the text loaders use primitive arrays.
- **T3:** add JMH states for real fixtures (stanford-bunny, xyzrgb_dragon, RevitHouse after weld)
  to the vertex-cache, weld, meshlet and pack benchmarks. Remove the loader JMH profile's
  `forks=0` default. Update `perf/baseline.csv` with the new numbers.

## Phase 5b. Authored tangent repair and performance gates

- Repair authored tangent directions in both realtime presets. Preserve handedness, project onto
  the normal plane and regenerate unusable directions from UVs or a perpendicular axis. Keep
  explicit validation strict. Bake and reopen AnimatedMorphCube and VertexColorTest, test signed
  byte quantization, ship the upstream licenses and bump the bake version.
- Bring the synthetic tangent gate below 1.29145 ms/op and retain the Phase 2 handedness tests.
  The independent review measured 1.11 ms at the review commit, 1.12 ms after Phase 1 and
  2.15 ms after the Phase 2 handedness split.
- Refresh the synthetic vertex-cache, pipeline and weld baselines using the Phase 5 gate measurements.

## Stop: owner review

After Phase 5b, stop and report. These items are **not** in this work order. They need the owner's
decision first:
- **D1:** the op mutation contract.
- **D2:** one packing kernel, and borrowed vs owned payloads.
- **D5** beyond what L2 does.
- **D6, D7 and D8.**
- **D10** beyond the release-note fix: placeholder Javadoc, and adding Checkstyle and SpotBugs.
- **All M items:** simplification, overdraw, MikkTSpace, the real meshopt codec, Draco, FBX and so
  on.

## Decisions (use these defaults)

| Topic | Default |
|---|---|
| Cache file name | `<file name with extension>.mfgc`, next to the source |
| Cache staleness key | Source size and mtime (equality), `BAKE_VERSION`, pipeline identity (loader registry id plus op list) and the pack spec hash. No content hash, because it is too costly per load. |
| Checksums | CRC32C (`java.util.zip.CRC32C`) over each payload, in `.mfgc` and in each MGI chunk |
| `BAKE_VERSION` | `int` constant in `meshforge-runtime`, starting at 1. Bump it whenever packed bytes change. |
| Cache write failure | Log at WARNING through `System.Logger` and return the rebuilt payload |
| Weld clustering | Non-transitive. The cluster representative is the first vertex in index order, and a vertex joins only if it is within ε of the representative. |
| Weld cells | `long` cell coordinates, cell size `max(ε, maxAbsCoord × 2^-20)` |
| Normals | Group by exact position. Threshold mode may increase the vertex count; document this. |
| Tangents | Lengyel's method with handedness-aware vertex splitting, and an orthogonalised fallback. Porting MikkTSpace is out of scope (M4). |
| UV packing in `realtime` | UNORM16x2 when every UV is in [0, 1], otherwise F32x2. Both need no shader changes. F16 UVs only through an explicit spec. |
| Joint widening | U8 if the maximum joint is ≤ 255, otherwise U16 |
| Index width | UINT16 if the maximum index is < 0xFFFF, otherwise UINT32. Pad index byte sizes to 4. |
| Meshlet limits | 64 vertices, 124 triangles by default. The layout and bounds semantics follow meshoptimizer. |
| Multi-mesh glTF through the registry | Bake the default scene's world transforms. Flip winding when the determinant is negative. |
| Loader limits | `maxVertices` 50M, `maxIndices` 150M, `maxDecodedBytes` 2 GiB, MiniJson depth 64 |
| MGI | Version 1.1 adds semantic IDs for TANGENT, JOINTS, WEIGHTS and COLOR, a material-name table chunk and a "no material" sentinel. It reads 1.0. |

## Status (Codex updates this table in each phase's pull request)

| Phase | IDs | PR | Merged | Notes |
|---|---|---|---|---|
| 0 | review artifacts | [#4](https://github.com/ljramones/MeshForge/pull/4) | [`de0486d`](https://github.com/ljramones/MeshForge/commit/de0486d) | 30 artifact paths. Eleven cases mapped to Phase 1 and Phase 4 tests. |
| 1 | F2 R1 R6 R7 F9 R2 R3 D10(release note) | [#5](https://github.com/ljramones/MeshForge/pull/5) | [`c11c730`](https://github.com/ljramones/MeshForge/commit/c11c730) | Cache v3, bake version 1, MGI 1.1 and bounded inflation. |
| 2 | F1 F3 F6 F7 F8 F10 F11 F12 D3 D9 | [#6](https://github.com/ljramones/MeshForge/pull/6) | [`56c6941`](https://github.com/ljramones/MeshForge/commit/56c6941) | Bake version 2, golden OBJ, cache v4. The PR records the red tests and the repro output. |
| 3 | F4 F5 P2 D4 + standalone weld | [#7](https://github.com/ljramones/MeshForge/pull/7) | [`a17f1cb`](https://github.com/ljramones/MeshForge/commit/a17f1cb) | Material-local meshlets, MGI 1.2 meshlet chunks, bake version 3 and finite-only welding. PR contains fixture timings and repository proof. |
| 4 | L5 L9 L10 L1 L2 L3 L4 L6 L7 L8 L11 R4 R5 | [#8](https://github.com/ljramones/MeshForge/pull/8) | [`7883401`](https://github.com/ljramones/MeshForge/commit/7883401) | Unified loader registry, scene import, checked allocation limits and bake version 4. PR contains test and repro evidence. |
| 4b | Loader conformance and external buffer cache keys | [#9](https://github.com/ljramones/MeshForge/pull/9) | [`a1b8712`](https://github.com/ljramones/MeshForge/commit/a1b8712) | Cache v5 and bake version 5. |
| 5 | P1 P3 P4 P5 P6 P7 P8 T3 | [#10](https://github.com/ljramones/MeshForge/pull/10) | [`67b5ef6`](https://github.com/ljramones/MeshForge/commit/67b5ef6) | Bake version 6. Performance targets met. All twelve fixture gates pass. The synthetic tangent gate remained over its limit following the Phase 2 regression. |
| 5b | Authored tangents, tangent generation, synthetic baselines | [#11](https://github.com/ljramones/MeshForge/pull/11) | [Repository proof in #11](https://github.com/ljramones/MeshForge/pull/11) | Bake version 7. Both Khronos models bake and hit cache. All 17 gate rows pass. |
