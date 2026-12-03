# Runtime Geometry Cache Lifecycle Policy

## Goal

Define stable placement, validation, and rebuild behavior for `.mfgc` runtime geometry caches.

## Placement Policy

Default cache location is a sidecar file next to the source asset:

```text
models/lucy.obj
models/lucy.obj.mfgc
```

Policy helper:

- `RuntimeGeometryCachePolicy.sidecarPathFor(sourceAsset)`

Optional override:

- tools/benchmarks may pass an explicit cache directory.

## Validation Rules

Cache is accepted only when all checks pass:

- magic matches (`MFGC`)
- version matches supported reader version
- endianness is supported
- flags are supported and consistent with payload
- layout hash matches decoded layout metadata
- byte counts agree with the layout, indices and submesh ranges fit the geometry, and the CRC32C matches

Validation implementation:

- `RuntimeGeometryCacheIO.read(...)`

## Rebuild Triggers

Rebuild when any condition is true:

- forced rebuild requested
- cache file missing
- source size or modification time differs from the recorded value, including an older timestamp
- bake version, loader-registry identity or prep operations differ
- the stored packing fingerprint is missing or differs from the requested pack specification
- cache validation fails (header/flags/hash/corruption mismatch)

Policy helper:

- `RuntimeGeometryCachePolicy.shouldRebuild(source, cache, forceRebuild)`

## Lifecycle Flow

```text
load(asset):
    cache = sidecarPathFor(asset)
    if shouldRebuild(asset, cache, forceRebuild):
        rebuild cache from source import path
    else:
        try read cache
        if read fails:
            rebuild cache from source import path
```

Canonical integration utility:

- `RuntimeGeometryLoader.load(...)`
- `RuntimeGeometryLoader.load(source, forceRebuild)`
- `RuntimeGeometryLoader.prebuild(...)`

## Writing Policy (Current)

- cache write is synchronous after successful source import + runtime prep + planned pack
- the writer flushes and forces the temporary file before replacing the destination, using an atomic move where supported
- on POSIX systems the writer requests mode 0644, subject to the process umask
- if persistence fails, `load` logs a warning and returns the rebuilt geometry. `prebuild` reports the write failure
- built-in registries have stable identities. A custom `MeshLoaders.Builder.build()` gets an instance-specific identity. Use `build("application-importers/2")` to reuse its cache across processes, and change the identity when importer behaviour changes.

## Future Extensions

- cache placement variants (hashed cache roots)
- async/background cache generation
- offline bake pipeline integration
- stale cache cleanup policy
