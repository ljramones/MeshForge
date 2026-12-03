# Unreleased changes

## Meshlets and standalone welding

The op and packer now share a material-aware builder. The default limits are 64 vertices and
124 triangles. Meshlets carry local topology and conservative sphere and cone bounds. GPU
consumers should use the new descriptor stride and offsets. Meshlet files use MGI 1.2, with
read support for earlier files. Bake version 3 invalidates older sidecars. The golden OBJ
still has CRC32C 1219283184 because it uses the ordinary realtime pack specification.
[GPU buffer layout](../meshforge-phase2-gpu-meshlet-visibility-foundation.md#clustered-meshlet-layout)

Direct welding leaves vertices with non-finite positions unwelded. Their values also stay out
of the grid width calculation used for finite vertices.

## Core geometry and runtime packing

Normal and tangent generation can increase vertex count at sharp creases and mirrored UVs.
Use the returned mesh. Welding keeps each vertex within tolerance of its representative and
removes collapsed triangles. Material-aware operations preserve gaps between draw ranges.

Realtime packing selects UV and joint formats from the data. Read the packed layout when
creating input bindings. Skin weights sum to 255, vertex padding is deterministic and index
buffers are four-byte aligned. A runtime pack plan snapshots its input.

The runtime loader rebuilds existing sidecars on first use after a bake-version change and writes cache
v4. Standalone readers accept v1 through v4. Direct migration from v3 adds padding to odd-length
UINT16 buffers and preserves the logical draw count. [Wire format](../runtime-geometry-cache-format.md)
