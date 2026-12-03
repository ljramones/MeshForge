# MeshForge review — 2026-12-03

Scope: `meshforge`, `meshforge-loader`, `meshforge-mgi` and `meshforge-runtime` at commit `4c7714e`
(version 1.2.0).

Method:
- Four parallel reviews: core ops, loaders, packing/cache/MGI, and API/tooling.
- A side-by-side measurement against meshoptimizer on the baseline fixtures.
- A clean `mvn verify`: 248 tests, all passing, in 8 s.

**Evidence labels.** **Repro** means a small program reproduced the problem. **Read** means it
comes from reading the code. The repro programs are in `tools/review-repros/2026-12-03/`. Its
README maps each program to finding IDs. Turn each one into a regression test as part of its fix.

**Path prefixes:**

| Prefix | Path |
|---|---|
| `[core]` | `meshforge/src/main/java/org/dynamisengine/meshforge/` |
| `[loader]` | `meshforge-loader/src/main/java/org/dynamisengine/meshforge/loader/` |
| `[runtime]` | `meshforge-runtime/src/main/java/org/dynamisengine/meshforge/runtime/` |
| `[mgi]` | `meshforge-mgi/src/main/java/org/dynamisengine/meshforge/mgi/` |

## Verdict

The architecture is sound, the module boundaries are clean, and the pieces that were measured
carefully are good:
- Vertex-cache quality is within 2% of meshoptimizer.
- The fast OBJ parser runs at about 700 MB/s.
- The Vectrix quantizers are bit-exact.

The weaknesses are elsewhere:
- **Correctness away from the happy path.** Submesh handling, normals at seams, meshlets and
  material boundaries are wrong.
- **Format conformance.** Common valid STL, OBJ and glTF files fail or lose data.
- **Untrusted input.** Corrupt caches and crafted files crash the process or exhaust memory.
- **Speed.** Several algorithms are one to three orders of magnitude slower than they need to be.

The test suite passes because it tests what the code does, not what the formats and GPUs require.

## Measured against meshoptimizer

Setup:
- Apple Silicon, JDK 25, meshoptimizer through LWJGL 3.4.1.
- Median of 7 runs after 3 warmups. This is not JMH.
- Reproduce with `tools/benchmarks/meshopt-compare/run.sh`.

**Quality** (lower is better; MF = MeshForge, MO = meshoptimizer):

| Mesh | Triangles | ACMR (FIFO16) MF / MO | Overfetch MF / MO | Overdraw: MF / MO / MO with overdraw pass | Meshlets (packer path) MF / MO |
|---|---|---|---|---|---|
| stanford-bunny | 69,451 | 0.696 / 0.682 | **1.071** / 1.124 | 1.063 / 1.057 / **1.024** | 757 / **719** |
| lucy | 99,970 | 0.678 / 0.669 | **1.100** / 1.152 | 1.260 / 1.238 / **1.146** | 1061 / **1045** |
| xyzrgb_dragon | 249,882 | 0.680 / 0.669 | **1.108** / 1.132 | 1.161 / 1.157 / **1.096** | 2654 / **2583** |
| nefertiti | 99,938 | 0.677 / 0.665 | **1.114** / 1.141 | 1.076 / 1.051 / **1.011** | 1057 / **1024** |

**Time in ms:**

| Mesh | Vertex cache MF / MO | Meshlets (packer path) MF / MO |
|---|---|---|
| stanford-bunny | 174 / **8.0** | **7.0** / 19.3 |
| lucy | 324 / **12.5** | **7.9** / 29.3 |
| xyzrgb_dragon | 801 / **31.5** | **19.8** / 74.0 |
| nefertiti | 309 / **12.5** | **8.2** / 29.2 |

**RevitHouse.obj** (a 414k-triangle soup with no shared vertices):

| Step | MeshForge | meshoptimizer |
|---|---|---|
| Weld | `weld(1e-6)` gives 249,283 vertices in 69 ms | Exact remap gives 252,101 vertices in 8.6 ms |
| Vertex cache after weld | ACMR 0.672 in **1,028 ms** | ACMR 0.678 in 35 ms |

What the numbers say:
- **Cache and fetch quality are on par.** MeshForge ties on its own LRU32 model, and its first-use
  vertex reordering beats meshoptimizer's fetch pass on overfetch.
