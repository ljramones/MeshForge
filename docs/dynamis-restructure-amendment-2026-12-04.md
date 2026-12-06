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

The owner set the following order on 2026-12-06. Chunk 1, L2, B20/N0, L3 and Phase 12 have landed.
NNJava #10 closes N1 with the ordinary copy-on-write fix. The three recording probes and the
page-preparation proposal are parked in [NNJava #11](https://github.com/ljramones/NNJava/issues/11).

Each row gives the order within one session. The two sessions proceed in parallel.

| Session | Order | Work | Dependency or review point |
|---|---:|---|---|
| Codex 1 | 1 | MeshForge Milestone A, measurement and simplification | Publish the verified MeshForge preview in A4. Owner review follows the A5 Sponza showcase with a published DynamisTexture bundle. [Milestone A work order](meshforge-milestone-a-work-order.md) |
| Codex 1 | 2 | Milestone B, scale architecture | Requires A and Phase 13. Confirm with the owner that Codex 2's P2/P3 edits to existing core and ops code have merged before opening ARCH-1. Publish MeshForge 2.0.0 after B. |
| Codex 1 | 3 | G3 and the GPU meshlet culling kernel | Verify Metal and Vulkan culling parity. |
| Codex 1 | 4 | Milestone C, then D's STRM-1 and STRM-3–5 | Build the cluster hierarchy and streaming pages. Consume the shared codec from P4. |
| Codex 2 | P1 | Restructure Phase 13, DynamisGltf | Publish DynamisGltf 1.0.0. Keep MeshForge's public loader API stable for A. |
| Codex 2 | P2–P3 | Milestone E, normal weighting, MikkTSpace, skin weights and bounds for deforming meshes | Coordinate the edits to existing core and ops code before ARCH-1. |
| Codex 2 | P4–P5 | D's codec (STRM-2) and compressed glTF (ING-1), then track review | Publish the codec with DynamisGltf 1.1.0 and report P1–P4. |

Codex 1 uses `milestone/*` and publishes MeshForge releases. Codex 2 uses `track/*`
and publishes DynamisGltf releases. At the final rebase on main, each session sets any
required bake and MGI version increments and refreshes the affected goldens. MGI chunk
IDs start at `0x1200` for Codex 1 and `0x1300` for Codex 2. Both sessions use the
same bounded benchmark lock. The parallel work order sets file ownership and the ARCH-1 handoff.
[Coordination between sessions](meshforge-parallel-track-work-order.md#coordination-between-the-two-sessions)

G2's CI lock-wait item remains active. The rest of G2, Phases 14 and 15, the engine-wide parts of
Phase 16 and the Dynamis 1.0 platform release are on hold.

## Releases

### DynamisGPU 1.17.0 and its consumers (immediately after G1)

Cut 1.17.0 from DynamisGPU `main` immediately after G1, before any Phase 9 or Phase 11 GPU change.
Build the post-G1 connector against the published MeshForge 1.3.0 `RuntimeGeometryPayload` API.
Publish the verified bundle. It includes the MeshForge 1.3.0
connector work already on `main` (11 commits past 1.16.0), the G1 correctness fixes, validation in CI,
and removal of the archived evidence. The connector maps `UNORM16X2`, accepts padded index buffers
and uses Vectrix 4.1. The storage-identity query adds public API, making this a minor release.

The published 1.16.0 connector predates MeshForge 1.3.0's `UNORM16x2` format. Review finding 1 can
silently corrupt numerical results when distinct buffers share a descriptor.

Immediately after publication, upgrade these five consumers and pin the verified bundle SHA-256 in CI.
Continue with Phases 9–11 once those upgrades land.

| Consumers | Change |
|---|---|
| DynamisSky, DynamisTerrain, DynamisPhysics, DynamisVFX | Upgrade DynamisGPU from 1.16.0 to 1.17.0. |
| NNJava | Upgrade from 1.14.1 to 1.17.0, including `nnjava-gguf-metal`. Replace its local `1.15.0-step12-SNAPSHOT` pin so every NNJava module builds from release bundles. |

### MeshForge 2.0.0-alpha.N and DynamisGPU 1.17.x hotfixes

Publish a verified MeshForge `2.0.0-alpha.N` GitHub pre-release whenever a consumer PR needs
unreleased MeshForge API. Apply full release verification and pin the bundle SHA-256 in consumer CI.
The first preview comes in Phase 11 so the DynamisGPU `PackedMesh` and `PackedMeshView` connector
builds entirely from release bundles.

Once DynamisGPU `main` consumes MeshForge previews, cut the 1.17.x hotfix release branch from
`v1.17.0`. Build hotfixes on that branch against published MeshForge 1.3.0.

### DynamisGPU previews for NNJava

NNJava pins the verified DynamisGPU 2.0.0-alpha.4 bundle. This concludes the NNJava preview releases.

### Coordinated platform release (Phase 16, on hold)

MeshForge 2.0.0 ships after Milestone B. For the deferred engine-wide release, the following plan applies.

When engine-wide work resumes, prepare these releases as GitHub drafts. Verify them against the BOM together with the MeshForge 2.0.0 bundle published after Milestone B.

| Component | Release contents |
|---|---|
| DynamisGPU 2.0.0 | ML primitives moved to NNJava, `dynamis-gpu-kernels`, one Vulkan stack, a backend-neutral API module, device profiles, the reusable GPU CI workflow and the G2 fixes |
| NNJava | Its first release built on DynamisGPU 2.0.0 |
| Other restructured libraries | A release of every library changed by the restructure |
| `dynamis-bom` | Its first release, with the platform number **Dynamis 1.0**, pinning each library's own version and verified bundle SHA-256 |

Stop for a single owner review before publishing any member of the set. After Dynamis 1.0,
DynamisGPU roadmap milestones R1–R5 ship as 2.x minor releases.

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
| Routing by device | DynamisGPU supplies the public, tested fingerprint and exact-match lookup in B20. NNJava registers the routing data for its kernels. |
| Reproducible mode | `KitOptions` |
| Element types and conversions (F16, BF16, int8) | DynamisGPU |
| General algorithms (scan, reduce, gather, elementwise, cast) | `dynamis-gpu-kernels` |

**Device profiles in B20.** A fingerprint contains the reported backend, core count, subgroup size range, maximum group threads, group-shared bytes and shader features. Each kernel library registers typed routing data against exact fingerprints. A miss uses its portable baseline. Every selectable route checks its hardware requirements. The fused Q4_K up/gate dispatch also requires profile opt-in.

Replace the attention and GEMM name checks in DynamisGPU while its Apple jobs cover them. Compare the selected algorithms and compiled pipelines for the shape and decode sweeps and attention decode and staging against the pre-change tables on Metal, MoltenVK and lavapipe. The tables must match. Both repositories enforce the production adapter-name comparison guard in CI and permit diagnostic logging. The measured ML routing data moves to NNJava with its kernels.

**N0, NNJava's integration:**
- Starting from Chunk 1's DynamisGPU 1.17.0 upgrade, `nnjava-backend-vectrix-gpu` and the rest of
  NNJava adopt the verified Chunk 2 pre-release when they need L3's `dynamis-gpu-kernels`.
- **CI:** NNJava calls DynamisGPU's reusable GPU workflow (lavapipe, Metal and MoltenVK, with validation
  layers) instead of defining its own jobs. Publish that workflow in DynamisGPU as part of this step, ahead
  of the rest of G3.
  - **Owner action, before N0:** register the self-hosted Mac runner for the NNJava repository.
  - Keep DynamisGPU's attention fidelity and dispatch checks active until the NNJava Apple job passes. Stop and report if the move reaches the handoff first.
  - Both runners serialize their timings on one host-wide lock independent of account and temporary directory. NNJava uses the reusable workflow's lock script once the workflow is in use.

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

Measure compact and staged attention on Metal and MoltenVK at 512, 1,024, 2,048, 4,096 and 8,192 tokens in fresh JVMs under the shared lock. Register the consistent winners by backend, kernel and size range as NNJava profile data. Remove a staged variant that never wins. Update the dispatch assertions and primitive documentation with the measurements.

Rename the NNJava GPU adapter artifact to `nnjava-backend-gpu`. Update the reactor, BOM, release inventory, examples, tools and documentation together.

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
  - give `with-benchmark-lock.py` a maximum wait well inside the CI job timeout. On expiry it must fail with the PID and command holding the lock, leaving time for CI to record the failure;
  - measure conformance with and without the lock to determine which steps require exclusive access. Hold it only for the measurements that need it. CI must enforce this independently of the local retry monitor;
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

## GPU meshlet culling kernel (after MeshForge 2.0.0)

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
- **Device profiles:** B20 delivers the minimal public fingerprint and lookup API and migrates the ML routes, including the measured M4 Max data that NNJava owns. G3 applies that API to the remaining device-specific routing in the consolidated GPU stack.
  - DynamisGPU publishes its GPU CI (lavapipe, Metal and MoltenVK, with validation layers) as a reusable
    workflow, which NNJava calls.
- **Hygiene:**
  - remove the Sonatype deploy from `deploy.sh` and the `install` from `build.sh`;
  - move probes into `dynamis-gpu-bench`;
  - update `AGENTS.md`.

## After the restructure

- DynamisGPU follows [its roadmap](../../DynamisGPU/docs/dynamisgpu-roadmap.md) (in the DynamisGPU repository).
- NNJava's missing ML operations, from the library review's list, become NNJava's backlog.
