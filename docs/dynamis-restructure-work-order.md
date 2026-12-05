# Work order: MeshForge 2.0 and the engine boundary restructure

Status: Issued 2026-12-04. Starts when Phase 8 of [the 1.3 work order](meshforge-1.3-release-and-api-work-order.md)
reports complete.

| | |
|---|---|
| Implementer | Codex |
| Reviewer | Claude, once per chunk |
| Why | The [boundary audit](dynamis-boundary-audit-2026-12-04.md), approved with its defaults. No networking for now. |
| Replaces | Part 2 (Phases 9–15) of the 1.3 work order |
| Later work | [AAA roadmap](meshforge-aaa-roadmap.md), from Milestone A, after this work order |

The core work moves MeshForge facilities to their owning modules (B1–B15) and removes dependencies
on higher engine layers (B16–B19). Amendment 1 adds B20 and decision A10, assigns ML kernels to NNJava,
and defines the G0–G3 and N0–N1 phases. It takes precedence wherever the documents differ.
[Owner-approved Amendment 1](dynamis-restructure-amendment-2026-12-04.md) · [DynamisGPU roadmap](https://github.com/ljramones/DynamicGPU/blob/main/docs/dynamisgpu-roadmap.md)

## Rules

1. **No compatibility work.** Nothing outside these repositories uses them.
   - No deprecations, shims or relocation POMs.
   - When an API moves or changes, fix every in-scope consumer in the same pass.
   - Version numbers just mark releases.
2. **Scope.** Every Dynamis repository except DynamisLightEngine and DynamisGames.
3. **One PR per phase per repository.** Branch from current `main`, merge once CI is green, and put the
   proof of state in each PR: the merged URL, `git status -sb`, and `git log --oneline -3 origin/main`.
4. **Bundles only.**
   - Every Dynamis artifact comes from its GitHub release bundle, with a pinned SHA-256. If a Dynamis
     artifact resolves from anywhere else, a bundle step is missing.
   - Dry runs use a fresh `-Dmaven.repo.local`, seeded only from bundles.
   - Local builds use `-SNAPSHOT`, never a released version.
   - You may publish GitHub releases yourself once the bundle is built twice byte-identical and the
     public download verifies. **The Phase 16 platform release stops for owner review as a whole.**
     Prepare its bundles as drafts, verify their checksums against the BOM, and request one review
     before publishing any of them. [Release milestones](dynamis-restructure-amendment-2026-12-04.md#releases)
5. **Test first.**
   - Each moved or deleted facility gets a test proving its replacement behaves the same.
   - Each fixed gap gets a test that failed before the fix.
6. **Guard values.**
   - The guard table in the 1.3 work order, plus every row of MeshForge's `perf/baseline.csv`, must hold
     after each chunk.
   - Quality figures may only improve.
   - Record a new baseline only where this work order says so.
7. **Stop and report** for:
   - a target that can't be met without changing output this document says must stay the same;
   - any decision this document doesn't settle;
   - any test result that changes for a reason other than the phase's intended change.
8. **Report once per chunk.** List every PR merged and every release with its SHA-256, plus the chunk's
   acceptance evidence.
9. **Owner cleanup.** The owner completed the branch, worktree and run-folder cleanup recorded in G0.
   Preserve the uncommitted files in Animis and Terrain and list them in the chunk report.

## Execution order

Use the execution table in Amendment 1 for the phase sequence and review stops. It also records which
G0 tasks the owner finished and which remain. [Execution table](dynamis-restructure-amendment-2026-12-04.md#execution-order-replaces-the-table-in-the-work-order) · [G0 status](dynamis-restructure-amendment-2026-12-04.md#g0-finish-everything-on-main)

## D0. Documentation

- Commit the boundary audit and this work order, and index both in `docs/README.md`.
- In the 1.3 work order, mark Part 2 as superseded by this document.
- **Roadmap edits:**
  - **Streaming (STRM):** MeshForge encodes the pages, DynamisAssetPipeline cooks them,
    DynamisContent memory-maps and streams them, and DynamisGPU uploads and decodes them.
  - **ANIM-3:** uses Vectrix `BoundingVolumes` (Welzl spheres).
  - **ING-1:** moves to DynamisGltf.
- The root `Dynamis/docs/architecture` folder isn't under git. Edit it in place and list each change in
  the chunk report. In the authority registry:
  - add DynamisSpatialInput and DynamisGltf;
  - add DynamisTexture as planned;
  - name DynamisContent as the owner of world streaming, for asset residency, with a scene-cell layer in
    DynamisSceneGraph.

## L1. One subsystem contract, in DynamisCore (audit B16)

- **Move into `lifecycle`:** merge WorldEngine's plug-in contract into DynamisCore's
  `DynamisSubsystem` and `TickContext`. That contract is:
  - `WorldSubsystem` and `WorldContext`;
  - `SubsystemHealth` and `WorldTelemetrySnapshot`;
  - `DynamisInitException`, `DynamisTickException` and `DynamisShutdownException`.

  Telemetry *aggregation* stays in DynamisDebug.
- **WorldEngine** keeps the orchestration runtime and drives subsystems through Core's contract.
- **Adapters:** `dynamis-audio-world-adapter`, `input-runtime`, `input-window-adapter` and
  `window-glfw` depend on Core, not WorldEngine.
- **Renderer integration.** Isolate WorldEngine's renderer-dependent sample code and its three
  integration test classes, and Debug's renderer telemetry adapter, in opt-in Maven modules or a
  `lightengine` profile. Default builds and CI must resolve zero LightEngine artifacts. Both READMEs
  must identify the rewritten renderer API bundle as the dependency for resuming this coverage.
- **Release:** Core, WorldEngine, Audio, Input and Window.
- **Acceptance:**
  - No module below Layer 7 depends on `world-api` or `world-runtime`.
  - Audio builds without the ECS, Content, SceneGraph, Session or WorldEngine bundles.
  - All suites pass.

## Phase 9. Deletions and relocations (audit B1–B4, B15)

**MeshForge:**
- Delete:
  - `ops/cull` and `ops/cull/gpu`;
  - `ops/compress/gpu`;
  - `ops/{lod,streaming,raytrace,tessellation}`, with their `gpu` subpackages and the MGI chunks
    that store them.
- Keep `MeshletCullBounds` and its `rejectsCamera` test.

**DynamisGPU:**
- Build meshlet visibility planes with Vectrix `FrustumPlanes`. The GPU culling kernel and its
  acceptance checks run at the end of Chunk 2. [Meshlet culling](dynamis-restructure-amendment-2026-12-04.md#gpu-meshlet-culling-kernel-end-of-chunk-2)
- Delete `MeshletVisibilityFrustum` if Vectrix's plane type covers it.

**DynamisTerrain and DynamisVFX:** use Vectrix `FrustumPlanes` and `FrustumIntersection` in place of
`core/lod/Frustum` and the raw `float[24]` planes.

**Vectrix:**
- Delete `render/gpu/MeshletCones`.
- Delete `MeshMath.vertexNormals` (including its angle-weighted mode) and `vertexTangents`.
  Keep the per-triangle primitives.
- Rule 5 fixed defect: Vectrix 4.1.0 assigns one tangent frame to each shared index on a mirrored
  UV edge. This gives corners of opposite handedness the same sign. MeshForge splits the two
  shared vertices and preserves all six corner frames.
- MeshForge keeps area-weighted normals by default. For perpendicular faces with a 4:1 area
  ratio and equal corner angles, its shared normal follows `normalize(1, 0, 4)`. The retired
  angle-weighted mode produces `normalize(1, 0, 1)`. [Milestone E, NRM-1](meshforge-aaa-roadmap.md#e-content-fidelity)
- Rule 5 uses MeshForge 1.3.0 as the reference for the remaining MeshMath removals. Pin each
  further difference in a regression test and record it here. Stop for an output that violates
  MeshForge's own documented contract.
- Fixed Vectrix defect: splitting vertices for UVs caused a lighting seam. MeshForge smooths
  matching positions within the angle threshold. At 180° both copies of the 4:1 edge receive
  `normalize(1, 0, 4)`; at 60° the perpendicular faces keep their own normals.
- Tangent method difference: MeshForge sums raw Lengyel face derivatives. Vectrix normalized
  and angle-weighted each projected contribution. A non-mirrored skewed UV quad retains the
  1.3.0 shared tangent `(0.37139067, -0.9284767, 0, -1)` until TAN-1.
- Undefined frames retain MeshForge's unit fallbacks. A collinear triangle receives +Y normals
  (Vectrix returned zero). With a +Z normal and constant UVs, MeshForge returns tangent
  `(0, 1, 0, 1)`; Vectrix chose +X.
- Fixed MeshForge 1.3.0 contract regression: uniformly scaled UVs on an XY triangle now
  retain the increasing-U tangent at scale 2⁻³⁶. The cutoff uses the double-precision
  determinant relative to the product of the two axis scales (epsilon 2⁻²⁰).
  Bake 10 invalidates old caches. Of the scene tangent goldens, one Holodeck triangle
  and zero Sponza triangles changed classification. [Phase 9 evidence](https://github.com/ljramones/MeshForge/pull/21)

**Cleanup:**
- Delete SceneGraph `scene-runtime`.
- Remove MeshForge from Collision's demo POM.
- Fix SceneGraph `demo/demo-projection`, or delete it if fixing would mean rewriting it.

**Acceptance:**
- **Terrain and VFX:** suites pass unchanged.
- **Nothing left behind:** no in-scope code references a deleted class.

## Phase 10. D1 and D6 (MeshForge)

**D1:**
- `MeshPipeline.run` and the `Pipelines` presets deep-copy their input once and never modify the
  caller's mesh.
- `runOwned` takes ownership of the input without copying.
- Add `run(mesh, context, ops…)`.
- Weld publishes `weld.vertexRemap`.

**D6:**
- Delete the boolean-flag `realtimeFast` overloads and add a `RealtimeOptions` record with a builder.
- Weld tolerance becomes 1e-6 × max(1, bounding-box diagonal). Report vertex counts before and after
  for Sponza, RevitHouse, the dragon and BrainStem, and bump `BAKE_VERSION`.
- Derive the pipeline identity from the code. Each op exposes `identity()`, and `Pipelines` exposes
  the realtime plan's identity, including its conditional steps. Phase 12's cooker uses it.
- Split `Pipelines` into presets, the fast plan, and profiling.

**D5b:** delete `defaultsLegacy`, `defaultsFast`, `planned` and the unversioned `Builder.build()`, and
fix every caller.

**Acceptance:**
- Every preset leaves its input byte-identical.
- The composed weld and vertex-cache remaps map each original vertex to an output vertex with the same
  attributes.
- A test fails if `realtimeOps` changes without its identity changing.
- Guard values hold.

## Phase 11. D2: one packing path (MeshForge, DynamisGPU)

- One internal kernel serves every entry point.
- **One owned type and one borrowed view:**
  - `PackedMesh` is the single owned packed type. `RuntimeGeometryPayload` is removed.
  - The workspace path returns a borrowed `PackedMeshView`, valid until the next pack into that
    workspace, with `copy()` to make an owned `PackedMesh`.
- **Index arrays:** a null index array means non-indexed. An empty array means indexed with zero
  triangles (UINT16, count 0). Index byte sizes are padded to 4 bytes.
- The kernel packs meshlets on every path.
- DynamisGPU's connector consumes `PackedMesh` and `PackedMeshView` directly. Delete its adapter for
  the old payload type.

**Acceptance:**
- Byte parity across every entry point, for every preset (debug, realtime, realtimeMinimal, octa and
  meshlets), on bunny, Sponza and BrainStem.
- Tests for null vs empty index arrays.
- A test that a view is overwritten by the next pack, while its `copy()` is not.
- Meshlet packing satisfies the Phase 3 invariants, with zero false culls.
- DynamisGPU's upload tests pass on Vulkan and Metal.

## L2. DynamisDebug's bridge moves to Layer 7 (audit B17)

- Move `dynamisdebug-bridge` into WorldEngine as a module, or into its own Layer 7 module.
- Move the opt-in LightEngine telemetry adapter with the bridge. Keep renderer integration opt-in
  while it awaits the rewritten renderer's API bundle.
- DynamisDebug keeps only its Layer 1 contracts, which subsystems report through.

**Acceptance:** DynamisDebug depends on nothing above Layer 1. The bridge's tests pass in its new home.

## L3. `vectrix-gpu` moves into DynamisGPU (audit B18)

- Move the kernels and their tests into `dynamis-gpu-kernels`, alongside the general-purpose
  kernels identified in B20. [Kernel ownership and public API](dynamis-restructure-amendment-2026-12-04.md#b20-move-with-n0-chunk-2)
- Remove `vectrix-gpu` from Vectrix, and update `math-gpu-ownership.md`.

**Acceptance:** Vectrix depends on nothing outside Layer 1. Kernel tests pass on Vulkan and Metal.

## Phase 12. One cooked geometry format (audit B5)

**MeshForge MGI:**
- Add the packed payload (layout, vertex and index bytes, submeshes) and bounds alongside the existing
  meshlets.
- Bump the MGI version.

**DynamisAssetPipeline:**
- `MeshCooker` writes MGI through MeshForge.
- **Incremental cooking:** each asset's stamp combines:
  - the source and its external-file stamps;
  - `BAKE_VERSION`;
  - the D6c pipeline identity;
  - the pack-spec hash.

  An asset is re-cooked only when its stamp changes. Port the `.mfgc` staleness tests here.
- The manifest type becomes `mesh.mgi.v<version>`.

**DynamisContent:**
- An MGI loader through MeshForge returns an owned `PackedMesh`.
- Delete `DmeshBlobLoader`, `DmeshBlob` and the `.dmesh` type.

**Delete:** `.dmesh` (`DmeshWriter` and `DmeshReader`), and the whole `meshforge-runtime` module
(`RuntimeGeometryLoader`, `RuntimeGeometryCacheIO`, the policy class and `.mfgc`).

**DynamisTerrain:** foliage loads cooked MGI produced by the cooker. Tests use a fixture the cooker
produces.

**Acceptance:**
- Cooking then loading is byte-identical to packing directly.
- The incremental cooker skips unchanged assets, and re-cooks when the source, an external `.bin`, the
  pipeline identity or the pack spec changes.
- No in-scope code references `.dmesh`, `.mfgc` or `meshforge-runtime`.

## Phase 13. DynamisGltf (audit N1 and B6, plus D5a)

**New repository `DynamisGltf`** (Layer 2, artifact `dynamis-gltf`, module `org.dynamisengine.gltf`):
- Extract MeshForge's glTF reader with its conformance tests, Khronos fixtures and hostile-input tests:
  - JSON, GLB and external buffers through a `ResourceResolver`;
  - sparse, normalized and quantized accessors;
  - limits and extension checks.
- Expose read-only typed access to accessors, nodes, scenes, skins, animations and materials.
- Load from a `Path`, a `ByteBuffer` or an `InputStream`.

**MeshForge:** builds `MeshData` from DynamisGltf, and its internal glTF reader is deleted. D5a also
gives OBJ, STL, PLY and OFF `ByteBuffer` and `InputStream` loading.

**Animis:** `GltfAnimationLoader` uses DynamisGltf. Delete `GltfAccessorReader` and
`GltfJsonHelper`.

**Release:** DynamisGltf 1.0.0.

**Acceptance:**
- All glTF conformance and hostile-input tests pass through DynamisGltf.
- Loading from a `Path` and from a `ByteBuffer` gives identical results for every format.
- Animis' glTF suite passes.

## Phase 14. Collision and physics (audit B7, B8 and B9's heightfield, plus L4)

**DynamisCollision:**
- Mesh shapes are built from MeshForge `MeshData` (positions and indices), with a deterministic
  triangle BVH.
- Implement real raycasts for triangle meshes, convex hulls and heightfields.
- Delete `PackedMeshCollisionShape` and the `PackedMesh` paths in `MeshCollisionAdapter`.
- Replace `Intersection3D`, `ContactGenerator3D`, `SpatialHash3D` and the private vector types with
  Vectrix's double-precision equivalents, wherever they're equivalent.

**DynamisPhysics:**
- Delete both `MeshForgeExtractors` and `MeshForgeCollisionShapes`. The backends consume Collision
  shapes.
- Add the Jolt heightfield.

**L4:**
- `dynamisterrain-physics` uses Collision's `HeightfieldCollisionShape`.
- Terrain and Audio stop depending on `dynamisphysics-api`. Spatial queries come from Collision, and
  anything specific to physics moves up into Physics or WorldEngine.
- Move Collision's demo to the proving games, or delete it.

**Acceptance:**
- **Ray accuracy:** for 10,000 random rays against the bunny and the dragon, BVH raycasts match brute
  force on hit distance (within 1e-6 relative) and on the hit triangle's normal.
- **Determinism:** BVH builds are deterministic.
- **Heightfields:** raycasts match a reference implementation.
- **No crash:** a shape built from `MeshData` passes through both physics backends without
  `ClassCastException`.
- **Layering:** Terrain and Audio no longer depend on Physics.
- Report rays per second.

## Phase 15. Vectrix adoption (audit B9–B12)

- **Terrain:** `CatmullRom3f` and `PackedNorm.packSnorm16`.
- **Sky:** bake the transmittance and multiple-scattering lookup tables with Vectrix `Atmosphere`.
- **VFX:** use Vectrix matrix and vector types, and derive the camera position from the inverse view
  matrix.
- **Animis:**
  - Replace its local math with Vectrix `TwoBoneIkf`, `Fabrikf`, `PoseKernelsf`, `SkinningKernels`
    and `QuatCompression`.
  - Delete the `float[]` helpers and the private `Vec3`/`Quat` types.

**Acceptance:**
- Every suite passes.
- Animis and Sky outputs are compared before and after with golden captures. Report every difference
  and its cause.

## Phase 16. Quality, docs, BOM, enforcement and releases

- **D10:**
  - Real Javadoc on every exported API; delete the placeholder stubs.
  - Checkstyle reporting.
  - SpotBugs failing on high priority.
  - JaCoCo reports.
  - Move result logs and finished plans to `docs/history/`.
- **BOM (N3):** `dynamis-bom` in `dynamis-parent`.
  - It pins every library version and its bundle URL and SHA-256.
  - One shared CI script installs the bundles the BOM lists.
  - Every in-scope repository imports the BOM.
- **L5:** a layering check in `dynamis-parent`, using a layer map plus an enforcer rule or script. Any
  dependency on a higher layer fails the build. Every in-scope repository passes it in CI.
- **Docs:** update the architecture docs for every move above.
- **Releases:**
  - Prepare drafts for all changed libraries and the first `dynamis-bom`, including MeshForge 2.0.0
    with its upgrade notes, DynamisGPU 2.0.0, and NNJava's first release on it.
  - Verify the BOM-pinned versions and SHA-256s together and stop before publishing the set.
    [Dynamis 1.0 platform release](dynamis-restructure-amendment-2026-12-04.md#coordinated-platform-release-phase-16-chunk-4)

**Acceptance:**
- Zero layering violations in scope.
- Every repository builds in a fresh Maven repository from BOM bundles alone.
- Guard values and the meshoptimizer comparisons hold.

## Not in this work order

- DynamisTexture (N2): a separate commission, timed with the LightEngine rewrite.
- Networking (N5): not for now.
- Roadmap Milestones A–F: start after Chunk 4.
