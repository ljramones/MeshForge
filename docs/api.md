# MeshForge API

The 2.0.0-alpha.3 preview loads, processes and packs geometry on the CPU. Applications can pass the packed mesh to the separate DynamisGPU connector for upload. [Full API reference](../API.md)

## Layers

1. Authoring: editable `MeshData`
2. Processing: `MeshPipeline` + `MeshOp`
3. Packing: immutable `PackedMesh`

## Core Types

### Authoring (`org.dynamisengine.meshforge.core.*`)
- `MeshData`
- `Topology`
- `Submesh`
- `VertexSchema`
- `VertexAttributeView`
- `MeshBuilder`
- `MeshWriter`
- `MorphTarget`

### Processing (`org.dynamisengine.meshforge.ops.*`)
- `MeshOp`
- `MeshPipeline`
- `MeshContext`

Weld, normals and tangents use the common `ForkJoinPool` by default. Pass a
`new MeshContext(executor)` to `MeshPipeline.run` or `runOwned` to supply an executor.
The pipeline returns after all regions finish. A coordinator inside a bounded executor
can help finish outstanding work. The caller owns the executor’s lifetime.

Common operation families:
- validate/repair
- generate (normals, tangents, bounds)
- modify (weld, compact, triangulate)
- optimize (cache reorder, meshlet cluster/order)

### Packing (`org.dynamisengine.meshforge.pack.*`)
- `PackSpec`
- `MeshPacker`
- `PackedMesh`
- `VertexLayout`
- `VertexBufferView`
- `IndexBufferView`

Implementation note:
- `PackSpec.LayoutMode.MULTI_STREAM` is declared.
- `MeshPacker` currently supports `INTERLEAVED` output only and fails fast for other layout modes.

## Convenience Facade (`org.dynamisengine.meshforge.api`)

- `Meshes`
- `Ops`
- `Pipelines`
- `Packers`

## Typical Flow

```java
MeshData mesh = Meshes.builder(Topology.TRIANGLES)
    .schema(VertexSchema.standardLit())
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

## Simplification, LODs and overdraw

Use `Ops.simplify(new SimplifyOptions(0.5))` for attribute-aware triangle reduction per material draw. The low-level `SloppySimplifier.simplify` uses a spatial grid and accepts caller-owned output indices. To retain the full-detail mesh and attach coarser levels, pass LOD options to the realtime preset.

```java
var source = MeshLoaders.defaults().load(path);
var options = RealtimeOptions.builder().lodChain(LodOptions.DEFAULT).build();
var mesh = Pipelines.realtime(source, options);
var packed = MeshPacker.pack(mesh, Packers.realtime());
byte[] bytes = MgiPackedMeshCodec.write(packed, mesh.boundsOrNull().aabb());
var levels = MgiPackedMeshCodec.read(bytes).mesh().lodLevels();
```

The four default levels target 50%, 25%, 12.5% and 6.25% of the original triangle count. Each shares the base vertex stream and carries its own indices, draw ranges and accumulated error. A material draw can stall before its target. MGI 2.1 carries these levels in the optional `LOD_TABLE` chunk at `0x1200`. Existing 2.0 files read with an empty list.

The full realtime preset runs `Ops.optimizeOverdraw(1.05f)` after vertex-cache optimization. The default fast preset omits both ordering passes. When either preset builds a LOD chain, it applies the overdraw pass after the chain establishes the base vertex order. When building meshlets, MeshForge reorders triangles locally and numbers vertices in first-use order. Use `MeshAnalyzers.vertexCache`, `vertexFetch` and `overdraw` to estimate the effects on an indexed draw. [Milestone A measurements](releases/2.0.0-alpha.3.md)

## Loader Notes

- `MeshLoaders.defaults()` loads OBJ, STL, PLY, OFF, glTF and GLB.
- For glTF, the registry imports the default scene in world coordinates. Use `GltfMeshLoader.loadMeshes` for local geometry.
- glTF skinning (`JOINTS_0`/`WEIGHTS_0`) and morph targets are supported.

## Stability Notes

- MeshForge core is renderer-API agnostic.
- `meshforge-demo` is an integration sandbox, not a compatibility contract.
