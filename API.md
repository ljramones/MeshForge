# MeshForge API Guide

Last updated December 4, 2026

This guide describes the API on the main branch.

## Layered Model

1. Authoring: editable `MeshData`
2. Processing: `MeshPipeline` + `MeshOp`
3. Packing: immutable `PackedMesh`

## Public Facade (`org.dynamisengine.meshforge.api`)

- `Meshes`: mesh creation helpers (`builder`, `writer`, sample primitives)
- `Ops`: operation factories (`validate`, `weld`, `normals`, `tangents`, `optimizeVertexCache`, etc.)
- `Pipelines`: opinionated operation chains (`realtime`, `realtimeFast`)
- `Packers`: pack presets that return `PackSpec`

## Core Authoring (`org.dynamisengine.meshforge.core.*`)

- `MeshData`: mutable mesh model with schema, attributes, topology, indices, submeshes, morph targets, optional bounds
- `VertexSchema`: semantic and format contract for attributes
- `VertexAttributeView`: typed attribute access and write surface
- `MorphTarget`: per-vertex delta streams (`POSITION` required, `NORMAL`/`TANGENT` optional)
- `Submesh`: draw range and material binding
- `Topology`: primitive topology enum

## Ops (`org.dynamisengine.meshforge.ops.*`)

- `MeshOp`: operation interface
- `MeshPipeline.run(mesh, ops...)` takes one independent copy and applies operations left to right.
- `MeshPipeline.run(mesh, context, ops...)` records results in the supplied context.
- `MeshPipeline.runOwned(mesh, ops...)` transfers ownership and can edit the input.
- `MeshContext`: operation-scoped context object

Common op families:

- Validation and repair
- Normal/tangent/bounds generation
- Degenerate removal and weld/compact. Welding compares position XYZ within the supplied tolerance and preserves distinct attribute values and morph deltas.
- Index reorder and meshlet clustering/order

Triangle submeshes may leave gaps. Material-aware reorder operations preserve uncovered spans.
Overlapping draw ranges fail validation. Welding compares each vertex to the first eligible
representative and removes triangles that collapse during remapping.

An individual `MeshOp.apply` may edit its input or return another mesh. The realtime presets
copy the input once. Use `RealtimeOptions.builder()` for trusted canonical asset metadata.
`Pipelines.realtimeIdentity()` describes the ordered, conditional full realtime plan for
persistent cache keys. The preset welds within 1e-6 times the larger of 1 and the XYZ bounds
diagonal. Explicit `Ops.weld(epsilon)` uses an absolute tolerance. The context entries
`weld.vertexRemap` and `optimizeVertexCache.vertexRemap` each map input vertices to output
indices for that operation, with −1 for discarded vertices. Compose them in operation order.

For an auxiliary depth pass, `Ops.shadowIndexBuffer(mesh)` returns positions' first
referenced indices in the original vertex buffer. The primary material indices stay available.
For binary deduplication, `Ops.weldExact()` compares every authoring attribute and morph
delta by raw bits, compacts referenced rows in first-use order and publishes `weld.vertexRemap`.
`ExactWeldOp.generateRemap(mesh)` exposes that mapping and the unique count directly.

Use the mesh returned by `MeshPipeline.run`. Normal generation shares area-weighted face
normals across exact position matches, including UV seams. A sharp crease can split a shared
index. Tangent generation can also split indices at a mirrored UV boundary and writes F32x4.
Both operations duplicate authored attributes and morph deltas when splitting a vertex.

## Packing (`org.dynamisengine.meshforge.pack.*`)

- `PackSpec`: pack contract (layout, index policy, target formats, meshlet options)
- `MeshPacker.pack(mesh, spec)`: authoring-to-runtime transform
- `PackedMesh` owns its packed buffers and layout metadata.
- `PackedMeshView` exposes those streams from an owned mesh or a reusable packing workspace.
- `VertexLayout`: packed vertex layout metadata

