# MeshForge 1.x runtime geometry cache lifecycle

This page records the 1.x cache policy. The current pipeline stores cooked MGI. [Current geometry flow](runtime-geometry-flow.md)

## Goal

Define stable placement, validation, and rebuild behavior for `.mfgc` runtime geometry caches.

## Placement Policy

Default cache location is a sidecar file next to the source asset:

```text
models/lucy.obj
models/lucy.obj.mfgc
```

`RuntimeGeometryCachePolicy.shouldRebuild(source, cache, forceRebuild)` checks the force flag,
sidecar presence and format version, source size and mtime, and bake version. A `false` result
means those fields match. Only the configured loader checks the pipeline identity, pack-spec
fingerprint and payload integrity.

## Lifecycle Flow

`RuntimeGeometryLoader.load` reads the source metadata and computes the complete expected key.
When the cache passes validation it returns the cached payload. A forced rebuild, miss or
validation failure runs source import, realtime prep and packing, then writes the replacement.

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