- **Vertex cache is 22–30× slower** than meshoptimizer.
- **There is no overdraw optimizer.** meshoptimizer's pass cuts overdraw by 4–9%.
- **The packer's meshlet path is fast but packs worse.** It cuts the existing index order into
  chunks, giving 2–3% more meshlets with lower triangle fill.
- **The op path is quadratic.** `Ops.clusterizeMeshlets()` takes **83 s** on the bunny (P2).

## What's good

- **Boundaries.**
  - No module depends on a GPU, noise library or LWJGL. `scripts/ci_guardrails.sh` enforces this
    in CI with source and dependency-tree checks.
  - The `meshforge-runtime-relocation` POM is a correct Maven relocation.
- **Vertex cache quality.** It uses a Forsyth-style scorer with a versioned lazy heap, optimizes per
  submesh, preserves winding, and reorders vertices by first use, so overfetch is about 1.07–1.11.
  See `[core] ops/optimize/OptimizeVertexCacheOp.java`.
- **FastObjMeshLoader.**
  - It memory-maps the file and scans bytes with no per-line allocation.
  - It loads the 11.8 MB dragon in 16 ms.
  - A parity test against the legacy loader covers the baseline fixtures.
- **Binary STL.** Storage grows only as complete records arrive, with `multiplyExact` sizing. It
  decodes 750k vertices in 7 ms.
- **Quantizers** (Vectrix, used by the packer):
  - `Half.pack` matches `Float.floatToFloat16` on all 2^32 inputs.
  - Octahedral encoding handles the negative-hemisphere wrap and ±0, with 0.040° maximum error.
  - snorm/unorm clamp NaN to 0.
- **Weld.**
  - It keeps vertices separate when any non-position attribute or morph delta differs.
  - It uses a 13-cell neighbour stencil, an open-addressing table with no boxing, and
    deterministic union-find roots.
- **One remap point.** `CompactVerticesOp.reorderAndCompact` is the only place remaps happen. It
  handles every attribute kind, morph targets and submeshes.
- **Determinism.**
  - Schemas are insertion-ordered (`LinkedHashMap`) and the Morton sort has explicit tie-breaks.
  - There are no parallel streams and no dependence on HashMap order.
- **Files on disk.**
  - Cache writes go to a temp file and use `ATOMIC_MOVE`.
  - MGI uses explicit numeric semantic IDs.
  - `MgiValidator` checks chunk ends with overflow-safe arithmetic and detects overlapping and
    missing chunks.
  - glTF accessor validation is thorough and its errors name the primitive.
- **Packed payloads** are little-endian throughout, attribute offsets are 4-aligned, and sizes use
  `multiplyExact`.

## Fix first — wrong output or silent data loss