Current behavior notes:

- `PackSpec.LayoutMode.MULTI_STREAM` exists in the contract.
- v1 pack implementation currently supports interleaved output (`INTERLEAVED`) only and fails fast for unsupported layout modes.
- Each packed buffer accessor returns an independent read-only view positioned at the first payload byte.
- Morph targets are preserved in `MeshData`; packed output in v1 is base-mesh only.

Read the format from each packed layout entry. The realtime presets use UNORM16x2 for UVs
within [0, 1] and F32x2 when any coordinate falls outside that range. A custom pack spec can
request F16x2 explicitly. Joint indices above 255 widen the stream to U16. UNORM8 skin
weights sum to 255 per vertex. An all-zero tuple assigns the first joint full weight.

UINT16 supports indices through 65534. Larger indices use UINT32. Index buffers include zero
padding to a four-byte boundary. Use `indexCount` for the draw count. Building a
`RuntimePackPlan` snapshots vertex data, indices and draw ranges. Build another plan after
editing a mesh, or use `RuntimeMeshPacker.packInto` to pack the current values directly.

### Meshlets

`Ops.clusterizeMeshlets()` groups indexed triangles within each draw, with limits of 64
vertices and 124 triangles by default. Uncovered spans retain their indices. Each meshlet stores
its submesh index, an `int[]` local-to-global remap and three unsigned bytes per triangle.
Read local indices with `Byte.toUnsignedInt`. `firstIndex()` addresses the clustered
index buffer. Standalone callers can obtain that buffer from `MeshletClusters.partition(...).indices()`.

`MeshData.meshletPartitionOrNull()` returns the stored partition after clustering.
`MeshPacker.pack` with meshlets reuses a compatible partition, including smaller clusters built
with stricter limits. Replacing draw ranges or editing indices or positions invalidates it.
The packed view exposes meshlet descriptors, including sphere and cone bounds, through
`meshletDescriptorBufferOrNull()`. Use `meshletDescriptorStrideBytes()` for spacing.
`MeshletBuffers.packVertices` and `packTriangles` encode the remap and local triangle streams.

## Loader Surface (`meshforge-loader`)

MeshForge texture coordinates use a **top-left image origin**. U increases to the right and V
increases downward. glTF and GLB already use this convention. The OBJ loader converts `vt`,
the PLY loader converts the selected UV pair, and OFF variants with the `ST` prefix convert
their texture coordinates to `(u, 1 - v)`. Coordinates outside [0, 1] retain their tiling.
Supply top-left UVs when creating `MeshData` directly. Packing and MGI preserve
that orientation for Vulkan and Metal.

Reconstruct the bitangent with glTF’s rule, `B = cross(N, T.xyz) * T.w`. Generated
tangents follow increasing U, and their sign orients B toward decreasing V. Mirroring UVs
can reverse the sign. Authored glTF tangents use the same reconstruction in the shader.

For generated tangents, a face contributes when its UV determinant exceeds
`2⁻²⁰ × max(|Δu₁|, |Δu₂|) × max(|Δv₁|, |Δv₂|)` in absolute value. The deltas are
the two UV edges from the first corner. This test is independent of the units on each UV
axis. Vertices with no usable contribution receive a perpendicular fallback.

- `MeshLoaders.defaults()` handles OBJ, STL, PLY, OFF, glTF and GLB. OBJ imports independent corner normals and UVs. Both binary PLY byte orders are supported.
- For glTF, `load(path)` bakes world-space geometry from the default scene. `GltfMeshLoader.loadMeshes(path, options)` reads local mesh definitions in file order. Material bindings, sparse attributes, morphs and skinning data survive primitive assembly.
- `MeshLoadOptions.builder()` configures vertex, index and byte budgets. For a persistent custom registry, use `MeshLoaders.Builder.build("name/version")`. [Formats and import limits](docs/loader-roadmap.md)

## Canonical Flow

