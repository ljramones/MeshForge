# Runtime Geometry Cache Format

**Superseded by Phase 12.** AssetPipeline cooks meshes to MGI 2.0. Content verifies and loads the packed mesh, and DynamisGPU uploads it. See [Cooked geometry](../API.md#cooked-geometry) and [Phase 12](dynamis-restructure-work-order.md#phase-12-one-cooked-geometry-format-audit-b5).

## Historical purpose

Define a MeshForge-native binary cache for runtime-ready geometry so cold loads can bypass text parsing and most prep work.

Original MFGC flow:

```text
OBJ/other source -> realtime prep -> planned pack -> PackedMesh -> cache file
cache file -> PackedMesh -> GpuGeometryUploadPlan
```

## Scope (Phase E2 prototype)

The prototype caches `PackedMesh` fields needed by `meshforge-runtime`:

- vertex payload bytes
- index payload bytes
- vertex layout metadata
- vertex/index counts + index type
- submesh ranges

Not yet cached in prototype:

- bounds
- compression

Bake version 9 stores top-left UVs for OBJ, PLY and textured OFF and generates tangents in that frame.
An earlier sidecar rebuilds on first use. The v5 wire layout, four-byte vertex alignment and PLY
color encoding carry forward. The pipeline key includes welding, conditional crease normals,
authored tangent repair or UV-based tangent generation, vertex-cache optimization and bounds.

## Binary Layout (v6)

Header fields, counts and material slots use Java data-stream big-endian order. The packed vertex and index payloads use little-endian order.

Header:

- `magic` (`MFGC`, 4 bytes)
- `version` (`uint32`, currently `6`)
- `endianness` (`uint8`, currently `1` = little-endian)
- `flags` (`uint32`)
- `layoutHash` (`uint64`, FNV-1a over stride + layout entries)
- `hasPackSpecHash` (one byte), followed by a 64-bit pack-spec fingerprint when present

Core:

- `vertexCount` (`uint32`)
- `indexCount` (`uint32`)
- `indexTypeOrdinal` (`int32`, `-1` for non-indexed)
- `strideBytes` (`uint32`)

Vertex layout entries:

- `entryCount` (`uint32`)
- repeated entries:
  - `semanticOrdinal` (`int32`)
  - `setIndex` (`uint32`)
  - `vertexFormatOrdinal` (`int32`)
  - `offsetBytes` (`uint32`)

Payloads:

- `vertexByteCount` (`uint32`)
- `vertexBytes` (`byte[]`)
- `indexByteCount` (`uint32`)
- `indexBytes` (`byte[]`, empty if non-indexed, zero-padded to a four-byte boundary)

Submeshes:

- `submeshCount` (`uint32`)
- repeated entries:
  - `firstIndex` (`uint32`)
  - `indexCount` (`uint32`)
  - material tag (one byte) with values 0 for absent, 1 for a modified UTF string, or 2 for a 32-bit integer glTF material slot

After the submeshes, versions 5 and 6 store a 32-bit external-buffer count. Each entry has a modified UTF
relative URI, signed 64-bit file size and modification time in epoch seconds (64 bits) plus
nanoseconds (32 bits). A 32-bit byte length follows the table and includes the count. The
reader can locate the table from the end of the file and check freshness without parsing glTF.

The fixed footer contains the source file size (signed 64 bits), modification time (epoch seconds
as signed 64 bits and nanoseconds as 32 bits), bake version (32 bits), and pipeline fingerprint
(64 bits). A final unsigned 32-bit CRC32C covers the entire preceding file, including both
payloads, the material bindings and the footer. A source size of −1 denotes a standalone payload
written by `RuntimeGeometryCacheIO.write`.

## Versioning

- Direct payload reads accept v1 through v6. The index byte count in v1–v3 excludes padding. In v4 it includes padding while the draw count stays in index elements. Runtime loads rebuild older versions and standalone payloads.
- Any incompatible layout change increments version.
- Reader should fail fast for unknown versions.

## Validation and Invalidation Rules

Cache read rejects and rebuilds on:

- magic mismatch
- version mismatch
- unsupported endianness
- unsupported flags
- layout hash mismatch (corruption/layout drift)
- payload truncation/corruption

Lifecycle policy (current prototype):

```text
if cache exists and validates:
    load cache
else:
    import source mesh
    run realtime prep + planned pack
    write cache
```

## Next-step extensions

- add optional bounds block
- add optional block compression

In version 6, the indexed flag follows the presence of an index binding, including an empty UINT16 stream. The logical index count excludes alignment padding.
