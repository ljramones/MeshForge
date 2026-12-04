# Mesh loader formats

`MeshLoaders.defaults()` dispatches OBJ, STL, PLY, OFF, glTF and GLB. The compatibility methods
`defaultsFast()`, `defaultsLegacy()` and `planned()` select the same registry.

| Format | Geometry imported |
|---|---|
| OBJ | Positions, normals, UVs, material ranges, relative indices and continued lines. Vertices split at distinct position/UV/normal tuples. |
| STL | ASCII or binary triangle lists. Path loading identifies binary files by their exact record length, including files with a `solid` binary header. |
| PLY | ASCII, binary little-endian and binary big-endian. Element and property declarations determine the layout. Positions, normals, UVs, colors and polygon indices are read by name. |
| OFF | Polygons with inline or separate counts. The `ST`, `C`, `N`, `4` and `n` prefixes describe texture coordinates, colors, normals, homogeneous coordinates and dimension. |
| glTF / GLB | Indexed and unindexed triangles, strips and fans, sparse and normalized accessors, quantized geometry, attribute sets, skinning attributes, morphs and material ranges. |

PLY checks `s/t`, `u/v`, `texture_u/texture_v` and `texture_s/texture_t` in order.
The first complete scalar pair becomes UV0. PLY, OBJ and OFF with the `ST` prefix store
`(u, 1 - v)` so their coordinates share glTF's top-left origin. A complete
`red/green/blue` triplet yields COLOR0 in F32x4 with optional `alpha` (default 1). Each integer
channel is divided by the positive maximum of its declared type and clamped to [0, 1].
Floating-point colors pass through. Unknown properties are skipped.

Polygon import preserves corner bindings and winding when triangulating concave faces.
GLB BIN chunks, base64 buffers and relative external buffers inside the asset directory are supported.
The glTF registry path bakes the default scene and reverses reflected triangle winding.
`GltfMeshLoader.loadMeshes(path, options)` returns mesh definitions in local coordinates.
Points and lines contribute to a per-load skipped-primitive count logged at DEBUG.

Files that declare `EXT_meshopt_compression` or `KHR_meshopt_compression` require preprocessing
with a conforming decoder. The loader checks required extensions and reports the file path on failure.

## Import limits and caches

`MeshLoadOptions.builder()` accepts `maxVertices`, `maxIndices` and `maxDecodedBytes`.
Defaults are 50 million vertices, 150 million indices and 2 GiB. Individual Java arrays and mappings
also obey the JVM's size limits. JSON nesting is limited to 64 containers.

Give custom registries a versioned identity with `build("my-importers/1")`. Change the identity
whenever the configuration can change imported geometry. The deprecated unnamed builder derives a
stable identity for named stateless loaders. Lambdas and configured instances get an isolated
identity when the caller omits one.

The runtime sidecar tracks the main asset and each external glTF buffer by URI, file size and modification time.

OBJ, OFF and PLY report zero-area polygons skipped during triangulation and fan fallbacks through
`MeshLoadOptions.builder().onPolygonReport(...)`. Authored triangle lists retain their original
corner count, including explicitly degenerate triangles counted separately in the report.
Boundary corners temporarily collapsed during ear selection are restored to preserve their UVs
and normals. Unindexed glTF triangles receive sequential indices and a drawable range.

## Planned formats

DAE, X3D, 3MF, WRL, USD variants, DXF, 3DS, Maya ASCII, STEP, IGES and FXML have placeholder
registrations that identify the format in the import error.
