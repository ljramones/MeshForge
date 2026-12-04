# Runtime geometry and optional GPU uploads

## Standalone MeshForge

Depend on `org.dynamisengine:meshforge:1.3.0` for mesh creation, processing and packing. The
`meshforge-loader` module adds importers. The `meshforge-runtime` module provides
`RuntimeGeometryLoader`, the geometry cache, and backend-neutral payloads. Each works without
DynamisGPU or a graphics device.

```java
var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
RuntimeGeometryPayload payload = loader.load(assetPath).payload();
```

`load(assetPath)` reads the sidecar `.mfgc` if compatible, or imports, packs and caches the
source mesh. Tooling can call `prebuild(assetPath)` ahead of time. For an existing
`PackedMesh`, obtain the same payload type with `MeshForgeGpuBridge.payloadFromPackedMesh(packed)`.
`MeshForgeGpuBridge.buildUploadPlan(payload)` reports buffer sizes, bindings and draw ranges.

## Upload with DynamisGPU

MeshForge produces the same packed geometry for native Metal and Vulkan. DynamisGPU owns the single MeshForge connector and both upload executors. The application selects its device and backend. On Apple Silicon, select native Metal for the direct Apple path. Select Vulkan explicitly to exercise the Vulkan shaders and driver.

Install the Vectrix 4.1.0 and MeshForge 1.3.0 Maven bundles. Use a DynamisGPU connector
built against MeshForge 1.3.0 that maps `UNORM16x2` to `UNORM16X2` and draws the logical
index count from four-byte-aligned index buffers. The published
DynamisGPU 1.16.0 connector predates that mapping. Select a matching DynamisGPU backend.
[Bundle installation and upgrade notes](releases/1.3.0.md)

| Execution path | Application dependency alongside `dynamis-gpu-meshforge` | Runtime |
|---|---|---|
| Native Metal | `dynamis-gpu-metal` | Apple Silicon, with the arm64 Metal bridge included in the released JAR |
| Vulkan | `dynamis-gpu-vulkan` | A Vulkan device and loader. On macOS this path uses MoltenVK. |

For CPU-only geometry, use the standalone dependencies above. For GPU uploads, the connector brings in `meshforge-runtime` and the DynamisGPU API transitively. This example selects native Metal.

```xml
<dependency>
    <groupId>org.dynamisengine</groupId>
    <artifactId>dynamis-gpu-meshforge</artifactId>
    <version>${dynamisgpu.version}</version>
</dependency>
<dependency>
    <groupId>org.dynamisengine</groupId>
    <artifactId>dynamis-gpu-metal</artifactId>
    <version>${dynamisgpu.version}</version>
</dependency>
```

Given a `RuntimeGeometryPayload` and the renderer's `GpuUploadExecutor`, submit the payload through
the connector. Use `new MetalGpuUploadExecutor(device)` on the owner thread of an open native
Metal `GpuDevice`, or the existing `VulkanGpuUploadExecutor` on a Vulkan device. Metal uses a
pooled native buffer. Reuse the Metal executor across uploads. It retains staging and at most
one released dedicated destination per vertex or index stream, up to 64 MiB each by default.
Closing the executor frees these idle buffers. Bind each vertex or index buffer at its `offsetBytes()` within
`handle().value()`. The renderer owns the returned resource and closes it after its last GPU draw
completes. Both backends use the same MeshForge plan adapter.

```java
import org.dynamisengine.gpu.api.error.GpuException;
import org.dynamisengine.gpu.api.resource.GpuMeshResource;
import org.dynamisengine.gpu.api.upload.GpuUploadExecutor;
import org.dynamisengine.gpu.meshforge.MeshForgeRuntimePlanAdapter;
import org.dynamisengine.meshforge.runtime.RuntimeGeometryPayload;

static GpuMeshResource upload(RuntimeGeometryPayload payload, GpuUploadExecutor executor)
        throws GpuException {
    return executor.upload(MeshForgeRuntimePlanAdapter.borrowPlan(payload));
}
```

`borrowPlan` shares the packed bytes. Keep their contents stable until upload completion,
including time in an upload queue. Use `toApiPlan(payload)` for a snapshot when the packing
workspace needs to be reused immediately. Both methods assign shader locations in packed-layout
order and retain nonempty draw ranges in source order. Material bindings stay with the MeshForge
submeshes.


## Backend verification

DynamisGPU release CI runs native Metal shaders, geometry upload/readback and cross-backend tests on Apple hardware. It also runs Vulkan on Linux lavapipe and through MoltenVK on Apple hardware. Cross-backend tests compare results from separately executed implementations. Application-specific render passes require their own shader and image checks on each backend. [Apple GPU checks](https://github.com/ljramones/DynamicGPU/actions/runs/47190989140/job/144556137933) · [Linux Vulkan checks](https://github.com/ljramones/DynamicGPU/actions/runs/47190989140/job/144556137358)
