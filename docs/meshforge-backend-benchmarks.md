# MeshForge benchmarks on Apple M4 Max

Measured December 3, 2026 on macOS 27.0.1, arm64, with Temurin 25.0.4, native Metal and MoltenVK from Vulkan SDK 1.4.341.0. MeshForge ran on its own for the CPU measurements. The GPU runs used the same MeshForge import, processing, packing and cache code. The measurements use MeshForge core and loader revision `de15a30` and the 1.15.0-based DynamisGPU integration at `ee1e458`.

## Time to a usable mesh

Each cell is the median measured time per asset in **milliseconds**. The CPU endpoint is a fully materialized packed payload in host memory. Both GPU endpoints also include plan preparation, staging, transfer into device-private vertex/index buffers, and waiting for completion. Borrowing shares the source bytes during upload. A snapshot owns a copy so the source workspace can be reused. Device setup and resource release are outside the timer.

### Warm geometry cache

| Fixture | Packed MB | CPU | Vulkan borrowed | Metal borrowed | Vulkan snapshot | Metal snapshot |
|---|---:|---:|---:|---:|---:|---:|
| beast | 0.90 | 0.166 | 0.426 | 0.455 | 0.487 | 0.478 |
| cow | 0.08 | 0.071 | 0.309 | 0.310 | 0.308 | 0.308 |
| lucy | 1.40 | 0.221 | 0.468 | 0.482 | 0.555 | 0.518 |
| nefertiti | 1.40 | 0.214 | 0.462 | 0.462 | 0.524 | 0.590 |
| RevitHouse | 24.82 | 4.259 | 5.661 | 6.150 | 6.110 | 6.634 |
| stanford-bunny | 0.99 | 0.171 | 0.460 | 0.436 | 0.479 | 0.429 |
| suzanne | 0.01 | 0.031 | 0.215 | 0.201 | 0.213 | 0.203 |
| teapot | 0.10 | 0.044 | 0.230 | 0.239 | 0.230 | 0.226 |
| xyzrgb_dragon | 5.00 | 0.701 | 1.079 | 1.050 | 1.309 | 1.227 |

### Forced OBJ rebuild

Each sample imports the OBJ, runs `Pipelines.realtimeFast`, packs the mesh, and rewrites its cache file. The OS file cache is warm. The GPU columns also include the completed upload. Cache rebuilds and GPU uploads ran in the same timed invocation.

| Fixture | Packed MB | CPU | Vulkan borrowed | Metal borrowed | Vulkan snapshot | Metal snapshot |
|---|---:|---:|---:|---:|---:|---:|
| beast | 0.90 | 4.796 | 5.676 | 5.529 | 5.593 | 5.595 |
| cow | 0.08 | 0.689 | 0.995 | 0.954 | 1.127 | 1.061 |
| lucy | 1.40 | 8.043 | 8.803 | 8.930 | 8.849 | 8.861 |
| nefertiti | 1.40 | 7.168 | 7.955 | 7.985 | 7.994 | 8.046 |
| RevitHouse | 24.82 | 89.961 | 91.348 | 92.793 | 92.639 | 92.672 |
| stanford-bunny | 0.99 | 4.755 | 5.598 | 5.577 | 5.550 | 5.515 |
| suzanne | 0.01 | 0.381 | 0.683 | 0.624 | 0.662 | 0.651 |
| teapot | 0.10 | 0.686 | 0.896 | 0.972 | 0.923 | 1.000 |
| xyzrgb_dragon | 5.00 | 19.796 | 20.636 | 21.582 | 21.104 | 22.033 |

There were two independent JVMs per configuration. Each ran 12 warmups and 30 measured cache hits, or three warmups and nine measured rebuilds, per fixture. The second fork reversed configuration and source order. All 3,510 samples used identical packed sizes and SHA-256 hashes across modes for each fixture. Performance runs held the host benchmark lock. The per-stage median and p95 table includes load, plan, and upload times. [Per-stage results](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-backends-summary.csv) · [Paired raw samples](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-backends.csv.gz)

## Metal staging and backend differences

RevitHouse has a 19,874,880-byte vertex buffer and a 4,945,428-byte index buffer. The initial Metal path allocated a new dedicated staging buffer and a new private destination on each large upload. Retaining staging in the executor lowered median cache-hit **upload** time from 3.227 ms to 1.819 ms. Vulkan took 1.327 ms. Vulkan also reuses retired device-local allocations. The Metal allocator still creates a dedicated destination above 16 MiB.

In the allocation probe, raising the vertex buffer from 16 MiB to 16 MiB + 256 bytes changed the initial native allocation count from zero to 80 per 40 uploads. With staging retained, the larger case used 40. Both versions held the index payload, input contents, driver, and device constant. Native readback checked a six-byte index payload, its alignment padding, and the offsets used to bind pooled Metal buffers. [Allocation probe and fork results](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-metal-allocations.csv) · [Initial backend run](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-before-staging-reuse.csv.gz)

