# Dynamis boundary audit: geometry, culling, assets and math

Status: Approved by the owner on 2026-12-04: the recommended defaults, and no networking for now.
Executed by [the restructure work order](dynamis-restructure-work-order.md), which replaces Part 2 of
[the 1.3 work order](meshforge-1.3-release-and-api-work-order.md).

| | |
|---|---|
| Scope | MeshForge and its neighbours: Vectrix, DynamisGPU, DynamisCollision, DynamisPhysics, Animis, DynamisTerrain, DynamisSky, DynamisVFX, DynamisSceneGraph, DynamisContent and DynamisAssetPipeline. DynamisLightEngine and DynamisGames are excluded. |
| Yardstick | `docs/architecture/subsystem-authority.md`, `asset-pipeline.md`, `graphics-architecture.md` and `math-gpu-ownership.md` in the Dynamis root |
| Rules | Nothing outside these repositories depends on them, so there are no deprecation cycles or shims. A move updates every consumer in the same pass. |
| Method | Read-only surveys of each repository's production code at `origin/main`, plus compile checks. Each finding below was confirmed against the source. |

## Goal

Each module should be one complete function: easy to integrate, easy to understand, complete for
its job, and fast. A facility in the wrong module, or a second copy of one, gets moved or deleted.
Finding these is the normal result of exploring, not a failing.

## Summary

- **Three subjects are spread across too many places:**
  - frustum culling, in six;
  - packed-mesh files, in three formats;
  - GPU payload classes, in two copies.
- **Several repositories reimplement Vectrix math:** Collision, Animis, Terrain, Sky and VFX.
- **Vectrix holds two mesh-level features its charter excludes:** vertex normals and tangents over
  index buffers, and meshlet cones.
- **MeshForge holds things it doesn't own:** culling, GPU upload preparation, and runtime cooking
  with a cache.
- **Collision has functional gaps behind the duplication:**
  - triangle-mesh, convex-hull and heightfield raycasts always return nothing;
  - a packed-mesh shape crashes both physics backends.
- **The downward-only layering rule isn't enforced, and 36 dependencies break it.** The main cause is
  that subsystems plug into WorldEngine through a contract defined in Layer 7, instead of the
  subsystem-lifecycle contract DynamisCore already owns.
- **Five things have no owner:**
  - a shared glTF reader;
  - texture processing;
  - a version BOM;
  - world streaming;
  - networking, if wanted.

## Findings

Evidence paths are relative to `/Users/larrymitchell/Dynamis`. Short names: MF is MeshForge, VX is
Vectrix, GPU is DynamisGPU.

### B1. Frustum culling exists in six places

- **Where it is now:**
  - MF `ops/cull/ViewFrustum` and `MeshletFrustumCuller`, plus `ops/cull/gpu`.
  - GPU `api/gpu/MeshletVisibilityFrustum`. Its planes are never built from a matrix, and
    `VulkanMeshletVisibilityCapability.isVisible` tests each box on the CPU before uploading flags.
  - Terrain `core/lod/Frustum`, `FoliageCullPass.sphereInFrustum` and the `float[24]` planes in
    `CdlodSelectionPass`.
  - VFX passes `float[24]` planes to a GLSL sphere test.
  - SceneGraph already does it correctly: `FrustumSphereCuller` calls Vectrix `testSphere`.
- **Owners:**
  - Vectrix owns frustum math: `geometry/FrustumPlanes`, `FrustumIntersection`, `CullingKernels`, and
    `vectrix-gpu`'s `GpuCullingKernels`.
  - SceneGraph owns CPU culling of scene objects.
  - DynamisGPU owns dispatching the culling kernels.
- **Move:**
  - Delete MF `ops/cull` and `ops/cull/gpu`. MF keeps the meshlet data and the test that belongs to it,
    `MeshletCullBounds.rejectsCamera`.
  - DynamisGPU builds planes with Vectrix `FrustumPlanes` and culls on the GPU instead of the CPU.
  - Terrain and VFX use Vectrix planes.
- **Replaces D7.**

