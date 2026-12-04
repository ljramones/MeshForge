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

This work order covers three related streams.

- **Part 2R** finishes MeshForge's API and moves facilities to the module that owns them (audit B1–B15).
- **The layering stream (L1–L5)** removes the 36 dependencies on higher layers and enforces the rule
  (audit B16–B19).
- **The DynamisGPU review (G0–G3)** covers repository cleanup, GPU correctness and the structure of the
  compute runtime. Finding numbers refer to the [DynamisGPU library review][gpu-review].

[gpu-review]: https://github.com/ljramones/DynamicGPU/blob/dfe59763a50d0e7a47521feaebd7b2576816c02f/docs/library-review-2026-12-04.md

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
     public download verifies. **Exception: MeshForge 2.0.0 stops for review before publication.**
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
9. **Local folders.** The owner removed the registered DynamisGPU worktrees and handles the separate `DynamisGPU-step5-runs` and `DynamisGPU-step6-runs` folders.
   Preserve other files outside repositories and all uncommitted work in Animis and Terrain.

## Execution order

| Chunk | Steps, in order | Review stop |
|---|---|---|
| 1 | D0 docs → L1 subsystem contract → G0 repository cleanup → G1 GPU correctness → Phase 9 deletions → Phase 10 D1 and D6 → Phase 11 D2 | After Phase 11 |
| 2 | L2 debug bridge → L3 `vectrix-gpu` → GPU meshlet culling and G2 findings 6–14 → Phase 12 one cooked format → Phase 13 DynamisGltf | After Phase 13 |
| 3 | Phase 14 collision and physics (includes L4) → Phase 15 Vectrix adoption, with G3 GPU structure in this chunk | After Phase 15 and G3 |
| 4 | Phase 16 quality, docs, BOM, layering enforcement (L5) and releases | Before MeshForge 2.0.0 is published |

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

## G0. Finish outstanding work on main

Run after L1 and before G1. Record archive tags, branch and worktree state, Dependabot PR
dispositions, and the paths of uncommitted files in Animis and Terrain in the chunk report.

