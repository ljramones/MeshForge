# Unreleased changes

## Upgrading to 1.3.0 from 1.1.0 or 1.2.0

Texture coordinates now use glTF’s top-left image origin across MeshForge. OBJ, PLY and
textured OFF convert source UVs to `(u, 1 - v)` during import. Remove any per-format V flip
you previously applied to these meshes. glTF and GLB keep their authored coordinates.

Use `B = cross(N, T.xyz) * T.w` for both generated and authored tangent frames. MeshForge
now chooses the generated sign so the bitangent points toward decreasing V. Bake 9 rebuilds
runtime sidecars on first use. Re-export standalone MGI assets that used bottom-left UVs
or the previous generated handedness to pick up the new frame.

## Mesh import

OBJ imports corner normals, UVs and material ranges. ASCII STL, both binary PLY byte orders,
prefixed OFF files and concave polygons load through the default registry. glTF and GLB support
sparse and quantized accessors, external buffers, strips, fans and scene transforms. Meshopt
compression requires preprocessing with a conforming decoder.

PLY imports complete UV pairs as F32x2 with the same V convention as OBJ. RGB and optional alpha
load as F32x4. Integer channels are normalized to [0, 1], floating-point channels retain their
values, and missing alpha defaults to 1.

The built-in registry identity is `meshforge.defaults/5`. The unnamed builder uses
`meshforge.registry/5` for deterministic identities. Bake version 9 has golden OBJ CRC32C
2227128858. Pass a versioned name to
`MeshLoaders.Builder.build(String)` for persistent custom loader configurations.
[Loader formats and options](../loader-roadmap.md)

Sponza and Holodeck retain all material ranges and load with 262,267 and 4,015 triangles.
Unindexed glTF triangles receive a draw range. Skipped point and line modes contribute zero draws.

## Meshlets and standalone welding

The op and packer now share a material-aware builder. The default limits are 64 vertices and
124 triangles. Meshlets carry local topology and conservative sphere and cone bounds. GPU
consumers should use the new descriptor stride and offsets. Meshlet files use MGI 1.2, with
read support for earlier files. Bake version 3 invalidates older sidecars. The bake version 3 golden OBJ
had CRC32C 1219283184 because it uses the ordinary realtime pack specification.
[GPU buffer layout](../meshforge-phase2-gpu-meshlet-visibility-foundation.md#clustered-meshlet-layout)

Direct welding leaves vertices with non-finite positions unwelded. Their values also stay out
of the grid width calculation used for finite vertices.

## Core geometry and runtime packing

The realtime pipelines repair parallel, zero-length and quantized authored tangent directions.
AnimatedMorphCube and VertexColorTest can now be baked and reloaded from their sidecars.
Explicit validation still reports non-orthogonal authored frames.

Normal and tangent generation can increase vertex count at sharp creases and mirrored UVs.
Use the returned mesh. Welding keeps each vertex within tolerance of its representative and
removes collapsed triangles. Material-aware operations preserve gaps between draw ranges.

Realtime packing selects UV and joint formats from the data. Read the packed layout when
creating input bindings. Skin weights sum to 255, vertex padding is deterministic and index
buffers are four-byte aligned. A runtime pack plan snapshots its input.

The runtime loader rebuilds existing sidecars on first use after a bake-version change and writes cache
v5 with an external-buffer dependency table. Standalone readers accept v1 through v5. Direct migration from v3 adds padding to odd-length
UINT16 buffers and preserves the logical draw count. [Wire format](../runtime-geometry-cache-format.md)


Runtime sidecars now use the full realtime pipeline, including welding, crease normals and vertex-cache optimization. Realtime layouts align vertices to four bytes. A position, packed normal and in-range UV occupy 20 bytes. Both packing entry points use the same normal encoding. Meshlets expose read-only local topology views and morph targets expose read-only delta views.
[Performance measurements](../performance-profile.md)