### B2. Meshlet cones exist in three places

- **Where:**
  - MF `ops/optimize/MeshletGeometry` and `core/bounds/MeshletCullBounds`.
  - VX `vectrix-render/.../gpu/MeshletCones` (`normalCone`, `isBackfacing`, quantization).
  - DynamisCollision's raycast, which used the opposite comparison until Phase 8.
- **Owner:** MeshForge owns meshlet clustering.
- **Move:** delete Vectrix `MeshletCones`. If quantized cones are needed, MeshForge adds them next to
  `MeshletCullBounds`.

### B3. Mesh-level normals and tangents in Vectrix

- **Where:** VX `geometry/MeshMath.vertexNormals` and `vertexTangents`, which work on position and
  index arrays.
- **Owner:** MeshForge. Vectrix's charter excludes "mesh topology".
- **Move:** delete both from Vectrix. Keep the per-triangle primitives, such as
  `GeometryUtils.tangent`, which MeshForge can call.

### B4. GPU payload and upload classes exist in two copies

- **Where:**
  - MF `ops/{cull,lod,streaming,raytrace,tessellation}/gpu`: `Gpu*Payload` and `*UploadPrep`.
  - MF `ops/compress/gpu`: `RuntimePayloadCompression`, `RuntimePayloadCompressionMode` and
    `CompressedRuntimePayload`.
  - MF `meshforge-runtime`: `GpuGeometryUploadPlan` and `MeshForgeGpuBridge.buildUploadPlan`.
  - GPU `api/resource` and `api/upload` hold classes with the same names and the same int32 layouts.
- **Owner:** DynamisGPU owns GPU resources, staging and submission. MeshForge's charter ends at
  "GPU-ready packing".
- **Move:**
  - Delete all the MF copies. DynamisGPU's `dynamis-gpu-meshforge` connector builds its payloads from
    MeshForge data.
  - Also delete MF's unused metadata scaffolding (`ops/lod`, `ops/streaming`, `ops/raytrace`,
    `ops/tessellation`) and its MGI chunks. Real LOD data returns with roadmap SIMP-3.
  - Nothing outside MF uses any of it.
- **Replaces D8.**

### B5. Three packed-mesh formats and two cooking pipelines

- **Where:**
  - **`.dmesh`:** AssetPipeline `MeshCooker` runs MF's realtime pipeline, packs the result and writes
    `.dmesh` through `DmeshWriter`.
    - The file has no bounds and no meshlets.
    - It is re-cooked every time, and its SHA-256 is computed but never written.
    - DynamisContent's `DmeshBlobLoader` parses the same header again and never decodes the payload.
  - **`.mfgc`:** MF `RuntimeGeometryLoader` loads source files at runtime, runs the same pipeline, and
    caches `.mfgc` files next to the sources.
  - **MGI:** MF `meshforge-mgi` stores meshlets and a CRC per chunk.
- **Owners:**
  - `asset-pipeline.md` says "the runtime never re-processes source assets."
  - AssetPipeline owns cooking and deciding when a re-cook is needed.
  - Content owns runtime loading, caching and hot reload.
  - MeshForge owns the geometry encoding.
- **Move:**
  - Make **MGI the one cooked geometry format.** It gains the packed payload and bounds, alongside the
    meshlets it already has.
  - AssetPipeline cooks to MGI through MeshForge. The staleness logic from `.mfgc` moves into
    AssetPipeline: source and dependency stamps, `BAKE_VERSION` and pipeline identity, which together
    decide whether to re-cook.
  - Content loads MGI through MeshForge's reader.
  - Retire `.dmesh`, `.mfgc`, `RuntimeGeometryLoader` and the `meshforge-runtime` module.
  - Terrain's foliage path loads cooked MGI.
  - Cooking on demand during development, if wanted, belongs in AssetPipeline, called by Content.
- **Replaces D2d and D2e.**

### B6. glTF is parsed in two places

