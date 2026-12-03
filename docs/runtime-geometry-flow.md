# Runtime geometry and optional GPU uploads

## Standalone MeshForge

Depend on `org.dynamisengine:meshforge:1.1.0` for mesh creation, processing and packing. The
`meshforge-loader` module adds importers. The `meshforge-dynamisgpu` module provides
`RuntimeGeometryLoader`, the geometry cache, and backend-neutral payloads. Each works without
DynamisGPU or a graphics device.

```java
var loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtime());
RuntimeGeometryPayload payload = loader.load(assetPath).payload();
```

`load(assetPath)` reads the sidecar `.mfgc` if compatible, or imports, packs and caches the
source mesh. Tooling can call `prebuild(assetPath)` ahead of time. For an existing
`PackedMesh`, obtain the same payload type with `MeshForgeGpuBridge.payloadFromPackedMesh(packed)`.
`MeshForgeGpuBridge.buildUploadPlan(payload)` reports buffer sizes, bindings and draw ranges.

## Upload with DynamisGPU

The connector is developed on DynamisGPU's `feat/meshforge-upload` branch based on 1.15.0.
The published 1.15.0 bundle predates this artifact. To use the branch before its first release,
build it into a separate local Maven repository. From the DynamisGPU feature checkout, run the
following with JDK 25. Use the same Maven repository for your application build. [DynamisGPU connector branch](https://github.com/ljramones/DynamicGPU/tree/feat/meshforge-upload)

```sh
repo=$(mktemp -d)/repository
cp -R "$HOME/.m2/repository" "$repo"
mvn -Dmaven.repo.local="$repo" -Pmetal-native -pl dynamis-gpu-meshforge,dynamis-gpu-metal -am install
```

The example builds the macOS Metal backend. For Vulkan, select `dynamis-gpu-vulkan` in the module
list and omit `-Pmetal-native`. Use the same choice in the application's dependencies. The
connector brings in the MeshForge runtime payload and the DynamisGPU API transitively.

```xml
<dependency>
    <groupId>org.dynamisengine</groupId>
    <artifactId>dynamis-gpu-meshforge</artifactId>
    <version>1.15.0</version>
</dependency>
<dependency>
    <groupId>org.dynamisengine</groupId>
    <artifactId>dynamis-gpu-metal</artifactId>
    <version>1.15.0</version>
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
import org.dynamisengine.meshforge.gpu.RuntimeGeometryPayload;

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