- Merge the DynamisGPU [library review PR](https://github.com/ljramones/DynamicGPU/pull/11).
- For each of the ten local experiment branches, push its tip as `archive/<branch>`. Verify the
  remote tag points to that tip before deleting the branch.
- Delete every non-default DynamisGPU remote branch after confirming it is merged into `main`. For
  release branches, also verify the matching `v*` tag. Keep the default `main` branch.
- The owner has removed the worktrees, including `DynamisGPU-meshforge-upload` and
  `DynamisGPU-step6-wt`, and returned the checkout to `main`. This step is complete.
- Publish the GitHub release `evidence-1.15` with one archive of the entire committed
  `docs/evidence/` tree and its `SHA256SUMS`. Verify the downloaded archive against the manifest
  and Git tree before removing the tracked directory from `main`. Use an ordinary commit to
  preserve history.
- In the same G0 evidence PR, move `docs/benchmarks-1.15-step*.md` to `docs/history/` and point
  their evidence references to the corresponding paths in the archive. Update evidence references
  in `CLAUDE.md` and `AGENTS.md`. Move the Loom ML research to NNJava where it belongs, keeping
  historical research evidence in the archive. Link the destination in the PR.
- Rebase each Dependabot PR in AssetPipeline, Content, Audio, VFX, AI, Expression and Physics on
  its repository's current `main`. Merge when CI passes and close otherwise. LightEngine is outside
  this sweep.
- In FastNoiseLite, push an archive tag for `copilot/create-java-project-with-maven` and verify its
  tip before deleting the branch. Delete MeshForge's local `review/meshforge-2026-12-03` branch.
  Its review documents are already on `main`.

## G1. DynamisGPU correctness

Run after G0 and before Phase 9. For each of findings 1–5 in the [library review][gpu-review],
record the failing test before the fix and the passing result afterward.

| Finding | Change and acceptance evidence |
|---|---|
| 1. Buffer identity | Add storage-identity and overlap queries to `GpuBuffer`. Fix Norms, Rope and CrossEntropy. For each, allocate two buffers from the same descriptor and verify distinct storage and correct results. Cover overlapping slices of one allocation. |
| 2. Transfer queues | First enable `VK_LAYER_KHRONOS_validation` with synchronization validation in both lavapipe and MoltenVK CI, and `MTL_SHADER_VALIDATION` in Metal CI. A validation error must fail the job. Then fix the transfer-only path so it never records `vkCmdResetQueryPool` there and uses access masks compatible with its pipeline stages. |
| 3. Ray tracing | Move per-instance TLAS data and per-region BLAS data off the LWJGL `MemoryStack`. Exercise 10,000 instances and 5,000 regions. |
| 4. Upload lifetime | After a fence timeout, retain staging memory and command buffers until GPU completion. Make lease release thread-safe and gate reuse on completion of the GPU work using the buffer. Closing the executor must preserve outstanding leased buffers. |
| 5. Replay bounds | Check replayed parameters and dispatch group counts against each kernel's bounds. Add the missing group guard to `gemm_q4k_fused_up_gate`. Report when values are clamped. |

## Phase 9. Deletions and relocations (audit B1–B4, B15)

**MeshForge:**
- Delete:
  - `ops/cull` and `ops/cull/gpu`;
  - `ops/compress/gpu`;
  - `ops/{lod,streaming,raytrace,tessellation}`, with their `gpu` subpackages and the MGI chunks
    that store them.
- Keep `MeshletCullBounds` and its `rejectsCamera` test.

**DynamisGPU:**
- Build meshlet visibility planes with Vectrix `FrustumPlanes`.
- Delete `MeshletVisibilityFrustum` if Vectrix's plane type covers it.

**DynamisTerrain and DynamisVFX:** use Vectrix `FrustumPlanes` and `FrustumIntersection` in place of
`core/lod/Frustum` and the raw `float[24]` planes.

**Vectrix:**
- Delete `render/gpu/MeshletCones`.
- Delete `MeshMath.vertexNormals` and `vertexTangents`. Keep the per-triangle primitives.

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

- Move the kernels and their tests into a `dynamis-gpu-math` module.
- Remove `vectrix-gpu` from Vectrix, and update `math-gpu-ownership.md`.

**Acceptance:** Vectrix depends on nothing outside Layer 1. Kernel tests pass on Vulkan and Metal.

## Chunk 2 after L3. GPU meshlet culling

Implement meshlet culling as a compute kernel in `dynamis-gpu-math` and dispatch it through the
compute runtime. G3 retires the legacy CPU meshlet capabilities.

**Acceptance.** Compare the GPU results for 10,000 random boxes with a CPU reference using Vectrix
`FrustumIntersection`, on both Vulkan (lavapipe) and native Metal. Moving a camera over the
dragon's meshlets must produce zero false culls.

## G2. Remaining DynamisGPU correctness findings

In Chunk 2, fix findings 6–14 in the [library review][gpu-review]. Keep the review's numbering
when reporting regression coverage for each item.

| Findings | Coverage |
|---|---|
| 6–9 | Long grouped-query decode, paged KV copy-on-write, reproducible fused attention and cross-device Softmax NaN behavior |
| 10–12 | Metal fill and floating-point contraction, Metal fence-listener and batch lifetimes, and recovery after a failed feature probe |
| 13–14 | Vulkan capability and bindless feature checks, double frees, bindless generations, error-path resource cleanup and interop barriers |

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

## G3. DynamisGPU structure

In Chunk 3, consolidate Vulkan support around the compute runtime's driver SPI.

- Remove the legacy Vulkan copies of LightEngine's `buffer/*`, skinned and morph uniforms, and
  descriptor resources. Remove swapchain and frame-sync code from the headless module.
- Fold uploads into the compute runtime's driver SPI and delete the CPU meshlet capabilities.
- Implement or delete the public stubs `VulkanComputeCullingDispatch`,
  `VulkanFrameUniformCoordinator` and `OPTIMIZED_DEFERRED`. Remove Vulkan types and the second
  `GpuBuffer` from the API module.
- Replace adapter-name and model-shape checks with device profiles keyed on measured capabilities.
  Use the measured M4 Max values for one profile.
- Remove Sonatype deployment from `deploy.sh` and installation from `build.sh`. Move probes into
  `dynamis-gpu-bench` and rename its `org.dynamisengine.meshforge.demo` package. Use explicit
  test skips for unavailable features so early returns no longer count as passes.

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
  - Publish every changed library yourself after verifying it.
  - Prepare **MeshForge 2.0.0** with its upgrade notes, and **stop before publishing**.

**Acceptance:**
- Zero layering violations in scope.
- Every repository builds in a fresh Maven repository from BOM bundles alone.
- Guard values and the meshoptimizer comparisons hold.

## Not in this work order

- DynamisTexture (N2): a separate commission, timed with the LightEngine rewrite.
- Networking (N5): not for now.
- Roadmap Milestones A–F: start after Chunk 4.
