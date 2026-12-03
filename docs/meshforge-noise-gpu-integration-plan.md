# Integration plan: MeshForge, FastNoiseLite Nouveau and DynamisGPU

Status: Proposed
Last updated: 2026-12-03

Scope:
- Layer 2: MeshForge, fastnoiselitenouveau and DynamisGPU.
- Layer 4 clients: DynamisTerrain, DynamisSky and DynamisVFX.

This plan is for the agent that implements the work items in section 6 and for the reviewer who
checks that work. Each work item lists acceptance checks. The review will be against those checks
and the rules in section 4. Paths are relative to the Dynamis monorepo root unless they start with
a module name.

## 1. Summary

Treat the three libraries as siblings, not a chain:

- **fastnoiselitenouveau** generates noise on the CPU. It never depends on any Dynamis artifact.
- **MeshForge** builds, processes and packs meshes on the CPU. It never depends on DynamisGPU or
  on fastnoiselitenouveau.
- **DynamisGPU** runs work on the GPU. It holds one thin adapter module for each sibling:
  `dynamis-gpu-noise` and `dynamis-gpu-meshforge`.
- **DynamisTerrain, DynamisSky and DynamisVFX** decide what a noise field means and combine the
  pieces.

Only data crosses between the libraries: float grids from noise, and runtime payloads from
MeshForge.

