# Amendment 1 to the restructure work order

Status: Approved by the owner, 2026-12-04. It amends
[the restructure work order](dynamis-restructure-work-order.md) and
[the boundary audit](dynamis-boundary-audit-2026-12-04.md). Where they conflict, this document wins.

Source: the DynamisGPU library review (`DynamisGPU/docs/library-review-2026-12-04.md`, PR #11). It adds:
- a DynamisGPU stream (G0–G3);
- audit finding B20 and decision A10: DynamisGPU's ML kernels move to NNJava;
- an NNJava stream (N0–N1).

## B20. DynamisGPU's ML kernels belong to NNJava

- **Evidence:**
  - `dynamis-gpu-primitives` (attention, the GEMM family, quantized GEMM, the paged KV cache, GGUF blocks,
    sampler, optimizer, norms, RoPE, softmax and cross-entropy) is a dependency of NNJava only
    (`AI-extra/NeuralNetworks`). No engine repository uses it.
  - The same work accounts for the library review's "ugly" items:
    - kernels tuned to "Apple M4 Max" and Llama-3-8B;
    - about 186,000 lines of generated MSL;
    - the Loom research;
    - 92 MB of benchmark evidence from the 1.15 campaign.
  - Meanwhile, the kernels a GPU-driven renderer needs (sort, compaction, culling, HiZ occlusion,
    indirect-draw generation) are missing.
- **Owner:**
  - DynamisGPU's authority is engine GPU execution: device, command buffers, memory and staging, and
    compute dispatch.
  - Machine-learning kernels belong with the ML library.
- **Decision A10, approved:** move them to NNJava, which **uses DynamisGPU and must not duplicate any of
  it**. Only what has ML meaning, and works by delegating to DynamisGPU, moves. Everything it delegates to
  stays in DynamisGPU as public API that NNJava calls.

## Execution order (replaces the table in the work order)

| Chunk | Steps, in order | Review stop |
|---|---|---|
| 1 | D0 (done) → L1 → **G0** → **G1** → Phases 9, 10 and 11 | After Phase 11 |
| 2 | L2 → **B20 move (with N0)** → L3 → **N1** → **G2** → Phases 12 and 13 → **GPU meshlet culling kernel** | After the culling kernel |
| 3 | Phases 14 and 15 → **G3** | After G3 |
| 4 | Phase 16, which now also releases NNJava and DynamisGPU | Before MeshForge 2.0.0 is published |

## G0. Finish everything on `main`

**Already done by the owner:**
- all DynamisGPU worktrees and the two run-output folders removed;
- 129 merged branches deleted across every in-scope repository;
- 12 unmerged branches archived as `archive/<name>` tags, then deleted;
- DynamisGPU's checkout is on `main`;
- MeshForge's remote URL corrected.

**Remaining:**
- Merge DynamisGPU PR #11 (the library review).
- Rebase the Dependabot PRs on `main`, then merge each one if green and close it otherwise. GitHub reports
  high-severity vulnerabilities on AssetPipeline, Physics and VFX. Leave LightEngine's PRs alone.
- **Evidence:**
  - Archive DynamisGPU's `docs/evidence` (92 MB) as one asset, with `SHA256SUMS`, on a release
    `evidence-1.15`.
  - Move `docs/benchmarks-1.15-step*.md` to `docs/history/` and point their links into the archive.
  - Update `CLAUDE.md` and `AGENTS.md`.
  - Delete the folder. Don't rewrite history.
- **Loom research:** move it out of DynamisGPU's `docs/` into NNJava, next to the existing
  `research/loom-step24` branch, or into the evidence archive if it duplicates that branch.
- Vectrix `feat/vectrix-4.1`: delete it if it's fully merged and nobody is working on it.

## G1. DynamisGPU correctness: review items 1–5, test first

1. **Buffer identity.** Add a storage-identity and overlap query to `GpuBuffer`, and fix `Norms`, `Rope`
   and `CrossEntropy`. Tests allocate two buffers from one shared descriptor.
2. **Validation layers in CI.**
   - `VK_LAYER_KHRONOS_validation`, with synchronization validation, in the lavapipe and MoltenVK jobs;
     `MTL_SHADER_VALIDATION` on Metal. A validation error fails the build.
   - Then fix the transfer queue: no `vkCmdResetQueryPool` on a transfer-only queue, and stage and access
     masks that match the queue.
3. **Ray tracing.** Move per-instance and per-region data off the `MemoryStack`. Test with 10,000
   instances and 5,000 regions.
4. **Upload executor.**
   - Never free or reuse staging memory or command buffers after a fence timeout.
   - Release leases under the lock, once the GPU has finished with them.
   - Don't destroy leased buffers on close.
5. **Replay.**
   - Validate replayed parameters and group counts against each kernel's bounds.
   - Add the missing group guard to `gemm_q4k_fused_up_gate`.
   - Report clamping instead of clamping silently.

## B20 move, with N0 (Chunk 2)

**Split rule:**
- **Moves to NNJava:** every class or kernel with ML meaning. That's the attention and GEMM families,
  quantization and GGUF, the KV cache, norms, RoPE, softmax, the sampler, embedding, cross-entropy, the
  optimizer, gradient clipping, and precision policy.
- **Stays in DynamisGPU:** general data-parallel algorithms with no ML meaning, such as scan, reduce,
  gather, elementwise, logic and cast. They join L3's kernels in one module, **`dynamis-gpu-kernels`**,
  which replaces the planned `dynamis-gpu-math`.
- **Process:** classify every class and kernel by reading it, and list the split in the PR. If something
  doesn't fit the rule, stop and report.

**The seam stays in DynamisGPU.** The ML kernels already call DynamisGPU's public API, and that API
stays where it is:
- the compute API: `GpuDevice`, `GpuCommandEncoder`, `GpuBuffer`, `GpuCapabilities`, `Access`,
  `GpuComputePipeline` and `Placement`;
- the kernel kit: `AccuracyContract`, `Checks`, `ParameterLayout`, `PipelineSet`, `Grid`, `StridedView`,
  `KitOptions` and `KernelLibrary`.

Moved code keeps calling it unchanged. If moved code needs something DynamisGPU doesn't export, make it
public, tested API in DynamisGPU. Never copy it into NNJava.

**What moves.** Only the ML kernels: their Slang sources and generated artifacts, the Java classes that
dispatch them, their manifests, conformance suites and benchmarks. They go into NNJava's new
`nnjava-gpu-primitives` module.

**No duplication.** NNJava must not contain any of these. It uses DynamisGPU's version:

| Facility | NNJava uses |
|---|---|
| Devices, queues, memory, dispatch, recording and replay | DynamisGPU's compute API |
| Kernel loading, manifests, parameter layout and checks | DynamisGPU's kernel kit |
| Shader compilation | `dynamis-gpu-shaders` as a build-time tool, not a copy |
| Test harness, mock device and conformance helpers | `dynamis-gpu-test`, in test scope |
| GPU CI setup (lavapipe, Metal, MoltenVK, validation layers) | A reusable workflow that DynamisGPU publishes and NNJava calls |
| Routing by device | DynamisGPU's device-profile API (G3). NNJava supplies routing *data* for its kernels; no adapter-name or model checks anywhere. |
| Reproducible mode | `KitOptions` |
| Element types and conversions (F16, BF16, int8) | DynamisGPU |
| General algorithms (scan, reduce, gather, elementwise, cast) | `dynamis-gpu-kernels` |

**N0, NNJava's integration:**
- `nnjava-backend-vectrix-gpu` and the rest of NNJava move from DynamisGPU 1.14.1 to the current
  DynamisGPU bundle, including L3's `dynamis-gpu-kernels`.
- **CI:** NNJava calls DynamisGPU's reusable GPU workflow (lavapipe, Metal and MoltenVK, with validation
  layers) instead of defining its own jobs. Publish that workflow in DynamisGPU as part of this step, ahead
  of the rest of G3.
  - **Owner action, before N0:** register the self-hosted Mac runner for the NNJava repository.
  - Until then, the Metal jobs are the only stop.