### Destination reuse control

To isolate allocation from file I/O and GPU API choice, the probe prepared one plan and interleaved three blocking uploads of those same bytes. Both Metal cases used the production executor, the same device, queue and staging buffers. A device wrapper changed only the allocation of the private destinations. It could safely reuse them because each previous upload and resource release had finished and the benchmark issued no draws. Vulkan used its optimized executor. There were two JVMs, 24 warmup rounds and 60 measured rounds per fixture per JVM. Timings below are median milliseconds, through upload completion.

| Packed mesh | Metal | Metal with reused destination | Vulkan | Metal native allocations across 120 uploads |
|---|---:|---:|---:|---:|
| lucy.obj | 0.215 | 0.210 | 0.244 | 0 → 0 |
| xyzrgb_dragon.obj | 0.279 | 0.273 | 0.316 | 0 → 0 |
| RevitHouse.obj | 1.225 | 0.769 | 0.838 | 120 → 0 |

The ranking reversed on RevitHouse when both backends reused destinations. The smaller meshes already fit in Metal's ordinary pool. Their allocations stayed at zero and explicit destination reuse changed their timings by only a few microseconds. This experiment explains the observed difference for these uploads. A scene that retains many live meshes needs a separate destination for each simultaneously resident geometry payload. [Control harness](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/MetalDestinationControl.java) · [Per-upload measurements](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-metal-destination-control.csv.gz)

For an area made of repeated entities, these times apply when **new geometry becomes resident**. An instance can reuse an already uploaded mesh. Draw time, frame rate, GPU terrain generation, and scene-wide instancing were outside this measurement. The Vulkan meshlet rendering smoke test reported that this MoltenVK device lacks `VK_EXT_mesh_shader`.

## CPU benchmark coverage

The forked JMH run executed **301 parameter/mode cases across all 34 methods** in the core and loader modules. This included mesh operations, packing, pipeline scaling, vertex-cache optimization, Vectrix hot paths and meshopt decoding. All of these benchmarks run CPU implementations. They used one thread and one fork per case, two 250 ms warmup iterations, and three 400 ms measurement iterations. The CSV retains the JMH unit and declared mode for each case. [Full JMH results](benchmarks/2026-12-03/jmh.csv)

The separate performance gate ran two forks, five warmup iterations and ten measurements per fork. Four of its five historical thresholds passed. `MeshPackerBenchmark.packRealtime` measured **1.707 ms/op**, 37.4% above its 1.242 ms/op baseline and above the 1.490 ms/op limit. This is a CPU packing regression against the gate. The numerical thresholds were preserved and the benchmark identifiers were updated to the current Java package. [Gate measurements](benchmarks/2026-12-03/performance-gate.csv)

All 14 fixture timing programs and the historical baseline harness use CPU-side processing. Their reports cover OBJ and MGI activation, cache building, planned and repeated packing, meshlet generation, frustum culling, and copy costs. The upload simulations in those programs measure host copies or queue scheduling. The backend tables above use real GPU executions. [Fixture timing reports](benchmarks/2026-12-03/fixture-timings.md)

DynamisGPU's Vulkan-specific ingestion harness exercised simple, optimized and deferred uploads. Its sustained suites covered 40 repeated, batch, overlap, push/pull and upload-manager scenarios. These runs exercise scheduling contracts specific to the Vulkan executor. [Vulkan scenario results](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-vulkan-scenarios.txt)

## Reproduction

Run core and loader JMH from MeshForge with JDK 25. Keep performance runs sequential.

```sh
JMH_WARMUP_ITER=2 JMH_MEASURE_ITER=3 ./scripts/run-jmh.sh \
  -w 250ms -r 400ms -t 1 -jvmArgsAppend '--enable-preview --add-modules jdk.incubator.vector -Xmx3g' \
  -rf csv -rff /tmp/meshforge-jmh.csv
```

The backend harness and both hardware implementations live in DynamisGPU. Build the feature checkout against the MeshForge version under test. Use `-Pmetal-native` to build the native Metal bridge, and set `VULKAN_SDK` and `VK_DRIVER_FILES` to the SDK and MoltenVK manifest. From DynamisGPU, run the following with `fixtures` pointing to MeshForge's `fixtures/baseline` directory.

```sh
mvn -pl dynamis-gpu-bench -am -Pmetal-native test
python3 scripts/with-benchmark-lock.py -- python3 scripts/benchmark-meshforge-backends.py "$fixtures" /tmp/backends.csv.gz
```

The optional GPU artifacts and experimental Vulkan renderer are source-built on the feature branch. [Integration instructions](runtime-geometry-flow.md)
