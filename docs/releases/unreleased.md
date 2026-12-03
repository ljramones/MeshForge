# Unreleased changes

## Core geometry and runtime packing

Normal and tangent generation can increase vertex count at sharp creases and mirrored UVs.
Use the returned mesh. Welding keeps each vertex within tolerance of its representative and
removes collapsed triangles. Material-aware operations preserve gaps between draw ranges.

Realtime packing selects UV and joint formats from the data. Read the packed layout when
creating input bindings. Skin weights sum to 255, vertex padding is deterministic and index
buffers are four-byte aligned. A runtime pack plan snapshots its input.

The runtime loader rebuilds existing sidecars on first use with bake version 2 and writes cache
v4. Standalone readers accept v1 through v4. Direct migration from v3 adds padding to odd-length
UINT16 buffers and preserves the logical draw count. [Wire format](../runtime-geometry-cache-format.md)