**Acceptance:**
- Every primitive conformance suite passes in NNJava on lavapipe, native Metal and MoltenVK, with the same
  test counts as before the move.
- DynamisGPU no longer contains any ML kernel or GGUF code.
- **NNJava duplicates nothing.** A guardrail script in NNJava fails CI if:
  - production code imports Vulkan, Metal or LWJGL;
  - it imports DynamisGPU packages that aren't exported;
  - it contains a class or kernel whose name or role matches DynamisGPU's compute API, kernel kit, shader
    build, test harness or general kernels.
- **DynamisGPU stays ML-free.** A matching guardrail fails DynamisGPU's CI if ML kernels or GGUF code come
  back.
- Both repositories build bundle-only.

## N1. NNJava kernel fixes, after the move: review items 6–9

6. **Fused decode.** It must handle long grouped-query contexts. Either lift the split cap or make
   `fusedSupports` reject those shapes. Test 64/8 heads at 128K keys.
7. **KV cache.** `PagedKvCache` writes enforce copy-on-write after `fork` and `truncate`.
8. **Reproducible mode.** It governs every attention path, including the matrix path, short decode and
   subgroup decode. Read the mode at one consistent time.
9. **Softmax NaN.** Behave the same on every device, matching the log-sum-exp contract.

## G2. DynamisGPU robustness: review items 10–14 that stay, plus the missing-list items (Chunk 2)

