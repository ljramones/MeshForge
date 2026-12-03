# MeshForge API Guide

Last updated: 2026-02-23

This document is the top-level API reference for MeshForge v1.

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
- `Submesh`: index-range partition and material binding
- `Topology`: primitive topology enum

## Ops (`org.dynamisengine.meshforge.ops.*`)

- `MeshOp`: operation interface
- `MeshPipeline.run(mesh, ops...)`: deterministic left-to-right composition
- `MeshContext`: operation-scoped context object

Common op families:

- Validation and repair
- Normal/tangent/bounds generation
- Degenerate removal and weld/compact. Welding compares position XYZ within the supplied tolerance and preserves distinct attribute values and morph deltas.
- Index reorder and meshlet clustering/order

## Packing (`org.dynamisengine.meshforge.pack.*`)

- `PackSpec`: pack contract (layout, index policy, target formats, meshlet options)
- `MeshPacker.pack(mesh, spec)`: authoring-to-runtime transform
- `PackedMesh`: immutable packed output buffers + layout metadata
- `VertexLayout`: packed vertex layout metadata

Current behavior notes:

- `PackSpec.LayoutMode.MULTI_STREAM` exists in the contract.
- v1 pack implementation currently supports interleaved output (`INTERLEAVED`) only and fails fast for unsupported layout modes.
- Each packed buffer accessor returns an independent read-only view positioned at the first payload byte.
- Morph targets are preserved in `MeshData`; packed output in v1 is base-mesh only.

## Loader Surface (`meshforge-loader`)

- `MeshLoaders.defaults()`: OBJ/FastOBJ, STL, PLY, OFF
- `MeshLoaders.planned()`: includes glTF/glb path while rollout continues
- The glTF loader imports all triangle primitives of a mesh and preserves their material draw ranges. Explicit bindings retain their integer glTF material indices. For files with several mesh definitions, use `GltfMeshLoader.loadMeshes(path, options)` to read them in local coordinates and mesh-index order.
- glTF support includes skinning attributes (`JOINTS_0`, `WEIGHTS_0`) and morph targets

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

## Related Documentation

- `TECHNOLOGY_EXPLAINER.md`
- `README.md`
- `docs/meshforge-architecture.md`
- `docs/stress-guarantees.md`

The optional `org.dynamisengine:meshforge-runtime:1.2.0` module provides runtime payloads and cache I/O. [1.2.0 migration](docs/releases/1.2.0.md)

On current main, `RuntimeGeometryLoader` writes cache v3 next to the complete source filename
(for example `mesh.obj.mfgc`). `BAKE_VERSION` starts at 1. A change in source size, timestamp,
registry identity, prep operations or pack spec triggers a rebuild. `load` returns usable
geometry even if persistence fails. `prebuild` reports the write failure. [Cache lifecycle](docs/runtime-geometry-cache-lifecycle.md)

`MgiMeshDataCodec` writes MGI 1.1 and reads 1.0 and 1.1. Invalid binary input raises
`MgiValidationException`, a `RuntimeException`. Version 1.1 preserves skinning, tangents,
color and material identity. [MGI wire format](docs/meshforge-mgi-v1-design.md#implemented-wire-format)