```java
MeshData mesh = Meshes.builder(Topology.TRIANGLES)
    .schema(VertexSchema.standardSkinned())
    .build();

mesh = MeshPipeline.run(mesh,
    Ops.validate(),
    Ops.removeDegenerates(),
    Ops.weld(1e-6f),
    Ops.normals(60f),
    Ops.tangents(),
    Ops.optimizeVertexCache(),
    Ops.bounds()
);

PackedMesh packed = MeshPacker.pack(mesh, Packers.realtime());
```

Both realtime presets project authored tangents onto the normal plane and normalize them.
When a parallel or zero direction has no projection, the presets use the first usable incident
triangle’s UV derivative, falling back to a perpendicular axis. They preserve authored handedness.
Call `Ops.validate()` on the input to diagnose non-orthogonal authored frames before preparation.

### Skin preparation and deforming bounds

Both realtime presets combine duplicate joint IDs across all input sets, keep the four
largest weights, and renormalize. Equal weights use ascending joint index. The U8 path
uses largest-remainder rounding to 255 units and stores `code / 255f` in `WEIGHTS[0]`.
The realtime packer writes those exact codes. For a float layout, use
`Ops.skinWeightsFloat()` on the source mesh and select a float weight format at packing.

`Ops.bounds()` fits a Vectrix Welzl sphere for skinned or morphed geometry. With morphs,
the default covers all simultaneous weights in [0, 1] and the bind mesh. For other assets,
pass one inclusive range per target to `Ops.deformingBounds(ranges, poseEnvelopes)`.
Each pose envelope is a mesh-local `Aabbf` covering posed vertices; supply envelopes
covering the full animation interval needed for culling. Empty ranges select the default.
The returned mesh stores the resulting AABB and sphere in `boundsOrNull()`.

## Related Documentation

- `TECHNOLOGY_EXPLAINER.md`
- `README.md`
- `docs/meshforge-architecture.md`
- `docs/stress-guarantees.md`

### Cooked geometry

`MgiPackedMeshCodec.write(packed, bounds)` writes cooked MGI 2 from a packed view, including its layout, aligned GPU streams, typed material ranges, model-space AABB and optional meshlets. `MgiPackedMeshCodec.read(bytes)` returns an owned `PackedMesh` and its bounds. The manifest type is `mesh.mgi.v2`. Use `Pipelines.BAKE_VERSION`, the selected preset's operation identity and `PackSpec.stableHash()` when tracking cooked assets.

Pass `RealtimeOptions.builder().lodChain(LodOptions.DEFAULT).build()` to a realtime preset, or use
`Ops.lodChain(options)` directly. The default chain targets 1/2, 1/4, 1/8 and 1/16 of each base
draw. Inspect `MeshData.lodLevels()` for attained draw ranges, target counts, simplifier, stall
reason and accumulated model-space error. A packed or decoded `PackedMeshView.lodLevels()`
contains each level's aligned index bytes and draw metadata. Bind the base vertex buffer and
draw the selected level using that level's index width and ranges. LOD selection belongs to the
consumer. Cooked meshes with LODs use MGI 2.1 and optional chunk `LOD_TABLE` (`0x1200`).
Meshes with no levels still use the MGI 2.0 layout.

The little-endian chunk begins with a 32-bit level count. Each level stores an F64 cumulative
error, then 32-bit index width (2 or 4 bytes), index count and draw count. Each draw has five
32-bit fields: first index, index count, target index count, method (0 attribute-aware, 1 grid)
and status (0 target reached, 1 topology stall, 2 grid resolution, 3 error limit).
Draws follow the base material table in order. An implicit base draw has a null material.
The level ends with its unsigned indices, padded to four bytes. Headers and data repeat in
decreasing detail order.