- **Metal:**
  - fills use `fillBuffer`;
  - macOS 13 and 14 get the fp-contract pragma, or the documented minimum becomes macOS 15;
  - fence waits stop accumulating event listeners;
  - a batch failure no longer leaks the batch.
- **Feature probe:** a failed probe no longer poisons the device.
- **Vulkan:**
  - unknown SPIR-V capabilities are refused;
  - the bindless code checks update-after-bind limits and features;
  - double frees, generation wrap and error-path leaks are fixed;
  - interop barrier documentation is added.
- **Kernel CI:**
  - compile every Metal kernel ahead of time in CI (an offline metallib), and measure the compile cost;
  - a pinned `slangc` runs the kernel-staleness rebuild on Linux PRs;
  - the source hash covers includes, `kernels.list` and `ShaderBuild`;
  - `KernelLibrary` verifies artifact hashes at load time.
- **Recovery and shutdown:**
  - only device loss is permanent;
  - configurable timeouts;
  - `vkDeviceWaitIdle` before close;
  - `VK_EXT_device_fault` diagnostics;
  - adapters matched by UUID.
- **Tests:**
  - early-return tests become skips;
  - padding is asserted;
  - shape fuzzing covers tails, strides and page boundaries.

## GPU meshlet culling kernel (end of Chunk 2)

This replaces the culling item in Phase 9.
- Meshlet frustum and backface-cone culling is a compute kernel in `dynamis-gpu-kernels`, on the compute
  runtime.
- Acceptance is as in Phase 9: it matches a CPU reference built on Vectrix `FrustumIntersection` over
  10,000 boxes, with zero false culls on the dragon, on Vulkan and Metal.
- The CPU-side meshlet "capabilities" are deleted in G3.

## G3. One DynamisGPU (Chunk 3)

- **One Vulkan stack:**
  - Delete the legacy half's LightEngine duplicates (`buffer/*`, the skinned and morph uniforms, the
    descriptor resources), and the swapchain and frame-sync code in the headless module.
  - Fold uploads into the compute runtime's driver SPI.
  - Delete the CPU meshlet, LOD and streaming capabilities.
  - Implement or delete the public stubs (`VulkanComputeCullingDispatch`, `VulkanFrameUniformCoordinator`,
    `OPTIMIZED_DEFERRED`).
  - The API module drops its Vulkan types and its second `GpuBuffer` interface.
- **Device profiles:** keyed on measured capabilities, replacing every adapter-name check.
  - It's a public API that other libraries supply routing data to. NNJava's measured M4 Max kernel
    choices become profile data through it.
  - DynamisGPU publishes its GPU CI (lavapipe, Metal and MoltenVK, with validation layers) as a reusable
    workflow, which NNJava calls.
- **Hygiene:**
  - remove the Sonatype deploy from `deploy.sh` and the `install` from `build.sh`;
  - move probes into `dynamis-gpu-bench`;
  - update `AGENTS.md`.

## After the restructure

- DynamisGPU follows [its roadmap](../../DynamisGPU/docs/dynamisgpu-roadmap.md) (in the DynamisGPU repository).
- NNJava's missing ML operations, from the library review's list, become NNJava's backlog.