| ID | Problem | Where | Evidence | Fix |
|---|---|---|---|---|
| F1 | Submesh-aware ops drop triangles that no submesh covers and leave `0,0,0` in the gap. Overlapping submeshes throw `ArrayIndexOutOfBoundsException`. `ValidateOp` accepts both layouts. | `[core] ops/optimize/OptimizeVertexCacheOp.java:55-73`, `ClusterizeMeshletsOp.java:64-82`, `OptimizeMeshletOrderOp.java:61-80`, `ops/generate/RemoveDegeneratesOp.java:49-103` | Repro: indices `{0..5}` with one submesh `(0,3)` give `[0,1,2,0,0,0]` | One shared helper that passes uncovered spans through, or make `ValidateOp` require an exact partition |
| F2 | The runtime cache can serve the wrong mesh. `lucy.obj` and `lucy.off` share `lucy.mfgc`. Staleness is judged by mtime only, and the key has no bake version or source hash. | `[runtime] cache/RuntimeGeometryCachePolicy.java:26-31, 56-62` | Repro: loading `lucy.off` returned the cached `lucy.obj` geometry. A replacement source with an older mtime (`cp -p`, unzip) served the stale cache. | Name the cache `name.ext.mfgc`, and key it on source size, content hash, a bake-version constant and the pipeline identity |
| F3 | Reusing a `RuntimePackWorkspace` leaks the previous mesh's bytes into stride padding. Output is nondeterministic, so identical inputs give different cache files. | `[core] pack/packer/RuntimePackWorkspace.java:123-130`, `VertexWriteOps.java:106-133` | Repro: 23,980 bytes differ between a reused and a fresh workspace | Zero the padding tail of each vertex |
| F4 | Meshlets cross material boundaries, in both the packer path and the op. | `[core] pack/packer/MeshPacker.java:475-481`, `ops/optimize/MeshletClusters.java:88-133` | Repro: submeshes "metal" and "glass" end up in one meshlet | Build meshlets per submesh and record the submesh index (MGI already has the field) |
| F5 | The meshlet cone is unusable for culling. `coneCutoffCos` is the raw minimum cos with no apex, and the only consumer rejects front-facing meshlets. Positions are read with a hard-coded stride of 3. | `[core] ops/optimize/MeshletClusters.java:219-243`, `meshforge-demo/.../MeshletStats.java:129` | Repro: a flat meshlet viewed 5.7° off-axis is culled | Use meshoptimizer's bounds: center, radius, apex, axis, and a cutoff where ≤0 means never cull. Respect the component count. |
| F6 | Normals accumulate per vertex index, not per position. Every UV seam becomes a shading crease. Threshold mode cannot split vertices, so `Meshes.cube` then `normals(60)` gives wrong corner normals. | `[core] ops/generate/RecalculateNormalsOp.java:94-108, 175-229` | Repro | Use position-only (shadow) adjacency; split vertices where face clusters differ |
| F7 | Tangents are wrong at mirrored-UV seams. The degenerate-UV fallback `(1,0,0)` is not orthogonalized, so `ValidateOp` rejects `realtime()`'s own output. | `[core] ops/generate/RecalculateTangentsOp.java:126-136, 171-225` | Repro | Use the least-aligned axis plus Gram-Schmidt now; port MikkTSpace later (M4) |
| F8 | Weld chains merges transitively: points 0.009 apart with ε=0.01 collapse 13 vertices to 3. It also leaves index-degenerate triangles, because `realtime()` removes degenerates before welding. | `[core] ops/weld/WeldVerticesOp.java:297-326`, `api/Pipelines.java:261-263` | Repro | Merge toward the cluster representative; drop triangles that degenerate during the remap |
| F9 | MGI silently drops TANGENT, JOINTS, WEIGHTS and COLOR. Material IDs `1` and `"stone"` both become slot 1, and `null` becomes slot 0. | `[mgi] MgiMeshDataCodec.java:190-240, 337-355` | Repro | Reject unsupported attributes or add them; add a material-name table and a "no material" sentinel |
| F10 | `realtime` quantization loses data. UNORM8 weights don't sum to 255. A joint index above 255 throws instead of widening. F16 UVs lose 0.9 texels inside [0,1) and 51 texels at u=100 on a 4K texture. | `[core] pack/spec/PackSpec.java:35-51`, `pack/packer/VertexWriteOps.java:50, 73-76` | Repro | Push the rounding remainder into the largest weight; use U16 joints when needed; range-check UVs |
| F11 | A maximum index of exactly 65535 still selects UINT16, writing the primitive-restart value. Odd UINT16 counts give index buffers that aren't a multiple of 4 bytes. | `[core] pack/packer/IndexPacker.java:85-95` | Repro (alignment part: Read) | Use UINT16 only when the maximum index is below 0xFFFF; pad to 4 bytes |
| F12 | `RuntimePackPlan` keeps old indices but live submeshes and attributes, so after mesh edits the draw ranges and index buffer disagree. | `[core] pack/packer/RuntimeMeshPacker.java:292-316` | Repro | Snapshot everything, or revalidate with a modification counter |

## Loaders reject or corrupt common valid files

