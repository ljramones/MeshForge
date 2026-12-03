# MeshForge benchmarks on Apple M4 Max

Measured December 3, 2026 on macOS 27.0.1, arm64, with Temurin 25.0.4, native Metal and MoltenVK from Vulkan SDK 1.4.341.0. MeshForge ran on its own for the CPU measurements. The GPU runs used the same MeshForge import, processing, packing and cache code. The current backend tables use MeshForge `4df60ca` and the 1.15.0-based DynamisGPU integration at `b7e66bb`. The original full CPU survey used MeshForge `de15a30`.

## Time to a usable mesh

Each cell is the median measured time per asset in **milliseconds**. The CPU endpoint is a fully materialized packed payload in host memory. Both GPU endpoints also include plan preparation, staging, transfer into device-private vertex/index buffers, and waiting for completion. Borrowing shares the source bytes during upload. A snapshot owns a copy so the source workspace can be reused. Device setup and resource release are outside the timer.

### Warm geometry cache

| Fixture | Packed MB | CPU | Vulkan borrowed | Metal borrowed | Vulkan snapshot | Metal snapshot |
|---|---:|---:|---:|---:|---:|---:|
| beast | 0.90 | 0.189 | 0.447 | 0.489 | 0.525 | 0.482 |
| cow | 0.08 | 0.074 | 0.310 | 0.337 | 0.335 | 0.308 |
| lucy | 1.40 | 0.261 | 0.454 | 0.517 | 0.533 | 0.531 |
| nefertiti | 1.40 | 0.258 | 0.468 | 0.493 | 0.506 | 0.619 |
| RevitHouse | 24.82 | 4.884 | 5.731 | 5.728 | 6.116 | 6.047 |
| stanford-bunny | 0.99 | 0.202 | 0.479 | 0.474 | 0.486 | 0.441 |
| suzanne | 0.01 | 0.031 | 0.222 | 0.226 | 0.227 | 0.210 |
| teapot | 0.10 | 0.043 | 0.243 | 0.251 | 0.223 | 0.223 |
| xyzrgb_dragon | 5.00 | 0.818 | 1.082 | 1.184 | 1.177 | 1.218 |

### Forced OBJ rebuild

Each sample imports the OBJ, runs `Pipelines.realtimeFast`, packs the mesh, and rewrites its cache file. The OS file cache is warm. The GPU columns also include the completed upload. Cache rebuilds and GPU uploads ran in the same timed invocation.

| Fixture | Packed MB | CPU | Vulkan borrowed | Metal borrowed | Vulkan snapshot | Metal snapshot |
|---|---:|---:|---:|---:|---:|---:|
| beast | 0.90 | 4.880 | 5.954 | 5.959 | 5.464 | 5.540 |
| cow | 0.08 | 0.755 | 1.200 | 1.383 | 1.097 | 1.078 |
| lucy | 1.40 | 8.295 | 9.274 | 9.503 | 8.648 | 9.009 |
| nefertiti | 1.40 | 7.412 | 8.439 | 8.372 | 7.806 | 7.935 |
| RevitHouse | 24.82 | 89.924 | 91.954 | 93.461 | 90.598 | 91.575 |
| stanford-bunny | 0.99 | 4.977 | 6.073 | 6.039 | 5.590 | 5.478 |
| suzanne | 0.01 | 0.370 | 0.798 | 0.676 | 0.626 | 0.661 |
| teapot | 0.10 | 0.700 | 1.046 | 1.025 | 0.902 | 0.925 |
| xyzrgb_dragon | 5.00 | 20.059 | 21.762 | 22.395 | 20.365 | 21.201 |