- **Where:**
  - MF `meshforge-loader`: hardened and conformance-tested, with sparse and quantized accessors,
    external buffers and limits.
  - Animis `GltfAnimationLoader`, `GltfAccessorReader` and `GltfJsonHelper`: its own GLB and accessor
    reading, using MF's `MiniJson`.
- **Owner:** none yet. glTF is not only meshes. Animation, materials and scenes need it too.
- **Move:** extract MF's reader into a shared glTF library (N1). MeshForge reads meshes from it,
  Animis reads clips and skins, and AssetPipeline reads materials and scenes.

### B7. DynamisCollision

- **Math that duplicates Vectrix:**
  - `Intersection3D` vs VX `Intersectionf`/`Intersectiond` and `RayAabIntersection`.
  - `ContactGenerator3D` vs `Contactsf` and `ClosestPointsf`.
  - `SpatialHash3D` vs `hash/SpatialHash`.
  - `Aabb`, `BoundingSphere` and `Ray3D` records.
  - Private `Vec3` types in `Gjk3D`.
- **Functional gaps:**
  - `TriangleMeshCollisionShape`, `ConvexHullCollisionShape` and `HeightfieldCollisionShape` all
    implement `raycast` as `return Optional.empty();`.
  - There is no triangle BVH.
  - `PackedMeshCollisionShape` reports `TRIANGLE_MESH`, but the ODE4J and Jolt adapters cast that type
    to `TriangleMeshCollisionShape`. Passing a packed-mesh shape to physics throws
    `ClassCastException`.
- **Coupling:** collision shapes are built from GPU-packed meshes and meshlet culling cones.
- **Move:**
  - Collision uses Vectrix's double-precision primitives and keeps the collision algorithms.
  - Mesh shapes take positions and indices from MeshForge's `MeshData`, not packed GPU buffers, and
    Collision builds its own triangle BVH.
  - Implement real raycasts for mesh, hull and heightfield shapes.
  - Delete `PackedMeshCollisionShape`.

### B8. DynamisPhysics

- **Where:**
  - `ode4j/meshforge/MeshForgeExtractors` and `jolt/meshforge/MeshForgeExtractors` are identical except
    for the package line. Both decode GPU-packed `PackedMesh` data into triangles.
  - The Jolt adapter has no `HEIGHTFIELD` case and throws.
- **Owner:** Collision owns mesh collision shapes. Physics owns dynamics.
- **Move:**
  - Delete both extractors. The backends consume Collision's shapes, which are built once from
    `MeshData` (B7).
  - Add the Jolt heightfield.

### B9. DynamisTerrain

- **Where:**
  - Its own `Frustum` (B1).
  - `SplineSampler.catmullRom` vs VX `curve/vec3/CatmullRom3f`.
  - Hand-written RG16 SNORM normal packing vs VX `gpu/PackedNorm.packSnorm16`.
  - `dynamisterrain-physics` builds its own heightfield shape. Its `module-info` requires Collision but
    never uses it.
- **Fine as it is:**
  - Heightmap Sobel normals and CDLOD patch generation are terrain's own.
  - The API `Vector3f` DTO was a deliberate choice (integration plan W5).
- **Move:** use Vectrix for the curve, packing and frustum. `dynamisterrain-physics` uses Collision's
  `HeightfieldCollisionShape`.

### B10. DynamisSky

- **Where:** `TransmittanceLutBaker` and `MultiScatteringLutBaker` are scaffolds that write one centre
  pixel from `exp(-0.12·density)`.
- **Owner:** Vectrix's `atmosphere` package already computes both lookup tables.
- **Move:** bake with Vectrix. Sky keeps its passes and its environmental state.

### B11. DynamisVFX

- **Where:**
  - Matrices and frustum planes are raw `float[]`.
  - `extractCameraPos` is a placeholder.
- **Move:** use Vectrix types. Culling follows B1.

### B12. Animis

- **Where:**
  - `float[]` quaternion and matrix helpers across `animis-runtime`.
  - Private `Vec3` and `Quat` types in `TwoBoneIkSolver` and `FabrikSolver`.
  - Its own IK, blending and skinning math, and its own smallest-three rotation compression.