Both adapters are on DynamisGPU main as of [PR #4](https://github.com/ljramones/DynamicGPU/pull/4). The largest gaps are in DynamisTerrain: its MeshForge module does not call MeshForge, and
it has no real GPU backend in the tree.

## 2. Current state (verified 2026-12-03)

### fastnoiselitenouveau
- Module `com.cognitivedynamics.noisegen` requires only `jdk.incubator.vector`, as `requires
  static`. It has no Dynamis dependency.
- CPU grid fills take double-precision start and step values. See
  `FastNoiseLite.fillGrid2D(int seed, float[] dest, int offset, int width, int height, double
  startX, double startY, double stepX, double stepY)`.
- The package `com.cognitivedynamics.noisegen.shaders` exposes the noise as shader source. The GPU
  port in DynamisGPU uses it.
- `NoiseSeeds.derive(long seed, long key...)` derives sub-seeds from a world seed.

### MeshForge
- No module depends on DynamisGPU or fastnoiselitenouveau in the default build.
- `meshforge-runtime` requires only `org.dynamisengine.meshforge` and
  `org.dynamisengine.meshforge.loader`. It produces backend-neutral data:
  `RuntimeGeometryPayload`, `GpuGeometryUploadPlan` and the `.mfgc` cache. Despite its name, it
  does not depend on DynamisGPU.
- `meshforge-demo` depends on `dynamis-gpu-bench` only inside the `dynamisgpu-demos` profile.
- `scripts/ci_guardrails.sh` checks production imports and the default Maven dependency tree.
- The loader, packer and cache changes landed in MeshForge PR #1.

### DynamisGPU
- Remote `main` includes `dynamis-gpu-noise`, `dynamis-gpu-meshforge`, and the native Metal and Vulkan upload executors.
  The original connector is based on MeshForge 1.1.0. W3 updates it for the MeshForge 1.2.0 runtime module.
  See [the integration guide](runtime-geometry-flow.md).
- **GPU noise does not match the CPU exactly.** `GpuNoise.contract()` bounds GPU output against
  `GpuNoiseReference` with an FP32 error formula. The bound is not bit equality. The contract
  also states that, compared with the CPU facade's double pipeline, the difference includes
  "float coordinate rounding times the field's slope".
- `GpuWorldNoise` evaluates grid coordinates in double precision in Java before dispatch.
  `GpuNoise.Grid2D` and `Grid3D` take float origins.

### DynamisTerrain
- **CPU noise:** `dynamisterrain-core` `LandscapeRecipe` fills its height grid with
  `FastNoiseLite.fillGrid2D`.
- **Physics:** `dynamisterrain-physics` reads heights from `HeightmapData`, the CPU path.
- **MeshForge module:** `dynamisterrain-meshforge` declares `requires org.dynamisengine.meshforge`
  but imports nothing from MeshForge.
  - `FoliageMeshPrep.prepare(meshPath, lodCount, billboardDistance)` ignores `meshPath`. It returns
    a placeholder triangle per LOD.
  - `RoadMeshGenerator` returns raw `float[]`/`int[]` arrays inside `GeneratedRoad`.
- **Vulkan module:** `dynamisterrain-vulkan` declares `requires` on `org.dynamisengine.gpu.api`,
  `org.dynamisengine.gpu.vulkan`, `org.lwjgl.vulkan`, `org.dynamisengine.sky.api` and
  `org.dynamisengine.sky.vulkan`. Its source imports nothing from DynamisGPU or LWJGL.
  - GPU work goes through Terrain's own `GpuMemoryOps` interface. Its only in-tree implementation
    is `InMemoryGpuMemoryOps`.
  - `TerrainGpuBackendAdapter` has only `NoopTerrainGpuBackendAdapter`.
- **Math types:**
  - `dynamisterrain-api` defines `record Vector3f`. The API module has no dependencies, so this
    is a legitimate immutable DTO.
  - `dynamisterrain-core` defines its own `lod.Matrix4f`, which duplicates Vectrix's `Matrix4f`.

### DynamisSky
- Defines its own `GpuMemoryOps` interface in `dynamissky-vulkan/.../lut/GpuMemoryOps.java`. It
  allocates 2D and 3D images with explicit formats. Terrain's interface also allocates buffers and samplers, and describes a 2D image by bytes per pixel.
- `LwjglGpuMemoryOps` implements it on top of DynamisGPU's `VulkanImageAlloc` and `VulkanImageOps`.
- DynamisSky does not use noise.

### DynamisVFX
- `dynamisvfx-core` `NoiseFieldBaker.bake(config, gx, gy, gz)` bakes a curl field on the CPU into a
  `float[gx*gy*gz*3]`.
- `VulkanVfxNoiseFieldUploader` uploads that field.
- `dynamisvfx-vulkan` imports DynamisGPU's Vulkan memory helpers in 16 files: `VulkanBufferOps`,
  `VulkanBufferAlloc` and `VulkanImageOps`. That is expected for a module that is the Vulkan
  backend. It only matters if VFX needs Metal (decision D3).

## 3. Target architecture

```
Layer 4      DynamisTerrain  ·  DynamisSky  ·  DynamisVFX
             (decide what a field means; combine noise, meshes and GPU work)
                    │                      │                       │
DynamisGPU   dynamis-gpu-noise     dynamis-gpu-meshforge     dynamis-gpu-api + backends
                    │                      │
CPU leaves   fastnoiselitenouveau      MeshForge
             (no Dynamis deps)         (no GPU or noise deps)
```

Dependencies point down only. A client may also depend on a CPU leaf directly: Terrain uses CPU
noise for collision and MeshForge for road meshes. No dependency connects the two leaves, and
neither leaf depends on DynamisGPU.

| Module | Owns | Must not own |
|---|---|---|
| fastnoiselitenouveau | Noise sources, fractals, warps, graphs, CPU grid fills, shader source | Any meaning of a field (height, density, biome); GPU execution |
| MeshForge | Mesh data, ops, packing, runtime payload and cache, generic field-to-mesh ops that take `float[]` | Noise types, GPU devices, submission |
| `dynamis-gpu-noise` | Running noise shaders on a `GpuDevice`, accuracy contract | What the output means |
| `dynamis-gpu-meshforge` | Turning a `RuntimeGeometryPayload` into a `GpuMeshResource` | Packing, mesh processing |
| DynamisTerrain / Sky / VFX | What a field means, threading, streaming, which data path to use | Reusable GPU memory infrastructure (see W6) |

## 4. Rules

| ID | Rule | How it is checked |
|---|---|---|
| R1 | fastnoiselitenouveau has no `org.dynamisengine` dependency. | W2 guardrail on its POMs |
| R2 | No MeshForge module except `meshforge-demo` imports `org.dynamisengine.gpu` or `com.cognitivedynamics`. The demo may use DynamisGPU only inside the `dynamisgpu-demos` profile. | W2 guardrail |
| R3 | In DynamisGPU, only `dynamis-gpu-noise` requires `com.cognitivedynamics.noisegen`. Only `dynamis-gpu-meshforge`, `dynamis-gpu-bench` and test modules require MeshForge modules. `dynamis-gpu-api` requires neither. | W2 guardrail in DynamisGPU |
| R4 | Only data crosses library boundaries: a float grid plus its dimensions (`float[]` or `GpuBuffer`), and `RuntimeGeometryPayload` / `GpuGeometryUploadPlan`. No noise type appears in a MeshForge signature, and no MeshForge type appears in fastnoiselitenouveau. | Review |
| R5 | **CPU noise is the source of truth for anything simulated.** Physics, AI, gameplay, placement and replays read CPU-generated values only. GPU noise feeds rendering only. | Tests in W7; review |
| R6 | World-space GPU sampling uses `GpuWorldNoise` (double coordinates), not `GpuNoise.Grid2D`/`Grid3D` float origins. Between 65 km and 131 km from the origin, a float can only step in increments of about 8 mm. | Review |
| R7 | CPU and GPU generation of the same field use the same seed, derived with `NoiseSeeds.derive(worldSeed, key...)`. They also use the same settings, carried by `GpuNoise.Settings.of(FastNoiseLite)`. | Tests in W7 |
| R8 | No fabricated geometry. A function that takes a mesh path loads that mesh or fails. It never returns placeholder triangles. | Review; W4 tests |

## 5. Data paths

### A. Heightmap terrain (rendering and collision)
1. `LandscapeRecipe` fills the height tile on the CPU, on a worker thread. These are the
   authoritative heights.
2. `dynamisterrain-physics` uses the same `HeightmapData`.
3. The tile is uploaded as a height texture, and Terrain's LOD pipeline displaces a shared grid.
   **MeshForge is not in this path.** Building a mesh per terrain chunk would cost more than
   displacing one shared grid.
4. Optional, render only: `GpuWorldNoise` adds detail layers with a declared maximum amplitude
   (W7).

Status: steps 1 and 2 use CPU height data. Step 3 requires production GPU wiring (W6).

### B. Generated and loaded meshes (roads, foliage, rocks, later voxel chunks)
1. Build or load the mesh on the CPU: `Meshes.builder(...)`, `MeshLoaders`, or
   `RuntimeGeometryLoader` with the `.mfgc` cache.
2. Process it: `MeshPipeline.run(mesh, Ops.validate(), Ops.removeDegenerates(), Ops.weld(eps),
   Ops.normals(angle), Ops.tangents(), Ops.optimizeVertexCache(), Ops.bounds())`.
3. Pack it with `MeshPacker.pack(mesh, Packers.realtime())`, then call
   `MeshForgeGpuBridge.payloadFromPackedMesh(packed)`.
4. Upload with `MeshForgeRuntimePlanAdapter.borrowPlan(payload)` or `toApiPlan(payload)`, then
   `GpuUploadExecutor.upload(...)`.

Status: steps 1 to 3 exist in MeshForge. Step 4 is on DynamisGPU main. The W4 Terrain review branch uses steps 1 to 3 for roads and authored foliage.

### C. Visual-only fields (clouds, VFX turbulence, surface detail)
`dynamis-gpu-noise` writes into a `GpuBuffer` or 3D texture. There is no CPU copy and MeshForge is
not involved.

Status: VFX bakes its fields on the CPU today, which is fine. See W8 for when to move this to the
GPU.

## 6. Work items

Order: W2 → W1 → W3 → W4 and W5 in parallel → W6 (ADR only) → **stop for review**.

W7 to W9 wait for review and for the owner's decisions in section 7.

The implementer prepares branches and pull requests. The owner merges and releases.

### W1. Land the DynamisGPU adapter modules
- **Repo:** DynamisGPU.
- **Depends on:** nothing.
- **Change:** Rebase `feat/meshforge-upload` onto current `main`. Resolve conflicts. Open a pull
  request that adds `dynamis-gpu-noise` and `dynamis-gpu-meshforge`.
- **Acceptance:**
  - `mvn -pl dynamis-gpu-noise,dynamis-gpu-meshforge -am verify` passes using the mock backend.
  - `GpuNoiseReferenceTest`, `MockGpuNoiseTest` and `GraphProgramTest` pass.
  - The W2 guardrail for DynamisGPU passes.
  - The connector still builds against the MeshForge version named in
    `docs/runtime-geometry-flow.md`.
- **Out of scope:** Changing the noise or upload APIs.

### W2. Dependency guardrails
- **Repos:** MeshForge, DynamisGPU and fastnoiselitenouveau.
- **Depends on:** nothing.
- **Change:**
  - **MeshForge:** Extend `scripts/ci_guardrails.sh` to scan every `meshforge*/src/main` except
    `meshforge-demo`. Fail on any import of `org.dynamisengine.gpu` or `com.cognitivedynamics`
    (R2). Keep the existing LWJGL check.
  - **MeshForge:** Add a check of the default-profile `mvn dependency:tree`. Fail if it lists
    `org.dynamisengine:dynamis-gpu-*` or `com.cognitivedynamics:*` for any module other than
    `meshforge-demo`. Use `dependency:tree`, not `dependency:analyze`, which fails on JDK 25
    class files (see the root `CLAUDE.md`).
  - **DynamisGPU:** Add an equivalent script for R3 that checks `module-info.java` `requires`
    lines.
  - **fastnoiselitenouveau:** Add a check for R1.
- **Acceptance:**
  - Each script passes on the current trees.
  - Each script fails when a forbidden import or dependency is added. Show this with a temporary
    edit and record the output in the pull request description.

### W3. Rename the runtime payload module (decision D1)
- **Repo:** MeshForge, then its consumers.
- **Depends on:**
  - W1, so the connector is renamed once, on `main`.
  - The current uncommitted MeshForge work must be committed first.
- **Change (default for D1):**

  The new artifact is `meshforge-runtime`. The module and package are
  `org.dynamisengine.meshforge.runtime`, with cache classes in its `.cache` package.
  The [migration notes](releases/1.2.0.md) list the original identifiers.

  Class names stay the same.

  Update these consumers:
  - **MeshForge:** root `pom.xml`, `meshforge-demo`, `README.md`, `API.md` and the docs. Six
    Markdown mentions exist.
  - **DynamisGPU:** `dynamis-gpu-bench` and `dynamis-gpu-meshforge`.
  - **DynamisLightEngine:** `engine-impl-common`, `engine-impl-opengl` and `engine-impl-vulkan`.
    The Vulkan module only has Java imports, through a transitive dependency.

  The previous artifact was published at 1.1.0 on Maven Central. Ship a relocation POM for one
  release.
- **Acceptance:**
  - Search tracked sources and documentation for the previous artifact and package. Only the relocation POM and release notes may use their names.
  - Every consumer listed above builds with `mvn verify`.
  - MeshForge's minor version is bumped.
- **Out of scope:** Renaming classes such as `MeshForgeGpuBridge`.

### W4. Make `dynamisterrain-meshforge` use MeshForge
- **Repo:** DynamisTerrain.
- **Depends on:** nothing. It uses the current `meshforge-runtime` name. If W3 lands first,
  update the name.
- **Roads:** `RoadMeshGenerator`:
  - Build a `MeshData` through `Meshes.builder(Topology.TRIANGLES)` (see MeshForge `API.md`).
  - Run the path B pipeline. Include `Ops.tangents()` only if the road schema has UVs.
  - Pack the mesh.
  - `GeneratedRoad` carries a `RuntimeGeometryPayload` instead of raw arrays.
  - Keep `splatmaskData` as it is.
- **Foliage:** `FoliageMeshPrep`:
  - Load `meshPath` through `RuntimeGeometryLoader`, so the `.mfgc` cache applies.
  - LODs come from authored files (D4). Return only the LODs that exist and set `lodCount` to
    match.
  - Delete the placeholder triangles (R8).
  - The billboard quad may stay generated.
- **Module:** add `requires` for the payload module. `requires org.dynamisengine.meshforge` must
  now be used.
- **Acceptance:**
  - A road test checks that the payload index count equals 3 × the generated triangles, minus the
    degenerates `Ops.removeDegenerates()` removed.
  - A foliage test loads a MeshForge fixture (for example
    `fixtures/baseline/suzanne.obj`, copied into the test resources). Its vertex and index counts
    equal those from `RuntimeGeometryLoader` used directly.
  - A missing `meshPath` throws an exception.
  - Determinism: the same inputs produce byte-identical payload buffers across two runs.
  - `mvn -pl dynamisterrain-meshforge -am verify` passes.

### W5. Use Vectrix for Terrain's internal matrix math
- **Repo:** DynamisTerrain.
- **Depends on:** nothing.
- **Change:**
  - Replace `dynamisterrain-core` `lod.Matrix4f` with `org.dynamisengine.vectrix.core.Matrix4f`.
  - Keep `dynamisterrain-api` `record Vector3f`. It is an immutable DTO in a module with no
    dependencies, which fits the repo's DTO convention. Convert to Vectrix inside core.
  - Check the matrix layout. Vectrix follows JOML and is column-major, so compare against
    Terrain's `float[16]` order before replacing.
- **Acceptance:**
  - Terrain's `lod.Matrix4f` is deleted.
  - The existing LOD and frustum tests pass unchanged.
  - A new test covers a projection × view case against values computed by the old class.
  - The per-frame LOD path allocates nothing new: check with JMH `-prof gc` in
    `dynamisterrain-bench`, or argue it from the code in the pull request.

### W6. GPU images, samplers and buffers for Layer 4 (ADR only)
- **Repos:** DynamisGPU, DynamisTerrain and DynamisSky.
- **Depends on:** W1.
- **Problem:**
  - Terrain and Sky each define a `GpuMemoryOps` interface. The overlapping image ownership and their distinct resource requirements belong in the ADR.
  - Terrain has no real implementation, and its backend adapter is a no-op.
  - `docs/architecture/subsystem-authority.md` assigns staging memory and GPU resources to
    DynamisGPU.
- **Change:** Write an ADR in `DynamisGPU/docs/adr/` that proposes backend-neutral image, sampler
  and buffer allocation in `dynamis-gpu-api`. The ADR covers:
  - the proposed types;
  - Vulkan and Metal mapping;
  - how Sky's `LwjglGpuMemoryOps` and Terrain's `GpuMemoryOps` become thin adapters or are
    removed;
  - how Terrain gets a real backend adapter in production wiring;
  - the migration order.

  **Do not write implementation code. Stop after the ADR for review.**
- **Acceptance:** The ADR exists, names every type and file it changes, and answers D2 and D3.

### W7. GPU detail noise for terrain rendering (after review)
- **Repo:** DynamisTerrain.
- **Depends on:** W1, W6 and review.
- **Change:**
  - Base heights stay on the CPU (path A, R5).
  - Add optional render-only detail layers generated with `GpuWorldNoise` (R6), using the same
    seeds and settings as any CPU counterpart (R7).
  - Each layer declares its maximum amplitude in metres.
  - Do not move base-height generation to the GPU. Reading GPU heights back for physics would
    break determinism across GPU vendors.
- **Acceptance:**
  - A GPU vs `GpuNoiseReference` parity test passes within `GpuNoise.contract()` on the mock
    backend.
  - A test checks that the physics heightfield equals the CPU tile exactly.
  - A test checks that the visual height minus the collision height never exceeds the declared
    detail amplitude.

### W8. VFX curl noise on the GPU (optional, after review)
- **Repo:** DynamisVFX.
- **Depends on:** W1, and profiling showing that `NoiseFieldBaker` cost matters (for example
  hitches when an effect's config changes).
- **Change:** Generate three potential fields with `encodeWithGradient3D` and compute their curl in
  a compute pass.
- **Acceptance:**
  - Visual parity with `TurbulenceNoise` output, judged by statistics (mean, variance and
    divergence close to 0), not bit equality.
  - A benchmark shows the gain.
- **Out of scope:** Moving VFX off direct Vulkan helpers (D3).

### W9. MeshForge isosurface op (optional, only when voxel or cave terrain is planned)
- **Repo:** MeshForge.
- **Change:**
  - Add `Ops.isosurface(float[] field, int nx, int ny, int nz, float iso, float spacing, origin)`
    in `ops/generate`, producing `MeshData`. It takes plain arrays and no noise types (R4).
  - Existing ops handle the rest: weld, normals and meshlets.
- **Acceptance:**
  - For a sphere signed-distance field, the output is watertight: every edge is shared by
    exactly two triangles.
  - The vertex distance to the true sphere is ≤ `spacing`.
  - Output is deterministic.
  - JMH benchmark added to `meshforge/src/test/java/.../bench`.

## 7. Decisions for the owner

| ID | Question | Default if not answered |
|---|---|---|
| D1 | Rename the runtime payload module, and how far: artifact only, or artifact, module and packages? | Rename artifact, module and packages (W3) |
| D2 | Who owns GPU images, samplers and buffer allocation for Layer 4? | DynamisGPU `dynamis-gpu-api` (W6) |
| D3 | Do Sky, VFX or Terrain need Metal? | Native Metal and Vulkan are first-class backend targets. Each renderer must demonstrate its own shader and draw coverage before claiming support. Sky and Terrain currently expose Vulkan rendering. |
| D4 | Where do foliage LODs come from? | Authored LOD files. Generated LODs wait for a MeshForge simplification op. |
| D5 | `dynamisterrain-vulkan` requires `org.dynamisengine.sky.vulkan`, a dependency between two implementation modules in the same layer. | Resolved in [Terrain PR 3](https://github.com/ljramones/DynamisTerran/pull/3). Terrain consumes the Sky API. |

## 8. Non-goals

- No top-level reactor POM.
- No change to the fastnoiselitenouveau public API.
- No mesh simplification op.
- The W1–W6 integration delivers shared GPU contracts. Track native graphics ports for feature modules separately, with native shader execution and output verification for each supported pass.
- The LightEngine rewrite is deferred. Host-specific adapters belong in the consuming renderer.

## 9. Verification

Install order follows the root `CLAUDE.md`:
1. `dynamis-parent`
2. `DynamisCore`
3. Vectrix and fastnoiselitenouveau
4. MeshForge
5. DynamisGPU
6. DynamisTerrain, DynamisSky and DynamisVFX

```bash
# MeshForge
cd Layer2-Geometry-Animation/MeshForge && mvn clean verify && scripts/ci_guardrails.sh

# DynamisGPU (after W1)
cd Layer2-Geometry-Animation/DynamisGPU && mvn -pl dynamis-gpu-noise,dynamis-gpu-meshforge -am verify

# DynamisTerrain
cd Layer4-Presentation/DynamisTerrain && mvn -pl dynamisterrain-meshforge,dynamisterrain-core -am verify
```

Each pull request states:
- which work item it implements;
- which acceptance checks it ran, with output;
- anything it skipped, and why.
