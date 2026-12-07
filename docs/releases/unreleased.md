# Unreleased changes

Mesh packers now write directly into caller-owned memory segments. Use `MeshPacker.packedByteSize(mesh, spec)` to size the staging region, then `MeshPacker.packInto(mesh, spec, destination)`. Working geometry uses primitive arrays with int sizes and a per-attribute limit of 2³¹−1 scalar elements per mesh. [API and lifetime](../../API.md#caller-supplied-packing-destinations)


The 2.0 preview through bake 16 is tagged. The release notes give its verified bundle, installation prerequisites and A0–A4 results. [MeshForge 2.0.0-alpha.3](2.0.0-alpha.3.md)
## Realtime draw order and meshlet locality

Bake 16 orders cache-optimized indexed draws to reduce overdraw, then preserves
each draw's material, winding and vertex attributes. Meshlet packing reorders
local triangles and renumbers local vertices by first use. Recook assets to pick
up the new order. The MGI revision remains 2.1.

| Packed realtime fixture | Bake 15 CRC32C | Bake 16 CRC32C |
|---|---:|---:|
| Golden OBJ | `c0356e37` | `c0356e37` |
| Sponza OBJ | `887b40d9` | `298b93cd` |
| Holodeck OBJ | `e3fe8c99` | `51736b8b` |
| SimpleSkin | `166a9b0f` | `166a9b0f` |
| RiggedSimple | `acabc4a2` | `b2fcc830` |

## Material-preserving LOD chains

Bake 15 adds opt-in index-only LODs to the realtime presets. MGI 2.1 stores their index
streams, draw ranges, simplifier, stall reason and accumulated error in an optional LOD
table. Existing 2.0 assets read with zero additional levels. The default OBJ bake CRC32C
remains `c0356e37`. [API and wire layout](../../API.md)


The latest stable release is [MeshForge 1.3.0](1.3.0.md).

Bake 10 regenerates tangents with a UV-scale-relative cutoff. Independent changes in U and V
units preserve the degeneracy test. A near-collinear UV face no longer contaminates a shared
vertex's tangent, and constant-U and collinear UVs keep their perpendicular fallback. Existing
runtime caches rebuild on first load. Regenerate cooked assets that need these corrected frames.

Bake 11 uses a bounds-relative weld tolerance in the full realtime preset. Its cache key
includes the operation identities and conditions from the executable plan. The unchanged
golden OBJ has CRC32C 2227128858. Pipelines return independent geometry. Callers handing
over editable input can use `MeshPipeline.runOwned`. Use `RealtimeOptions.builder()` for
the trusted fast preset and `MeshLoaders.defaults()` for built-in loaders. Custom registries
supply a stable identity to `build(String)`.

For the same source files, the full realtime weld produces these vertex counts.

| Asset | Loaded | Bake 10 after weld | Bake 11 after weld | Bake 10 final | Bake 11 final |
|---|---:|---:|---:|---:|---:|
| Sponza | 192,856 | 192,856 | 192,856 | 192,332 | 192,332 |
| RevitHouse | 1,242,180 | 249,283 | 248,384 | 326,052 | 325,341 |
| xyzrgb_dragon | 125,066 | 125,066 | 125,066 | 130,574 | 130,574 |
| BrainStem | 34,159 | 32,561 | 32,561 | 32,561 | 32,561 |

Bake 12 preserves an empty index array as an indexed draw with zero elements. Sidecar version 6 records that binding. The golden OBJ CRC32C is 2227128858. All packing entry points return the same meshlet and vertex streams. Workspace results borrow their data until the next pack.

Bake 13 uses MikkTSpace when realtime meshes have UVs and need tangents. It repairs
generated directions that fail the normal-plane check, preserving their handedness
and the MikkTSpace vertex splits. Use `Ops.mikkTangents()` for reference frames
and `Ops.tangents()` for the fast Lengyel generator. `Ops.normals(angle, weighting)`
accepts `AREA` (default), `ANGLE`, and `AREA_ANGLE`. The weighting enters the bake identity.

| Packed realtime fixture | Bake 12 CRC32C | Bake 13 CRC32C |
|---|---|---|
| Golden OBJ | `c0356e37` | `c0356e37` |
| Sponza OBJ | `fb3b086c` | `887b40d9` |
| Holodeck OBJ | `07175161` | `e3fe8c99` |