- **Owner:** Vectrix owns the math kernels:
  - `ik/TwoBoneIkf` and `Fabrikf`;
  - `animation/PoseKernelsf`;
  - `soa/SkinningKernels`;
  - `gpu/QuatCompression`.

  Animis owns clips, blending policy, IK setup and skinning output.
- **Move:** Animis calls the Vectrix kernels. glTF reading follows B6.

### B13. Version skew

Until Phase 8, MeshForge, Animis, Collision, SceneGraph, Audio, Sky, Terrain, VFX, Physics and
SpatialInput pinned Vectrix 2.0.0, while DynamisGPU pinned 4.0.0. Consumers also pinned MeshForge at
1.1.0 or 1.2.0. Phase 8 fixes the current case. N3 prevents it from recurring.

### B14. Documentation gaps

- The authority registry leaves out DynamisSpatialInput.
- `asset-pipeline.md` assigns texture processing and material baking to AssetPipeline, but that code
  lives in LightEngine's backends.
- After the moves above, update the registry and the graphics and asset docs.

### B15. Empty modules, unused dependencies and leftovers

- SceneGraph `scene-runtime` contains only a `module-info`.
- DynamisCollision's `demo` declares MeshForge but never imports it.
- DynamisGPU's bench uses the package `org.dynamisengine.meshforge.demo`, which collides with
  MeshForge's demo.
- SceneGraph `demo/demo-projection` doesn't compile: it imports DynamisSession packages that no longer
  exist.
- The `DynamisGPU-step5-runs`, `-step6-runs`, `-step6-wt` and `-meshforge-upload` folders in Layer 2
  are run output and worktrees, not modules.
- **Move:** delete or rename each, and fix or delete the demo.

### Layering: 36 upward dependencies (added during Phase 8)

The architecture says dependencies flow strictly downward and that "Maven enforces" it. Nothing
enforces it. Scanning every POM outside LightEngine finds 36 dependencies on a higher layer. They
fall into four groups:

**B16. Subsystems plug into WorldEngine through a contract defined at the top.**
- `dynamis-audio-world-adapter` (Layer 4), `input-runtime` and `input-window-adapter` (Layer 6), and
  `window-glfw` (Layer 6) all depend on WorldEngine's `world-api` and `world-runtime` (Layer 7).
- What they use: `WorldSubsystem`, `WorldContext`, `SubsystemHealth`, `WorldTelemetrySnapshot` and the
  `DynamisInit`, `DynamisTick` and `DynamisShutdown` exceptions.
- DynamisCore already owns "subsystem lifecycle", with `lifecycle/DynamisSubsystem` and `TickContext`.
- **Move:**
  - Merge the plug-in contract into DynamisCore. WorldEngine keeps only the orchestration runtime.
  - Adapters depend on Core, and WorldEngine depends downward on them.
  - This removes 8 of the 36, and it's why Phase 8 needed five extra releases (ECS, Content,
    SceneGraph, Session and WorldEngine) just to build Audio.

**B17. DynamisDebug's bridge (Layer 1) depends on 19 artifacts in Layers 2–7.**
- `dynamisdebug-bridge` pulls in Animis, Collision, DynamisGPU, Content, ECS, SceneGraph, Audio, Sky,
  Terrain, VFX, AI, Physics, Scripting, Input, Localization, UI, Window, WorldEngine and LightEngine.
- **Move:** DynamisDebug keeps its contracts in Layer 1, and subsystems report through them. The
  bridge that wires every subsystem into debug is integration code, so it moves up to Layer 7, into
  WorldEngine or its own module there.
- This removes 19.

**B18. `vectrix-gpu` (Layer 1) depends on DynamisGPU (Layer 2).**
- Its GPU math kernels need the GPU runtime.
- **Move:** into DynamisGPU (for example, a `dynamis-gpu-math` module) or a separate Layer 2 module.
  Update `math-gpu-ownership.md` to match.
- This removes 3.