`MgiMeshDataCodec` writes MGI 1.2 for meshlets and 1.1 for ordinary geometry, and reads 1.0 through 1.2. Invalid binary input raises
`MgiValidationException`, a `RuntimeException`. Version 1.1 preserves skinning, tangents,
color and material identity. [MGI wire format](docs/meshforge-mgi-v1-design.md#implemented-wire-format)

## Realtime packing and immutable streams

The default alignment and built-in pack specifications use four-byte vertex alignment. Read the stride from the packed layout. The realtime position/normal/UV layout is 20 bytes when both UV components lie in [0, 1].

`Meshlet.vertexView()` and `triangleView()` expose read-only local topology. `MorphTarget.positionView()`, `normalView()` and `tangentView()` expose read-only float streams. Each call returns an independent buffer cursor. The optional normal and tangent streams return null when absent.

### Owned and borrowed packing results

`MeshPacker.pack(mesh, spec)` returns an owned `PackedMesh`. For repeated uploads,
`RuntimeMeshPacker.packInto(mesh, spec, workspace)` and `packPlannedInto(plan, workspace)`
return a read-only `PackedMeshView`. The next pack into that workspace replaces the view's
contents. Call `view.copy()` before retaining it, crossing threads, or reusing the workspace
while an upload is pending. A prepared plan snapshots the source at plan creation.

Every preset, including meshlets, uses this packing path. A null index array selects a non-indexed
draw. An empty array produces a UINT16 binding with zero indices. Index byte buffers include
padding to a multiple of four bytes, and draw counts exclude that padding.

### Caller-supplied packing destinations

MeshData uses primitive arrays and int counts. The per-mesh limit is 2³¹−1 scalar elements per attribute. For example, XYZ positions require three elements per vertex. The JVM can impose a smaller allocation limit.

```java
long bytes = MeshPacker.packedByteSize(mesh, spec);
try (var arena = Arena.ofConfined()) {
    MemorySegment staging = arena.allocate(bytes, 16);
    PackedMeshView view = MeshPacker.packInto(mesh, spec, staging);
    // Consume the view or complete the upload before closing the arena.
}
```

Pass a writable native segment or a segment backed by a byte array. A slice selects the starting offset. The packer checks total capacity before writing. In order, the segment holds the vertex stream, padded base index stream, padded LOD index streams and meshlet descriptors. Each buffer in the result borrows its range and uses little-endian order. Bytes beyond the required size are available to the caller. Call `view.copy()` for an independent result.

For repeated packs of an immutable snapshot, use `plan.packedByteSize()` and `RuntimeMeshPacker.packPlannedInto(plan, staging)`. If a renderer also uploads meshlet vertex remaps and local triangles, `MeshletBuffers.packVertices(meshlets, segment)` and `packTriangles(meshlets, segment)` write those streams to separate destinations.

## Draw analysis

`MeshAnalyzers` in `org.dynamisengine.meshforge.ops.optimize` measures an indexed
triangle draw without modifying it. Call it separately for draws whose caches reset.

- `vertexCache(indices, vertexCount, cacheSize, warpSize, primitiveGroupSize)` reports FIFO
  vertex transforms, warps, ACMR and ATVR. Zero disables the corresponding warp or
  primitive-group limit. ATVR uses the distinct referenced vertices.
- `vertexFetch(indices, vertexCount, strideBytes)` reports bytes fetched and overfetch for
  a 128 KiB direct-mapped cache with 64-byte lines.
- `overdraw(indices, positions)` accepts packed XYZ positions and reports covered pixels,
  depth-passing fragments and their ratio, using both face orientations on three 256×256 views.

`CacheMetrics.acmr` remains available for measuring LRU cache behaviour.

`Ops.optimizeOverdraw(1.05f)` reorders oriented triangles within each indexed material
draw. The full realtime preset applies it after vertex-cache optimization. Realtime
presets with an optional LOD chain apply it after the chain establishes the base cache
order. The fast preset without LODs keeps its existing short preparation path.
Meshlet construction orders triangles for local reuse and numbers vertices in order of
first reference. Sphere and cone fitting still use the original partition.