| ID | Problem | Where | Evidence |
|---|---|---|---|
| L1 | **Every ASCII STL of 84 bytes or more is detected as binary and fails.** The tests skip detection by calling `load(Reader)`. | `[loader] StlMeshLoader.java:155-167` | Repro, and verified in the code |
| L2 | **OBJ is positions only.** `vt` and `vn` are skipped. `usemtl`/`g`/`o` are ignored, giving one submesh. Negative indices and `\` continuation are rejected. Textured content cannot be loaded. | `[loader] FastObjMeshLoader.java:106-114, 255-257` | Repro, and verified in the code |
| L3 | **The "meshopt" decoder decodes LZ4, which is not the meshopt codec**, so no real `EXT_`/`KHR_meshopt_compression` file loads. Only the `KHR_` name is accepted; the default filter is wrong; QUATERNION/EXPONENTIAL/INDICES are missing; fallback buffers are rejected. The tests pass on self-made LZ4 data. | `[loader] gltf/read/MeshoptDecoder.java:28-41`, `GltfBufferOps.java:40-93` | Repro, and verified in the code |
| L4 | **glTF rejects ordinary files:** external `.bin` URIs, normalized u8/u16 TEXCOORD, BYTE/SHORT components (KHR_mesh_quantization), accessors with no bufferView, any non-TRIANGLES primitive, and any file with more than one mesh through the registry. `extensionsRequired` is never checked. | `[loader] GltfBufferOps.java:48-50`, `GltfAccessorOps.java:56, 89-98, 246-253`, `GltfMeshLoader.java:123` | Repro |
| L5 | Sparse accessors are silently ignored, so morph and override data is wrong. | `[loader] GltfAccessorOps.java:40-87` | Repro |
| L6 | Polygons are fan-triangulated in OBJ, PLY and OFF, so concave faces flip and overhang. | `[loader] FastObjMeshLoader.java:196-228`, `PlyMeshLoader.java:114-122`, `OffMeshLoader.java:102-110` | Repro |
| L7 | PLY ignores the header layout. Property order is assumed, so normals are read as positions when they come first. Faces are dropped silently. Binary PLY is unsupported. | `[loader] PlyMeshLoader.java:54-123` | Repro |
| L8 | OFF rejects the `COFF`/`NOFF` variants and counts written on the header line. | `[loader] OffMeshLoader.java:44-47` | Repro |
| L9 | Partial geometry is accepted: ASCII STL `vertex\t` lines are dropped; a glTF index count that isn't a multiple of 3 passes; malformed PLY/OFF faces are skipped. | `[loader] StlMeshLoader.java:82`, `GltfMeshLoader.java:204-217` | Repro |
| L10 | `GltfPrimitiveMerger` fills missing WEIGHTS with zeros, so vertices collapse when skinned. Its format map is keyed by semantic only, which breaks for TEXCOORD_1/COLOR_1. Primitives that share an accessor are duplicated. | `[loader] GltfPrimitiveMerger.java:27-51` | Repro |
| L11 | The fast OBJ float parser overflows on more than 18 digits, giving `0.333…` → `6.7e-7`. An exponent of `1e2000000000` stalls for 1.5 s per token. | `[loader] FastObjMeshLoader.java:297-368, 418-427` | Repro |

## Robustness against corrupt or hostile input

The engine loads mod content and disk caches, so these matter as much as bugs.

| ID | Problem | Where | Evidence |
|---|---|---|---|
| R1 | **A corrupt `.mfgc` crashes `load()` on every call.** The loader catches only `IOException`, so the cache is never rebuilt. Ordinals and counts are trusted: a submesh count of `0x7FFFFFF0` causes an OOM. An index of `0x7777` with 8 vertices is accepted, which is an out-of-bounds GPU fetch. | `[runtime] cache/RuntimeGeometryCacheIO.java:152-229`, `cache/RuntimeGeometryLoader.java:92` | Repro |
| R2 | Crafted MGI files cause multi-GB allocations or `ArrayIndexOutOfBoundsException` before validation runs (chunk count, vertex count, schema count, submesh count, meshlet offset × 3). Header errors throw `IllegalArgumentException`, not `MgiValidationException`. | `[mgi] MgiReader.java:62`, `MgiStaticMeshReader.java:73-75, 128, 169-175`, `MgiMeshletData.java:52-68` | Repro |
| R3 | The trusted fast path relies on flags the file asserts about itself. A NaN position and zero bounds pass as trusted. | `[mgi] MgiMeshDataCodec.readForRuntime`, `[core] api/Pipelines.java:295-328` | Repro |
| R4 | Loaders can be made to exhaust memory by tiny files: a 60-byte PLY or OFF with a count of 7e8, a meshopt `byteLength` of 2e9, or an int overflow in `byteOffset + byteLength`. | `[loader] PlyMeshLoader.java:81`, `OffMeshLoader.java:69`, `gltf/read/Lz4BlockDecompressor.java:23`, `GltfBufferOps.java:97, 118` | Repro |
| R5 | Non-IOException errors escape the loaders, breaking the module's own fuzz contract: MiniJson `StackOverflowError` from deep nesting, NPEs from unboxing, `ClassCastException`, `NumberFormatException`. | `[loader] gltf/read/MiniJson.java:47-107`, `GltfBufferOps.java:80-116` | Repro |
| R6 | A failed cache write breaks `load()` in read-only asset directories. Cache files are created as 0600 (`createTempFile`), so caches prebuilt by CI or another user can't be read. There is no fsync before the rename. | `[runtime] cache/RuntimeGeometryLoader.java:103`, `cache/RuntimeGeometryCacheIO.java:55` | Repro |
| R7 | Deflate payload inflation grows without limit before the size check, and `source.length*2` overflows above 1 GiB. | `[core] ops/compress/gpu/RuntimePayloadCompression.java` | Read |

The common fix:
- Do every size calculation in `long` or with `*Exact`.
- Check each count against the bytes remaining before allocating.
- Add a depth limit to MiniJson.
- Wrap all decode failures in the module's checked exception, with file context.
- Add a payload checksum (CRC32C or xxh64) to `.mfgc` and MGI.
- Make a failed cache write non-fatal.

## Performance

| ID | Problem | Where | Evidence | Fix |
|---|---|---|---|---|
| P1 | **Vertex cache is 22–30× slower than meshoptimizer.** For each emitted triangle it rescores all 32 cache vertices, walks their full adjacency lists including emitted triangles, and pushes every change onto a global heap. | `[core] ops/optimize/OptimizeVertexCacheOp.java:150-275` | Measured: 801 ms vs 31.5 ms on the dragon | Pick the best candidate from triangles adjacent to the cache, as meshoptimizer does, with a dead-end fallback; swap-remove emitted triangles from adjacency; no global heap |
| P2 | **`Ops.clusterizeMeshlets()` is O(T²).** `bestNext` scans every triangle for each one it adds. It also takes triangles with no shared vertices from anywhere, so bounds are loose. | `[core] ops/optimize/MeshletClusters.java:306-338` | Measured: 0.6 s for 6k triangles, **83 s for 69k** | Candidates from the current meshlet's vertex adjacency (CSR); seed from the nearest centroid (meshoptimizer's `buildMeshlets`) |
| P3 | Weld becomes quadratic far from the origin. `(int)floor(v/1e-6)` saturates beyond ±2147 units, putting every vertex in one cell. The default `realtime()` pipeline hits this for any cm-scale asset over 21 m. | `[core] ops/weld/WeldVerticesOp.java:390-392` | Repro: 40k vertices take 1,146 ms vs 6 ms | Use `long` cells, or a cell size of `max(eps, maxAbs·2^-20)`; hash exact float bits for tiny ε |
| P4 | Default 16-byte alignment pads 20–28-byte vertices to 32, wasting 25–37% of vertex bandwidth. GPUs need only 4. | `[core] pack/spec/PackSpec.java:21-91` | Repro | Default the alignment to 4 |
| P5 | The SIMD normal packer is slower than scalar (octa 19.5 vs 15.6 ms per 1M normals) and changes the output bytes. | `[core] pack/simd/SimdNormalPacker.java:56-91` | Repro | Delete it, or write a lane-wise kernel with a parity test |
| P6 | The runtime bake runs `realtimeFast`, which skips vertex-cache optimization, even though a bake is the one place to spend that time. | `[runtime] cache/RuntimeGeometryLoader.java` | Read | Bake with the full `realtime` ops |
| P7 | Redundant copies: the index buffer is copied twice per pack; MGI decode makes at least three full copies; each glTF accessor copies its whole bufferView (three times for interleaved data); `MorphTarget` getters clone on every call; ThreadLocal scratch stays pinned per thread. | `[core] pack/buffer/PackedMesh.java:211-213`, `core/mesh/MorphTarget.java:45-63`, `[loader] GltfBufferOps.java:121-123`, `[mgi]` decode | Read | Ownership-taking constructors, `ByteBuffer.slice`, bulk get/put, and a direct or mmap'd cache read |
| P8 | Boxing on hot or bulk paths: `MeshBuilder` uses `List<Float>`/`List<Integer>`, and so do PLY, OFF, ASCII STL and the legacy OBJ loader. | `[core] core/builder/MeshBuilder.java:22-23`, `[loader]` | Read | Growable primitive arrays |

## Clumsy or confusing design

- **D1. Mutation contract.**
  - These ops mutate their input: RemoveDegenerates, Normals, Tangents, Bounds, Clusterize,
    MeshletOrder and EnsureTriangles.
  - These return a new mesh: Weld, Compact and VertexCache.
  - So `Pipelines.realtime(in)` rewrites the caller's indices, and adds NORMAL to the caller's
    mesh only when weld merged nothing.
  - `indicesOrNull()` returns the internal array, while `setIndices` clones.
  - `MeshPipeline.run` discards its context, so the vertex remap that `optimizeVertexCache`
    publishes can't be read, and weld publishes none.
  - Fix: copy once at pipeline entry, add `run(mesh, context, ops…)`, and publish remaps.
- **D2. Five payload paths with different behaviour.**
  - The paths: `MeshPacker.pack`, `RuntimeMeshPacker.packInto`/`packPlannedInto`,
    `RuntimeGeometryLoader.load`, `RuntimeGeometryCacheIO.read` and
    `Pipelines.executeRealtimeFastPlanInto`.
  - They differ in buffer ownership, SIMD vs scalar normals, meshlet support and empty-index
    handling.
  - `RuntimeGeometryLoader` accepts `realtimeWithMeshlets()` and then throws on load.
  - The public `RuntimeGeometryCacheIO.write` writes no spec hash, so the loader always discards
    caches written with it.
  - `RuntimeGeometryPayload` can alias a reused workspace, and nothing in the type says so.
  - Fix: one internal kernel, with explicit borrowed vs owned payload types.
- **D3. Attribute views are an API trap.**
  - U8/U16 values read back negative: 200 reads as -56, and JOINTS are U16.
  - F16 storage casts to short with no half conversion, so 0.5 reads back as 0.0.
  - Packed formats (UNORM8x4, OCTA) store 4 ints while `bytesPerVertex` reports the packed size.
  - See `[core] core/mesh/AttributeViews.java:155-232`. Repro.
- **D4. `ClusterizeMeshletsOp` writes only a reordered index buffer.** The packer re-derives
  meshlets with its own limits, and any later reordering op silently loses the clustering. Store
  meshlets as data on the mesh.
- **D5. The loader registry.**
  - `defaults()` has no glTF.
  - `planned()` adds glTF but switches OBJ to the legacy loader, which is 10× slower and throws
    unchecked exceptions.
  - `defaultsLegacy()` and `defaultsFast()` also exist, so there are two OBJ loaders.
  - The API is Path-only, so content inside zip or pak archives can't be loaded.
  - Errors carry no file path or line number.
  - Fix: one `defaults()` with every working format, plus an `InputStream`/`ByteBuffer` entry
    point.
- **D6. `Pipelines`.**
  - `realtimeFast(mesh, boolean×4)` is a boolean-flag API.
  - The weld ε of 1e-6 is absolute, whatever the mesh's units.
  - Preset pipelines, plan execution and profiling are mixed in one 381-line class.
- **D7. `ViewFrustum` can only be built from an AABB window.** There is no plane extraction from a
  view-projection matrix and no sphere or cone test, so `MeshletFrustumCuller` can't be driven by
  a real camera.
- **D8. The ops for raytrace, tessellation, streaming and lod (and their `gpu` packages) are
  scaffolding.** They flatten metadata records that nothing produces. `cull/gpu` is thin but real.
  `compress/gpu` is a generic Deflate wrapper. Keep them out of the public API surface until
  generators exist.
- **D9. Validation is inconsistent.**
  - `ValidateOp` is too lax: no NaN/Inf check, and no submesh partition check.
  - It is suspected to be too strict: \|N·T\| ≤ 1e-3 on every vertex, including unreferenced
    ones. 8-bit authored tangents would fail.
  - `RecalculateTangentsOp` writes 4 components into F32x3 tangents and throws
    `ArrayIndexOutOfBoundsException`.
- **D10. Housekeeping.**
  - 136 `@param x parameter value` and 183 `@return resulting value` placeholder Javadocs ship in
    the published javadoc jar.
  - Checkstyle, SpotBugs and JaCoCo are not configured, although the repo-wide `CLAUDE.md` names
    Checkstyle and SpotBugs as the quality bar.
  - 47 docs (about 5k lines) mix design notes with result logs.
  - `docs/releases/1.2.0.md` says the cache format is unchanged, but it went from version 1 to
    version 2.

## Missing, compared with meshoptimizer and Assimp

| ID | Capability | Why the engine needs it |
|---|---|---|
| M1 | **Simplification / LOD generation** (attribute-aware, border lock) | The `lod` metadata has nothing to describe without it. It is the prerequisite for any meshlet-hierarchy (Nanite-style) LOD. The biggest gap. |
| M2 | Overdraw optimizer, plus overdraw and vertex-fetch analyzers | 4–9% less overdraw measured. Only ACMR/ATVR exist today. |
| M3 | Real meshlet build: local vertex list, u8 triangles, sphere, apex cone | Required for mesh shaders and correct cone culling (F4, F5, P2) |
| M4 | MikkTSpace tangents | To match normal maps baked in DCC tools |
| M5 | Exact weld by bit hashing, and position-only (shadow) index buffers | Fast exact dedup, depth/shadow passes, and the right basis for normals (F6) |
| M6 | Position quantization (KHR_mesh_quantization style), UNORM16 UVs, a multi-stream layout with a position-only stream | Roughly halves vertex size; a position-only stream speeds depth and shadow passes. `MULTI_STREAM` exists in the enum but isn't implemented. |
| M7 | meshopt vertex/index codec for `.mfgc`, and checksums | Smaller caches; detects corruption (R1) |
| M8 | Skinning prep: limit bone weights, split by bone count, renormalize | GPU skinning limits (F10) |
| M9 | Loaders: real meshopt (L3), Draco, binary PLY, glTF scene graph with world transforms (flip winding on a negative determinant) and `EXT_mesh_gpu_instancing`, TANGENT/COLOR_0/TEXCOORD_1/JOINTS_1, FBX (or an offline FBX→glTF step) | Real asset pipelines and mod content |
| M10 | Bounds that include morph deltas; a tighter bounding sphere (Ritter or Welzl) | Deformed meshes are culled wrongly today; the AABB-centred sphere is loose |

## Tests and benchmark tooling

- **T1. Tests cover happy paths.** None of the following are tested:
  - submesh gaps or overlaps;
  - weld with large coordinates or chaining;
  - meshlet limits, cones or submesh boundaries;
  - normals at seams;
  - tangents with mirrored or degenerate UVs;
  - workspace reuse or plan staleness;
  - corrupt or hostile `.mfgc`/MGI files;
  - cache sidecar collisions or older-mtime replacement;
  - index 0xFFFF or weight sums;
  - packer byte parity on the `realtime` and octa specs.
- **T2. The test fixtures are thin.**
  - `fixtures/{stl,ply,off,gltf}/{small,broken}` are empty.
  - The fuzz test (64 random ASCII strings) never gets past the header parsers.
  - Add glTF-Sample-Assets, gltfpack output and crafted bomb files.
- **T3. The JMH suite uses only synthetic grids**, up to about 131k triangles. Grids are
  unrealistically easy for cache optimization and welding.
  - Real meshes are timed only by `meshforge-demo` main programs.
  - There is no external baseline.
  - The loader JMH profile defaults to `forks=0`.
  - Add real-fixture JMH states (bunny, dragon, RevitHouse) and the meshoptimizer comparison.
- **T4. Added in this review:** `tools/benchmarks/meshopt-compare/`. It runs MeshForge and
  meshoptimizer side by side on any mesh. See its README.

## Suggested order of work

1. **Stop silent data loss.**
   - F1–F12, L5, L9 and L10.
   - Turn each repro into a regression test first.
2. **Harden untrusted input.**
   - R1–R7, with the common fix above.
   - Fix the cache key (F2) at the same time.
3. **Loader conformance.**
   - L1, L2, L4, L6 and L7.
   - Disable the fake meshopt path (L3) until the real codec is ported, and fail clearly on
     `extensionsRequired`.
4. **Performance.**
   - P1, P2 and P3 change behaviour at real asset sizes.
   - P4 and P6 are one-line wins.
   - Re-run `meshopt-compare` after each change.
5. **API cleanup.** D1, D2 and D5, before more callers depend on the current behaviour.
6. **Features.** M1 (simplification) first, then M2, M3 and M4.
