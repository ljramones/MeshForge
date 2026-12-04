# Work order: MeshForge 1.3.0 release, consumer upgrades and API decisions

Issued 2026-12-03. The owner approved every Part 2 default and set the four review stops
on 2026-12-04. Part 2 starts after the owner reviews Part 1.

| | |
|---|---|
| Implementer | Codex |
| Reviewer | Claude, against this document |
| Starting point | `main` at `223db1e`: all phases of [the review work order](meshforge-review-2026-12-03-work-order.md) are merged |
| Inputs | [2026-12-03 review](meshforge-review-2026-12-03.md), which defines the D and M IDs; PR [#10](https://github.com/ljramones/MeshForge/pull/10), which raises two packing-API questions |
| Tools | `tools/benchmarks/meshopt-compare/run.sh` (`cache`, `weld`, `cone`, `stages`); `scripts/perf-gate.sh` |

**Why this order.**
- Every Phase 1–5b fix sits on `main` under the unreleased version 1.2.0.
- Most consumers still pin 1.1.0, the last version on Maven Central.
- DynamisGPU's CI falls back to building MeshForge from commit `4ffb01a`, which predates the
  review.
- So nothing outside this repository runs the fixes yet. Part 1 ships them.
- Part 2 settles the API that the rewritten renderer and later features will build on.

## Scope

**In scope:** MeshForge itself, plus seven consumers: DynamisCollision, Animis, DynamisGPU,
DynamisAssetPipeline, DynamisTerrain, DynamisAudio and DynamisPhysics.

**Out of scope:**
- **DynamisLightEngine:** it is being rewritten. Do not change it, build it or report on it.
- **DynamisGames:** its MeshForge users (`mgi-basics`, `skinned-mesh-basics`) depend on
  LightEngine modules. Both stay on 1.1.0 until the renderer rewrite.
- **The M items** (simplification, MikkTSpace, codecs and so on): they are later work.

## Rules

The rules of the previous work order still apply: one phase per pull request, test first,
stay in scope, no new runtime dependencies, version file formats, keep docs true, prove the
repository state, and keep the review artifacts. In addition:

1. **Commit this file and add it to `docs/README.md`** in the Phase 6 pull request.
2. **Consumer repositories.**
   - Use one pull request per repository, on branch `chore/meshforge-<version>`.
   - Change only what the phase lists.
   - The owner merges consumer pull requests.
   - Do not release consumer repositories. Each consumer pins MeshForge directly, so Maven's
     nearest-wins rule overrides older MeshForge versions that arrive transitively.
3. **Guard values.** Part 2 must not make any of the following worse by more than 10% in time.
   Quality figures must stay equal or improve. Measure with the Phase 5 methods: a fresh deep
   copy outside the timed section, and the median of runs.

   | Measurement | Value at `223db1e` |
   |---|---|
   | Dragon `normals(180)` | 3.0 ms |
   | Dragon `realtimeFast()` | 3.9 ms |
   | Dragon `realtime()` | 82 ms |
   | Dragon vertex cache (meshopt-compare) | 65.5 ms |
   | Dragon meshlets | 156 ms |
   | RevitHouse weld, then vertex cache | 81 ms |
   | ACMR fifo16, four baseline meshes | 0.693 / 0.678 / 0.679 / 0.676 |
   | Cone-culled share: bunny / lucy / dragon / nefertiti | 30.8 / 8.2 / 12.2 / 22.8 % |
   | `recalculateTangents` gate | 1.25 ms/op |
   | All rows of `perf/baseline.csv` | pass |

4. **Report deviations.** If a target cannot be met without changing output that this document
   says must stay identical, stop. Report the profile and the best result, and do not change
   any baseline. The owner decides.

5. **Phase merges and reporting.** Check that CI passed on the exact current `main` commit
   before starting each phase. Keep one MeshForge PR per phase. Merge each phase PR after
   green CI, put the usual repository proof in that PR, then continue within the chunk.
   Stop immediately for a rule 4 deviation or a new owner decision. Report once per chunk
   and list every PR merged in it. The owner publishes releases and merges consumer PRs.

| Chunk | Phases | Stop point |
|---|---|---|
| 1 | 6b and 7 | Release PR merged, tag pushed, 1.3.0 draft and verified bundle ready for owner publication. |
| 2 | 8 | Open all seven consumer PRs together after publication. Stop for owner review of Part 1. |
| 3 | 9–13 | After Phase 13 merges, rerun the complete rule 3 guard-value table and the full performance gate. Paste both and stop. |
| 4 | 14 and 15 | Release PR merged, tag pushed, 1.4.0 draft and verified bundle ready for owner publication. |

---

# Part 1. Ship 1.3.0

## Part 1 decisions (use these defaults)

| Topic | Default |
|---|---|
| Version | **1.3.0**. The Phase 7 dry run found one consumer compile fix: DynamisGPU’s exhaustive vertex-format switch needs the new `UNORM16x2` case. The owner retained 1.3.0 and approved that migration, the Terrain road-test decoder and the Collision cone correction. |
| Relocation module | Remove `meshforge-runtime-relocation`. The integration plan's W3 shipped it for one release, which was 1.2.0. |
| Distribution | **GitHub release only, as for 1.2.0:** `meshforge-1.3.0-maven.zip` and `SHA256SUMS`. **No Maven Central deploy**: the owner's Central account allows only 7 uploads a month. Do not run `./deploy.sh`. Consumers install the bundle in CI (Phase 8). Developers run its `install.sh` once. |
| Unused dependencies | Where a consumer declares MeshForge but no source file imports it, remove the dependency and its `requires` instead of bumping it. This applies to `animis-runtime` and `dynamis-audio-simulation`. |

## Phase 6. Leftovers from the review

**6.1 Tangent gate headroom.**
- **Problem:** `MeshOpsBenchmark.recalculateTangents` runs at 1.250 ms/op against a 1.291 ms/op
  limit, which leaves only 3%.
- **Target:** ≤ 1.16 ms/op, at least 10% under the limit, with `perf/baseline.csv` unchanged.
- **Output must stay identical:**
  - First add a golden test: CRC32C over the indices and every attribute's bits after
    `Ops.tangents()`.
  - Run it on the benchmark's rich 256×256 grid, `fixtures/sponza/sponza.obj` and
    `fixtures/holodeck/holodeck.obj`.
  - Record the values at `223db1e`. The test must pass before and after.

**6.2 Normals with a crease threshold.**
- **Problem:** `normals(60)` costs about 4× `normals(180)`. On the dragon that is 10.1 ms vs
  2.5 ms; on RevitHouse after weld, 12.1 ms vs 3.6 ms (deep-copy time excluded). Every runtime
  bake now uses `normals(60)` for meshes without normals.
- **Target:** on both meshes, `normals(60)` takes at most 2× `normals(180)`, measured in the same
  run.
- **Output must stay identical:** add a golden test like 6.1's covering vertex count, indices
  and normal bits, on the dragon and RevitHouse after weld.
- **Benchmarks:** add a `normals60` state to `RealMeshBenchmark` and its rows to
  `perf/baseline.csv`.

**6.3 PLY and OFF fixtures.**
- **Problem:** `fixtures/ply/` and `fixtures/off/` are not tracked in git (review item T2).
- **Valid fixtures to add:**
  - PLY in ASCII, binary little-endian and binary big-endian, with normals, UVs (`s`/`t` and
    `u`/`v` names), vertex colours, one quad and one concave pentagon;
  - OFF, COFF and NOFF, with comments and blank lines.
- **Broken fixtures to add:**
  - a truncated binary body;
  - a face index out of range;
  - a declared count larger than the data.
- **Tests:**
  - Load each valid fixture through `MeshLoaders.defaults()` and assert exact vertex and
    triangle counts and attributes.
  - Each broken fixture must throw an `IOException` whose message contains the file name.
- **Approved PLY import contract:** recognize complete `s/t`, `u/v`, `texture_u/texture_v` and
  `texture_s/texture_t` pairs as UV0 F32x2 using OBJ's V convention. Import RGB with optional
  alpha as COLOR0 F32x4. Normalize integer colors to [0, 1], preserve floats and default alpha
  to 1. Ignore unknown properties. Record the golden OBJ CRC32C for bake 8.
- **Docs:** update `fixtures/README.md` and `docs/mesh-fixtures.md`.

**6.4 Status table.** In the previous work order, set the 5b merge column to `223db1e`.

**Acceptance:**
- 6.1 and 6.2 meet their targets with the golden tests unchanged, or are reported under rule 4.
- `scripts/perf-gate.sh` passes on all rows, run twice.

## Phase 6b. Top-left texture coordinates

- Convert OBJ `vt`, the selected PLY UV pair and texture coordinates in OFF variants with an
  `ST` prefix to `(u, 1 - v)` at import. Preserve glTF coordinates and tiling outside [0, 1].
- Load the same textured quad as OBJ and glTF and check UV0 at every corner. Cover PLY and STOFF.
- Generate handedness so `cross(N, T.xyz) * T.w` points toward decreasing V. Test the
  bitangent on a hand-built quad. Strip the authored tangents from Khronos NormalTangentMirrorTest
  and check sign agreement and direction within 15° on at least 99% of nonzero-UV-area corners.
- Record the rich grid, Sponza and Holodeck tangent goldens after the handedness correction.
  Both crease-normal goldens retain their Phase 6 values.
- Bump the bake to 9 and both registry identities to version 5. Append the measured golden OBJ
  CRC32C. Inspect committed MGI fixtures and regenerate any carrying affected UVs.
- Document the convention in `API.md` and the 1.3.0 upgrade notes.

## Phase 7. Release 1.3.0

**7.1 Version.**
- Set 1.3.0 on the parent and every module, including `meshforge-demo`.
- Remove the relocation module.

**7.2 Release notes.**
- Create `docs/releases/1.3.0.md` from `docs/releases/unreleased.md`, then reset
  `unreleased.md`.
- Add an **Upgrading from 1.1.0 or 1.2.0** section with one short paragraph per item:
  - the package and artifact rename (from 1.2.0);
  - the removed `pack.simd` package;
  - 4-byte vertex alignment: read the stride from the layout;
  - UV and joint formats chosen from the data: read formats from the layout;
  - the top-left UV convention, glTF bitangent reconstruction, removal of per-format V flips and regeneration of older
    standalone assets, as described in the Phase 6b upgrade note;
  - vertex counts can grow at creases and mirrored UVs;
  - runtime sidecars now use the full `realtime()` pipeline, cache v5 and bake version 9, and
    rebuild once;
  - the registry identities `meshforge.defaults/5` and `meshforge.registry/5` for deterministic custom registries;
  - the deprecated loader aliases;
  - MGI 1.2 is written, and 1.0 and 1.1 are still read;
  - authored tangents are repaired;
  - weld leaves vertices with non-finite positions unwelded;
  - external glTF buffers are tracked;
  - the `MeshLoadOptions` limits, and that hostile input now fails with an `IOException`.

**7.3 Version references.**
- Update the 1.2.0 references in `README.md`, `API.md`, `docs/runtime-geometry-flow.md` and
  any tool README.
- Keep historical references in the 1.2.0 notes.

**7.4 Reproducible bundle.**
- Add `scripts/release-bundle.sh`. It builds `meshforge-<version>-maven.zip` with the same
  layout as the published 1.2.0 asset: a Maven repository tree with jar, pom, sources and
  javadoc for each published module, plus `install.sh`. It also writes `SHA256SUMS`.
- Inspect the 1.2.0 asset first.
- Leave `meshforge-demo` out of the bundle.

**7.5 Pre-release checks.** Paste into the pull request:
- `mvn -B clean verify` and `scripts/ci_guardrails.sh` tails;
- the perf gate, all rows;
- `meshopt-compare` outputs for `cache` (four baseline meshes), `weld` (RevitHouse) and `cone`;
- `sh install.sh` from the bundle, then a **consumer dry run**:
  - for each Phase 8 consumer, make the Phase 8 change on a local branch;
  - run that consumer's verify command against the installed 1.3.0;
  - all seven must pass.

**7.6 After merge.**
- **Codex:**
  - Tag `v1.3.0` at the merge commit.
  - Create a **draft** GitHub release "MeshForge 1.3.0" with the notes, the bundle and
    `SHA256SUMS`.
- **Owner:** publish the draft. There is no Maven Central deploy.

**Acceptance:**
- The checks in 7.5 pass.
- The tag and the draft release exist.
- No 1.2.0 reference remains outside history.

## End of chunk 1

Report the merged Phase 6b and 7 PRs, draft URL and bundle SHA-256. Stop before owner publication.

## Phase 8. Consumer upgrades

Start after the owner publishes 1.3.0. Prepare DynamisCollision, Animis, DynamisGPU,
DynamisAssetPipeline, DynamisTerrain, DynamisAudio and DynamisPhysics as one batch.
Open all seven PRs together.

**CI bundle step.** 1.3.0 is not on Maven Central, so each consumer's CI installs the bundle
before building:
- download `meshforge-1.3.0-maven.zip` from the `v1.3.0` GitHub release;
- check its SHA-256 against a value pinned in the repository;
- run `sh install.sh`.

Model it on `install_bundle` in DynamisTerrain's `scripts/ci-dependencies.sh`. Where a repository
already has a dependency script, add the step there. Otherwise add one workflow step.

| Repository | Today | Change |
|---|---|---|
| DynamisCollision | `meshforge.version` 1.1.0, resolved from Central | → 1.3.0 and add the bundle step. Use the mesh-local ray origin with the single-sided conservative cone test. Use enabled cone axes for approximate normals and fall back for disabled cones. |
| Animis | `animis-loader`: `meshforge-loader` 1.1.0 and `meshforge.version` 1.1.0, resolved from Central. `animis-runtime` requires MeshForge but imports nothing. | Loader → 1.3.0, and add the CI bundle step. Remove MeshForge from `animis-runtime`'s pom and `module-info.java`. |
| DynamisGPU | `dynamis-gpu-meshforge`: `meshforge-runtime` 1.2.0. CI checks Central, then falls back to building MeshForge commit `4ffb01a`. | → 1.3.0. Replace the Central check and the commit fallback with the CI bundle step. Map `UNORM16x2` to `UNORM16X2` exhaustively and test a realtime payload with in-range UVs. |
| DynamisAssetPipeline | `pipeline-core`: `meshforge` and `meshforge-loader` 1.1.0, resolved from Central | → 1.3.0, and add the CI bundle step |
| DynamisTerrain | `meshforge.version` 1.2.0. `scripts/ci-dependencies.sh` installs the 1.2.0 bundle and builds Collision with `-Dmeshforge.version=1.2.0`. | → 1.3.0 in the pom and both script lines, with the new bundle SHA-256. Decode road-test UVs from the reported F32x2, UNORM16x2 or F16x2 layout. |
| DynamisAudio | `dynamis-audio-simulation` declares `meshforge` 1.1.0. No source imports it. | Remove the dependency. No CI step. |
| DynamisPhysics | `meshforge.version` 1.1.0, resolved from Central. The Jolt and ODE4J extractors read F32x3 positions by layout offset. | → 1.3.0, and add the CI bundle step. Confirm that the pack spec they use keeps POSITION as F32x3. |

**Acceptance, per repository:**
- `mvn -B verify` passes locally after `install.sh`.
- CI is green using the bundle step.
- `mvn dependency:tree -Dincludes=org.dynamisengine:meshforge*` shows only 1.3.0. Paste it into
  the pull request. DynamisAudio is the exception: it declares no MeshForge dependency, so
  anything listed comes transitively from the DynamisCollision release it already pins.
- Terrain preserves the W4 road, foliage and determinism assertions. Only the road-test
  component reader changes. Collision covers a front-facing hit, backface rejection,
  disabled-cone fallback and the near side of a real packed closed mesh.
- **Open finding.** Collision raycasts stop at meshlet bounding boxes. Hit distances and
  normals are approximate. Triangle-level intersection is deferred.

## End of chunk 2. Owner review of Part 1

Report the merged MeshForge pull requests, the release URL and the bundle's SHA-256, and the
seven consumer pull request URLs with their state.

---

# Part 2. API decisions

**Release:** 1.4.0, in Phase 15.

**Versioning rule.** Minor releases may add enum constants and change documented output
formats. State those changes in the upgrade notes and exercise exhaustive consumer switches
in the release dry run. Removing or renaming public API requires a major version. Part 2
deprecates such API ahead of removal in 2.0.0.

## Part 2 decisions (approved by the owner on 2026-12-03)

The owner accepted the recommended default in every row. Implement the defaults as written.

| ID | Decision | Recommended default | Affects | Owner |
|---|---|---|---|---|
| D1 | Should pipelines modify the caller's mesh? Today, ops such as ComputeBounds, ClusterizeMeshlets, EnsureTriangles and RemoveDegenerates modify their input. Weld, CompactVertices and OptimizeVertexCache return a new mesh. `MeshPipeline.run(mesh, ops…)` is the only entry point and discards its `MeshContext`. | `MeshPipeline.run` and the `Pipelines` presets never modify the caller's mesh: they deep-copy once at entry (dragon 0.5 ms, RevitHouse 1.1 ms). Add `MeshPipeline.runOwned(…)` for callers that hand over the mesh, with no copy. Add `run(mesh, context, ops…)`. Weld publishes `weld.vertexRemap` next to the existing vertex-cache remap. Document that `MeshOp.apply` may modify its input and that callers must use the returned mesh. The runtime fast-plan path is unchanged. | Every caller of `Pipelines` and `MeshPipeline` (Terrain roads, AssetPipeline): behaviour only, no compile change | OK |
| D2a | One packing kernel? | `MeshPacker` and `RuntimeMeshPacker` call one internal kernel. Output is byte-identical across entry points for every preset. | Internal | OK |
| D2b | Owned vs borrowed payloads. `payloadFromRuntimeWorkspace` returns buffers that the next pack into the same workspace overwrites, and nothing in the type says so. | `RuntimeGeometryPayload` stays the owned type: its buffers are never reused. Add `RuntimeGeometryPayloadView`, which is valid until the next pack into its workspace and has `copy()` to an owned payload. `payloadFromRuntimeWorkspace` returns the view. No in-scope consumer calls it (checked 2026-12-03). | DynamisGPU and Terrain use the owned type unchanged | OK |
| D2c | Empty index arrays. `MeshPacker` reports UINT16 with count 0, while the runtime path reports no index type. | A null index array means non-indexed: no index type, draw by vertex count. An empty array means indexed with zero triangles: UINT16, count 0. Both paths follow this rule. | Internal | OK |
| D2d | Meshlet specs in the runtime path. `RuntimeMeshPacker` throws `UnsupportedOperationException` for `realtimeWithMeshlets()`. | Support them. The kernel packs meshlets on both paths. `RuntimeGeometryPayload` gains optional meshlet buffers (descriptors, vertices, triangles, bounds) as an additive change. The sidecar stores them, with a cache version bump and a `BAKE_VERSION` bump. | Meshlet consumers, including the renderer rewrite | OK |
| D2e | Public `RuntimeGeometryCacheIO.write(path, payload)` writes no source key, so `RuntimeGeometryLoader` always discards those files. | Keep `read` and `write` as the standalone `.mfgc` container API. Document that the loader only reuses sidecars it wrote, and that `RuntimeGeometryLoader.prebuild` is the supported way to make sidecars. Add a test. | Docs only | OK |
| D5a | Loading without a `Path`, for archive and pack content. | `MeshLoaders.load(String fileName, ByteBuffer data, MeshLoadOptions)` and an `InputStream` overload. External glTF buffers resolve through a `ResourceResolver` callback. Sidecar caching stays `Path`-only. | Future content packaging | OK |
| D5b | Removing `defaultsLegacy()`, `defaultsFast()`, `planned()` and the unversioned `Builder.build()`. | Mark them `@Deprecated(forRemoval = true, since = "1.4.0")` now and remove them in 2.0.0. | Callers of the aliases | OK |
| D6a | `realtimeFast(mesh, boolean×4)` and the profiled variant take boolean flags. | Add a `RealtimeOptions` record with a builder, and deprecate the boolean overloads. | Internal and tools | OK |
| D6b | `realtime()` welds with an absolute ε of 1e-6, whatever the model's units. | ε = 1e-6 × max(1, bounds diagonal). Weld already requires all other attributes and morph deltas to match exactly, so seams cannot merge. Report vertex counts before and after for Sponza, RevitHouse, the dragon and BrainStem, and bump `BAKE_VERSION`. | Runtime bakes | OK |
| D6c | The cache's pipeline identity is a hand-written string in `RuntimeGeometryLoader` that must be edited whenever `Pipelines.realtime` changes. | Derive it from code. Each op exposes `identity()` (name and parameters), and `Pipelines` exposes the realtime plan's identity, including its conditional steps. A test must fail if `realtimeOps` changes without the identity changing. | Cache correctness | OK |
| D6d | `Pipelines` (390 lines) mixes presets, plan execution and profiling. | Split it into presets, the fast plan and profiling classes. Public signatures stay or are deprecated. | Internal | OK |
| D7 | `ViewFrustum` can only be built from an AABB window, so `MeshletFrustumCuller` cannot use a camera. | Build on Vectrix `geometry.FrustumIntersection`, which MeshForge already depends on: `ViewFrustum.fromViewProjection(Matrix4fc, DepthRange)` with ZERO_TO_ONE for Vulkan and Metal, plus sphere tests. The meshlet backface-cone test stays in MeshForge. Give `MeshletFrustumCuller` a camera-driven entry point. | The renderer rewrite, DynamisGPU culling | OK |
| D8 | Scaffolding packages `ops.{raytrace,tessellation,streaming,lod}` (and their `.gpu` packages) and `ops.compress.gpu` are exported. No repository outside MeshForge imports them (checked 2026-12-03). | Use qualified exports (`exports … to` the MGI module, whose `MgiMeshDataCodec` uses them). Delete `ops.compress.gpu`, a generic Deflate wrapper with no users. `ops.cull` and `ops.cull.gpu` stay public. | None outside MeshForge | OK |
| D10a | Placeholder Javadoc: 112 `@param … parameter value`, 165 `@return resulting value` and 141 one-line "Executes x." or "Returns x." stubs. | Real Javadoc on every type and member in exported packages. Delete the stubs elsewhere. | Javadoc jar | OK |
| D10b | No Checkstyle, SpotBugs or JaCoCo in MeshForge or `dynamis-parent`, although the root `CLAUDE.md` names them as the bar. | Add all three to MeshForge. Checkstyle (google_checks) reports in CI and records the count. SpotBugs fails on high priority. JaCoCo reports. Making Checkstyle fail the build is a later decision. | CI | OK |
| D10c | `docs/` has 49 files mixing design notes and result logs. | Move result logs and finished plans to `docs/history/`, and update `docs/README.md`. | Docs | OK |

## Phase 9. D8 and D7

- **D8:** the qualified exports, and deleting `ops.compress.gpu`. Tests that use the hidden
  packages move into, or are opened to, the owning modules.
- **D7:** frustum from a view-projection matrix.
  - Test against Vectrix `FrustumIntersection` on random boxes and spheres.
  - Cover a ZERO_TO_ONE vs NEGATIVE_ONE_TO_ONE case.
  - Drive `MeshletFrustumCuller` from a camera over the dragon's meshlets, and compare
    against brute-force sphere tests: zero false culls.

## Phase 10. D1

**Tests:**
- For each preset and `MeshPipeline.run`, every attribute, index and submesh of the input is
  byte-identical after the call.
- `runOwned` does not copy.
- The composed weld and vertex-cache remaps map every original vertex to an output vertex
  with the same attributes.

## Phase 11. D6

Do D6a to D6d in this order.

**Tests:**
- the D6c identity test;
- the D6b vertex-count report;
- a new golden bake CRC if bytes change.

## Phase 12. D2

Do D2a to D2e.

**Tests:**
- Byte parity between `MeshPacker`, `RuntimeMeshPacker` and `RuntimeGeometryLoader` for every
  preset (debug, realtime, realtimeMinimal, octa, meshlets), on bunny, Sponza and BrainStem.
- Null vs empty index arrays.
- The view is overwritten by the next pack, while its `copy()` is not.
- A meshlet sidecar round-trips with the Phase 3 meshlet invariants:
  - local indices within limits;
  - same triangles and winding;
  - conservative bounds, with zero false culls.

Bump the cache version and `BAKE_VERSION`. In-scope consumers must compile unchanged.

## Phase 13. D5

- **D5a:** archive loading.
  - Test that every format loads from a `ByteBuffer` with results identical to `Path`
    loading.
  - Test a `.gltf` file with external buffers loaded through a resolver.
- **D5b:** the `forRemoval` annotations.

## End of chunk 3

On the green Phase 13 merge commit, rerun every row of the rule 3 guard-value table and
the full performance gate. Paste both results in the Phase 13 PR and report the merged
PRs for Phases 9–13 before starting chunk 4.

## Phase 14. D10

Do D10a to D10c last, so the reformatting does not churn code that Phases 9–13 change.

## Phase 15. Release 1.4.0

- Repeat Phase 7: notes with an upgrade section, bundle, checks and dry run. GitHub release
  only.
- Prepare and dry-run the consumer changes locally. The Phase 8 consumer upgrade procedure
  for 1.4.0 follows owner publication.
- The Part 1 guard values and the perf gate must pass.

## End of chunk 4. Owner publication of 1.4.0

Report the merged Phase 14 and 15 PRs, draft URL and verified bundle SHA-256. Stop before
the owner publishes 1.4.0.

Next work, which is not in this order: M1 simplification first, then M5 and M6, then M7 with
the meshoptimizer part of M9. Schedule M4, M2, M8 and M10 when a consumer needs them.

## Status

| Phase | Items | PR | Merged | Notes |
|---|---|---|---|---|
| 6 | 6.1–6.4 | [Phase 6](https://github.com/ljramones/MeshForge/pull/12) | [b266031](https://github.com/ljramones/MeshForge/commit/b266031) | Five geometry CRCs match `223db1e`. PLY imports UVs and colors. Bake 8 golden OBJ CRC32C is 3607498041. The PR records timing, fixture and cache-upgrade checks. |
| 6b | Top-left UV origin and tangent handedness | [Phase 6b](https://github.com/ljramones/MeshForge/pull/13) | [05af773](https://github.com/ljramones/MeshForge/commit/05af773) | CRC32C after the generated sign correction is 369975342 for the grid, 2617240569 for Sponza, 1044745770 for Holodeck and 2227128858 for the bake 9 OBJ. Both crease-normal goldens retain their Phase 6 values. Both tracked MGI fixtures contain only positions. |
| 7 | Release 1.3.0 | [Phase 7](https://github.com/ljramones/MeshForge/pull/14) | | GitHub Maven bundle, reproducibility check and seven local consumer dry runs. |
| 8 | Seven consumers | | | |
| 9 | D8 D7 | | | |
| 10 | D1 | | | |
| 11 | D6 | | | |
| 12 | D2 | | | |
| 13 | D5 | | | |
| 14 | D10 | | | |
| 15 | Release 1.4.0 | | | |