**B19. Lower layers use Physics' API (Layer 5).**
- Terrain's `dynamisterrain-physics` (Layer 4), Audio's simulation and test modules (Layer 4,
  `provided` and `test` scope), and Collision's demo (Layer 2) all depend on it.
- **Move:**
  - Shapes and spatial queries come from DynamisCollision (Layer 2), as B7 and B9 already require.
  - Wiring that is specific to physics moves up into Physics or WorldEngine.
  - Collision's demo moves to the proving games.
- This removes 6.

**Enforcement.** Add a layering check to `dynamis-parent`, such as an enforcer rule or a CI script
like MeshForge's guardrails. It fails the build on any dependency on a higher layer, so the rule in
the architecture docs becomes real.

### B20. ML kernels belong to NNJava

NNJava owns ML kernels and calls DynamisGPU’s public compute API and kernel kit. DynamisGPU owns
device execution, memory, staging, and general GPU kernels. Amendment 1 records the evidence and
the approved split. [Finding B20 and decision A10](dynamis-restructure-amendment-2026-12-04.md#b20-dynamisgpus-ml-kernels-belong-to-nnjava)

## Module verdicts

**Keep, with a trimmed scope:**
- **MeshForge:** mesh data, processing, meshlets, loaders, packing, and the MGI encoding. It loses
  culling, GPU payloads, compression and runtime caching.
- **Vectrix:** all math, including frustum and culling kernels. It loses mesh-level normals and
  tangents, and meshlet cones.
- **DynamisGPU:** GPU payloads, upload and culling dispatch.
- **DynamisCollision:** all collision shapes, now built from `MeshData`, with a triangle BVH and real
  raycasts.

**Keep unchanged in role:** the other components on the subsystem-authority registry (the docs
already list them). DynamisLightEngine is being rewritten separately. DynamisSpatialInput stays,
added to the registry.

**Retire:**
- `meshforge-runtime`. Its payload type merges into MeshForge's `pack`, its cache into AssetPipeline,
  its loading into Content, and its upload plan into DynamisGPU.
- The `.dmesh` and `.mfgc` formats.
- SceneGraph `scene-runtime`.
- Physics' duplicate extractors.
- Terrain's own heightfield shape.

**Create:**

| ID | Module | Function | Why now |
|---|---|---|---|
| N1 | **DynamisGltf** (Layer 2) | glTF 2.0 and GLB documents, buffers and accessors (sparse, quantized, and later meshoptimizer- and Draco-compressed), limits and conformance fixtures. Extracted from MeshForge's reader. | Meshes, animation, materials and scenes all need it, and two copies already exist. |
| N2 | **DynamisTexture** (Layer 2) | Image decoding (PNG, JPEG, HDR, EXR), mipmaps, BC1–7 and ASTC encoding, KTX2, normal-map handling, and later virtual-texture tiles. The texture counterpart of MeshForge. | Texture processing currently exists only inside LightEngine's backends, which are being rewritten. |
| N3 | **dynamis-bom** (in `dynamis-parent`) | One bill of materials that pins mutually compatible versions of every Dynamis library. | Version skew (B13) recurs without one. |
| N4 | **World streaming** (assign an owner) | Which world cells and assets are resident, given the camera and memory budgets. GPU residency stays with DynamisGPU. | Roadmap Milestone D and open worlds need it. Recommended owner: DynamisContent, for asset residency, with a scene-cell layer in SceneGraph. A new module if that grows too large. |
| N5 | **Networking** (owner's call) | Replication and prediction on top of the existing determinism and replay contracts. | No repository has any. Create it only if multiplayer is a goal. |

## Revised Part 2 ("Part 2R")

The owner subsequently replaced this execution sequence. [Current phase order and review stops](dynamis-restructure-amendment-2026-12-04.md#execution-order-replaces-the-table-in-the-work-order)

This replaces Phases 9–15 of the 1.3 work order. One PR per phase per repository. Every consumer is
fixed in the same pass. The release follows the last phase.

| Phase | Work | Repositories |
|---|---|---|
| 9 | **Deletions:** B4 (MF GPU payloads, compression, scaffolding); B1 (MF `ops/cull`, DynamisGPU planes from Vectrix with GPU culling, Terrain and VFX on Vectrix planes); B2 and B3 (Vectrix `MeshletCones` and mesh-level `MeshMath`); B15 cleanup | MF, DynamisGPU, Vectrix, Terrain, VFX, SceneGraph |
| 10 | **D1:** pipelines don't modify the caller's mesh and publish their remaps. **D6:** options objects, a size-relative weld tolerance, and a pipeline identity derived from the actual steps (AssetPipeline uses it in Phase 12) | MF |
| 11 | **D2:** one packing kernel and one packed type (`PackedMesh`) with an explicit borrowed view; the empty-index rule; meshlets in the same kernel; the DynamisGPU connector consumes `PackedMesh` | MF, DynamisGPU |
| 12 | **B5:** MGI becomes the one cooked format; AssetPipeline cooks incrementally; Content loads MGI; retire `.dmesh`, `.mfgc` and `meshforge-runtime`; Terrain foliage uses cooked MGI | MF, AssetPipeline, Content, Terrain |
| 13 | **N1 and B6:** extract DynamisGltf. MeshForge and Animis use it. D5a (loading from a buffer or stream) lives here | new DynamisGltf, MF, Animis |
| 14 | **B7 and B8:** Collision mesh shapes from `MeshData`, a triangle BVH and real raycasts; physics backends consume Collision shapes; Jolt heightfield; `ClassCastException` fixed; Terrain physics uses Collision's heightfield | Collision, Physics, Terrain |
| 15 | **B9–B12:** the Vectrix adoption sweep across Terrain, Sky, VFX and Animis | Terrain, Sky, VFX, Animis |
| 16 | **D10:** Javadoc, Checkstyle, SpotBugs, JaCoCo and the docs cleanup; registry and architecture docs updated (B14); release MeshForge 2.0.0 and the other changed libraries; N3 BOM | all changed repositories |

**Layering work (B16–B19) runs as its own engine-level work order, in parallel with Phases 9–15.**
It touches different repositories: Core, WorldEngine, Audio, Input, Window, Debug, Vectrix and
Terrain. It ends with the layering check turned on in `dynamis-parent`.

N2 (DynamisTexture) gets its own roadmap and work order, timed with the LightEngine rewrite. N4 needs
a one-line owner decision before roadmap Milestone D. N5 waits for the owner.

**Roadmap changes (`meshforge-aaa-roadmap.md`):**
- **Streaming (STRM):** MeshForge encodes pages, AssetPipeline cooks them, Content memory-maps and
  streams them, and DynamisGPU uploads and decodes them.
- **ANIM-3:** uses Vectrix `BoundingVolumes` (Welzl spheres) rather than a new MeshForge
  implementation.
- **ING-1:** moves into DynamisGltf.

## Decisions for the owner

| ID | Decision | Recommended | Owner |
|---|---|---|---|
| A1 | Adopt B1–B15 as listed | Yes | OK |
| A2 | MGI as the one cooked geometry format; retire `.dmesh`, `.mfgc` and `meshforge-runtime` | Yes | OK |
| A3 | Create DynamisGltf (N1) | Yes | OK |
| A4 | Create DynamisTexture (N2), with its work order timed to the LightEngine rewrite | Yes | OK |
| A5 | Add a `dynamis-bom` to `dynamis-parent` (N3) | Yes | OK |
| A6 | World-streaming owner (N4) | DynamisContent for asset residency, with a scene-cell layer in SceneGraph | OK |
| A7 | Networking (N5) | Owner's call: needed only for multiplayer | Not now |
| A8 | Part 2R replaces Phases 9–15 | Yes | OK |
| A9 | Fix the 36 upward dependencies (B16–B19) in a parallel engine-level work order, and enforce layering in `dynamis-parent` | Yes | OK |
| A10 | Move ML kernels to NNJava and use DynamisGPU’s public execution API (B20). [Amendment 1](dynamis-restructure-amendment-2026-12-04.md) | Yes | Approved |