There were two independent JVMs per configuration. Each ran 12 warmups and 30 measured cache hits, or three warmups and nine measured rebuilds, per fixture. The second fork reversed configuration and source order. All 3,510 samples used identical packed sizes and SHA-256 hashes across modes for each fixture. Performance runs held the host benchmark lock. The per-stage median and p95 table includes load, plan, and upload times. [Per-stage results](https://github.com/ljramones/DynamicGPU/blob/b7e66bb/docs/evidence/meshforge-upload/m4max-retired-backends-summary.csv) · [Paired raw samples](https://github.com/ljramones/DynamicGPU/blob/b7e66bb/docs/evidence/meshforge-upload/m4max-retired-backends.csv.gz)

## Metal staging and backend differences

RevitHouse has a 19,874,880-byte vertex buffer and a 4,945,428-byte index buffer. The initial Metal path allocated a new dedicated staging buffer and a new private destination on each large upload. Retaining staging in the executor lowered median cache-hit **upload** time from 3.227 ms to 1.819 ms. Vulkan took 1.327 ms. Vulkan also reuses retired device-local allocations. The first implementation still created a dedicated destination above 16 MiB. The production executor now retains a released destination within its configured limit.

In the allocation probe, raising the vertex buffer from 16 MiB to 16 MiB + 256 bytes changed the initial native allocation count from zero to 80 per 40 uploads. With staging retained, the larger case used 40. Both versions held the index payload, input contents, driver, and device constant. Native readback checked a six-byte index payload, its alignment padding, and the offsets used to bind pooled Metal buffers. [Allocation probe and fork results](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-metal-allocations.csv) · [Initial backend run](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-before-staging-reuse.csv.gz)

### Initial destination reuse experiment

To isolate allocation from file I/O and GPU API choice, the probe prepared one plan and interleaved three blocking uploads of those same bytes. Both Metal cases used the production executor, the same device, queue and staging buffers. A device wrapper changed only the allocation of the private destinations. It could safely reuse them because each previous upload and resource release had finished and the benchmark issued no draws. Vulkan used its optimized executor. There were two JVMs, 24 warmup rounds and 60 measured rounds per fixture per JVM. Timings below are median milliseconds, through upload completion.

| Packed mesh | Metal | Metal with reused destination | Vulkan | Metal native allocations across 120 uploads |
|---|---:|---:|---:|---:|
| lucy.obj | 0.215 | 0.210 | 0.244 | 0 → 0 |
| xyzrgb_dragon.obj | 0.279 | 0.273 | 0.316 | 0 → 0 |
| RevitHouse.obj | 1.225 | 0.769 | 0.838 | 120 → 0 |

The ranking reversed on RevitHouse when both backends reused destinations. The smaller meshes already fit in Metal's ordinary pool. Their allocations stayed at zero and explicit destination reuse changed their timings by only a few microseconds. This experiment explains the observed difference for these uploads. A scene that retains many live meshes needs a separate destination for each simultaneously resident geometry payload. [Control harness](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/MetalDestinationControl.java) · [Per-upload measurements](https://github.com/ljramones/DynamicGPU/blob/ee1e458/docs/evidence/meshforge-upload/m4max-metal-destination-control.csv.gz)

### Production destination reuse

The default Metal executor can retain one released private vertex buffer and one released private index buffer, up to 64 MiB each. A later upload can reuse the same allocation for an equal or smaller payload. The renderer closes each resource after its final draw completes. Other live meshes retain their own bytes. Hardware readback verified that a live mesh survives both reuse of another mesh's buffer and closure of the executor.

These medians compare the shipped Metal executor with its retention limit set to zero, the same executor with its default settings, and the optimized Vulkan executor. Each timed upload completed before the next began, with the plan already in memory. Two forks contributed 120 timed uploads per fixture and configuration.

| Mesh | Metal, retention disabled (ms) | Metal, default (ms) | Vulkan (ms) | New native Metal allocations, disabled → default |
|---|---:|---:|---:|---:|
| Lucy | 0.194 | 0.196 | 0.235 | 0 → 0 |
| Dragon | 0.268 | 0.270 | 0.320 | 0 → 0 |
| RevitHouse | 1.302 | 0.833 | 0.906 | 120 → 0 |

On RevitHouse, borrowed cache-hit activation including I/O measured 5.728 ms on Metal and 5.731 ms on Vulkan. Their upload stages took 1.370 and 1.374 ms, respectively. Differences of this size do not establish an end-to-end winner. [Production comparison and reproduction](https://github.com/ljramones/DynamicGPU/blob/b7e66bb/docs/meshforge-upload.md#destination-reuse-on-metal) · [Per-upload measurements](https://github.com/ljramones/DynamicGPU/blob/b7e66bb/docs/evidence/meshforge-upload/m4max-production-destinations.csv.gz)

For an area made of repeated entities, these times apply when **new geometry becomes resident**. An instance can reuse an already uploaded mesh. Draw time, frame rate, GPU terrain generation, and scene-wide instancing were outside this measurement. The Vulkan meshlet rendering smoke test reported that this MoltenVK device lacks `VK_EXT_mesh_shader`.

## CPU benchmark coverage

The forked JMH run executed **301 parameter/mode cases across all 34 methods** in the core and loader modules. This included mesh operations, packing, pipeline scaling, vertex-cache optimization, Vectrix hot paths and meshopt decoding. All of these benchmarks run CPU implementations. They used one thread and one fork per case, two 250 ms warmup iterations, and three 400 ms measurement iterations. The CSV retains the JMH unit and declared mode for each case. [Full JMH results](benchmarks/2026-12-03/jmh.csv)

The separate gate runs two forks, five warmup iterations and ten measurements per fork. The initial run found one regression. `MeshPackerBenchmark.packRealtime` took 1.707 ms/op against a 1.242 ms/op baseline and a 1.490 ms/op limit. The packer now transfers its freshly generated vertex and meshlet descriptor buffers directly into the result and bulk-writes 32-bit indices. Application-supplied buffers passed to the public constructors are still snapshotted. After these changes `packRealtime` measured **1.243 ms/op** and **all five checks passed** at their original thresholds. [Original gate](benchmarks/2026-12-03/performance-gate.csv) · [Gate after the fix](benchmarks/2026-12-03/performance-gate-after-fix.csv)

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
