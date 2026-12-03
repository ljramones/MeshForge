# MeshForge v1 Architecture Summary

## Overview

MeshForge v1 imports, processes, packs and caches runtime geometry. Applications can use the packed geometry directly or submit it through the optional DynamisGPU connector.

## Canonical Runtime Geometry Pipeline

```text
Asset (OBJ/GLTF/etc)
        |
        v
RuntimeGeometryLoader
        |
        +-- cache hit -> RuntimeGeometryPayload
        |
        +-- cache miss/stale
             import -> runtime prep -> pack -> cache write
        |
        v
RuntimeGeometryPayload
        |
        v
MeshForgeRuntimePlanAdapter (optional, in DynamisGPU)
        |
        v
GpuGeometryUploadPlan -> Metal or Vulkan upload executor -> GpuMeshResource
```

### Slow Path (Source Import)

Used when no valid `.mfgc` cache exists:

1. source mesh is loaded via `MeshLoaders`
2. runtime preprocessing runs (`Pipelines.realtimeFast`)
3. runtime packing is executed
4. runtime payload is cached
5. the loader returns the packed payload

### Fast Path (Cache Hit)

Used when a valid `.mfgc` cache exists:

1. runtime payload is loaded directly from cache
2. the loader returns the same payload type as a source import

This path is the preferred runtime ingestion path for low cold-load latency.

## Packing Doctrine

MeshForge uses a three-tier packing model:

- `pack(...)`: friendly, allocating, ergonomic API
- `packInto(...)`: runtime workspace path with lower allocation
- `packPlannedInto(...)`: repeated-runtime low-overhead path using a precomputed plan

This split allows tooling-friendly usage while preserving an engine-grade path for repeated scene/world construction.

## Runtime Geometry Cache

The runtime cache uses `.mfgc` sidecar files next to source assets by default:

```text
asset.obj
asset.mfgc
```

Validation checks include:

- magic/version compatibility
- endianness support
- header flags support
- layout hash consistency
- payload integrity (not truncated/corrupt)

Lifecycle behavior is load-or-build:

- valid cache -> load cache
- missing/stale/invalid cache -> rebuild from source and rewrite cache

Prebuild support is exposed through `RuntimeGeometryLoader.prebuild(...)` for CI, editor, and tooling cache warming workflows.

## MeshForge -> GPU Seam

`MeshForgeGpuBridge` exposes packed geometry as a `RuntimeGeometryPayload`. Its
`buildUploadPlan` method describes sizes and bindings for tools. The optional
`dynamis-gpu-meshforge` module maps the payload into the DynamisGPU upload API.
The Vulkan executor owns device allocation and transfer. [Dependencies and buffer lifetimes](runtime-geometry-flow.md)

## Canonical Engine Usage

```java
RuntimeGeometryLoader loader =
    new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtime());

RuntimeGeometryLoader.Result loaded = loader.load(assetPath);
RuntimeGeometryPayload payload = loaded.payload();

var plan = org.dynamisengine.gpu.meshforge.MeshForgeRuntimePlanAdapter.borrowPlan(payload);
var meshResource = executor.upload(plan); // The renderer closes this after its last GPU use.
```

Optional cache warmup:

```java
RuntimeGeometryLoader.PrebuildResult prebuilt = loader.prebuild(assetPath);
```

## Key Design Decisions

- Canonical runtime vertex layout is interleaved (ADR-0002).
- Runtime cache is a first-class path, not a benchmark-only feature.
- Planned packing is the preferred repeated-runtime path.
- MeshForge owns the geometry contract. DynamisGPU owns the optional connector.

## Out of Scope for v1

The following are intentionally deferred beyond MeshForge v1:

- meshlet/cluster generation
- chunked/partial runtime geometry streaming
- renderer-specific layout variants beyond the canonical contract

These are expected to be handled in later DynamisGPU/renderer phases on top of the stable MeshForge runtime geometry contracts.
