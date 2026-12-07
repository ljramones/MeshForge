# Work order: MeshForge Milestone B, scale architecture

Status: Issued 2026-12-06. Codex 1 starts B1 after the A4 review. Codex 2 starts P7 now. Ends with
MeshForge 2.0.0.

| | |
|---|---|
| Implementers | **Codex 1:** B1–B4. **Codex 2:** P7 and P8, tracked in the [parallel-track work order](meshforge-parallel-track-work-order.md). |
| Reviewer | Claude, against this document. The owner relays reports and replies. |
| Starting point | MeshForge `main` after A4 |
| Definitions | [AAA roadmap](meshforge-aaa-roadmap.md), section "B. Scale architecture", the performance targets, and decisions RD2 (storage) and RD7 (threading). This document sets the order, splits the work between the sessions and settles the open details. |

**Why now.** Milestone C builds the cluster hierarchy on top of the simplifier and the meshlet
builder, and runs both on many cluster groups in parallel. Milestone B establishes the packing boundary and threading model first.

## Rules

1. **Milestone A rules 1 and 3–9 apply:** measure against meshoptimizer, determinism, storage-neutral
   hot loops, attribution, guard values, format versions, and findings outside the phase.
   [Milestone A rules](meshforge-milestone-a-work-order.md#rules)
2. **Coordination:** the [coordination table](meshforge-parallel-track-work-order.md#coordination-between-the-two-sessions)
   binds both sessions. This milestone changes ownership in one place: Codex 2 owns `ops/weld`.
3. **Scope.** MeshForge only. No compatibility shims: callers are fixed in the same PR.
4. **Timing.**
   - Gates use the methods named in each phase.
   - Report each `meshopt-compare` ratio overall and for the large-mesh pairs (meshoptimizer over 5 ms).
   - The tracked rows (A1's simplifier outliers, the sloppy simplifier, small-mesh overdraw) use
     150 untimed calls on both sides before timing, as in A2's warm-up diagnostic. They are
     reported, not gated.
   - If a guard misses on code that is byte-identical to main, run alternating main controls in the same session. The row passes if the PR's mean is within 5% of main's. Rows whose code changed keep their absolute limits.
5. **Vector API.** Only where it measurably helps, with a scalar fallback. Output is byte-identical
   with it switched on and off.

## Order

| Step | Codex 1 | Codex 2 |
|---|---|---|
| Now | A4, then the A0–A4 review | P7: OPT-3. Merge before B1 opens. |
| 1 | B1: ARCH-1, storage | Develop P8 from main alongside the packer-only B1. |
| 2 | B2: ARCH-4, single thread | Merge P11, then P12, then P8 when ready. |
| 3 | B3: ARCH-2 for vertex cache, meshlets and simplification | P9 deferred until a consumer needs out-of-core processing |
| 4 | B4: MeshForge 2.0.0, after B1–B3 and P8 merge | — |

P8 changes code that B2 and B3 also touch only at the op boundary. Conflicts go by the
cross-session repair rule.

## Phase B1. Direct packing into caller storage (ARCH-1), Codex 1

The owner narrowed B1 on 2026-12-07 after the storage experiments. MeshData and geometry kernels keep primitive arrays and int sizes. The per-mesh limit is 2³¹−1 scalar elements per attribute. Off-heap segments serve as packing destinations now and as memory-mapped page boundaries in Milestone D. [RD2 evidence](performance-profile.md#b1-single-backing-experiments)

- Write packed streams directly from heap geometry into a caller-supplied memory segment.
- Match every byte of the ByteBuffer path, including padding and optional streams.
- Verify allocation on a caller-provided destination, retain the golden bake CRCs and pass every performance guard.

## Phase B2. Single-thread performance (ARCH-4), Codex 1

- **Gates** (roadmap): vertex-cache optimization and meshlet building each take at most 2×
  meshoptimizer's single-thread time on the baseline dragon, in the same `meshopt-compare` run.
- **Tracked rows:** report them with rule 4's warm-up.
- **Acceptance:** both gates; every guard value; determinism at 1, 2, 8 and 16 threads with TOOL-2.

## Phase B3. Parallel vertex cache, meshlets and simplification (ARCH-2), Codex 1

- **Threading** (RD7): the common `ForkJoinPool` by default, or an `Executor` the caller supplies.
- **Work split:** per draw, and per region within a large draw.
  - **Regions depend only on the input,** never on the thread count. One thread runs the same
    regions in order, so every thread count gives identical bytes.
  - **Below a size threshold, nothing changes.** The output is byte-identical to today's, and the
    golden CRCs hold. Pick the threshold and report it.
  - **Simplification by region** locks region borders, then runs a final pass across them.
- **Acceptance (roadmap):**
  - identical CRCs at 1, 2, 8 and all threads, with TOOL-2;
  - at least 3× speed-up for meshlets and for simplification on the full dragon with 8 or more
    threads;
  - wall-clock time with all cores at most meshoptimizer's single-thread time for both;
  - on the region path, simplification stays within A1's gates: geometric means at most 1.05× for
    worst-point and RMS Hausdorff, and topology totals at most 1.1×;
  - on the region path, meshlet counts stay within 1% of today's, with zero false culls.

## Phase B4. MeshForge 2.0.0, Codex 1

- **Release:** a GitHub bundle, built twice byte-identical, after B1–B3 and P8 merge.
- **Docs:** `docs/api.md`, the release notes with every breaking change and its replacement,
  `docs/performance-profile.md`, and the roadmap's status table.
- **Showcase:** it stays on its A4 pin until Milestone C gives it something new to show. Bistro
  waits until the owner asks for it.
- **Then stop for review.** The report gives the B1–B3 and P8 comparison tables, gates,
  determinism results and the bundle's SHA-256.

## Codex 2's phases

Codex 2 records these in the parallel-track work order's status table.

**P7. OPT-3: shadow index buffer and exact weld.** As issued on 2026-12-06:
- **What to build:** a position-only index buffer, against `generateShadowIndexBuffer`, and an
  exact weld that hashes raw bits, against `generateVertexRemap`.
- **Acceptance:**
  - unique-vertex counts identical to meshoptimizer's on the 14 acceptance meshes;
  - at most 2× its time, reported with rule 4's split.
- **Scope:**
  - operations only: no preset, packing or MGI changes, and no bake bump;
  - the comparison is a new `ShadowCompare.java`, registered in `run.sh`.
- **Merge:** before B1 opens.

**P8. ARCH-2 for weld, normals and tangents.** Started from main alongside the packer-only B1. Merge after P11 and P12.
- Same threading and region rules as B3. P8 and B3 share one executor runner in `ops/parallel` and one `MeshContext(Executor)` constructor. The second phase to merge adopts them at rebase. P8 also switches P12 hierarchy groups to the shared runner.
- **Acceptance:**
  - identical CRCs at 1, 2, 8 and all threads;
  - golden bake CRCs unchanged;
  - retain the single-thread gains for tolerance weld, exact weld, shadow indices and grid normals, and retain the MikkTSpace speed-up;
  - alternate changed JMH rows with pre-P8 main under the shared lock. Keep the published absolute guards and the five dragon guards;
  - 60° crease normals take at most 105% of matched main time on both bunny and dragon, with one processor and with the default pool;
  - use regions for each weld only where they beat that weld’s serial path. Each of the six operations takes at most its one-processor time at 16 processors;
  - report speed-up at 8 and 16 processors and the default-pool change against main.

**P9. ARCH-3 and the 100M-triangle target.** Deferred until a consumer needs out-of-core meshes.

## Status (each session updates its own rows in its phase's pull request)

| Phase | IDs | Session | PR | Merged | Notes |
|---|---|---|---|---|---|
| B1 | ARCH-1 | Codex 1 | [#45](https://github.com/ljramones/MeshForge/pull/45) | See linked merge record | Caller-supplied segment packing from primitive arrays. Bake 16 goldens, allocation check and all performance guards pass. [B1 results](performance-profile.md#b1-caller-supplied-packing) |
| B2 | ARCH-4 | Codex 1 | [#50](https://github.com/ljramones/MeshForge/pull/50) | See linked merge record | Both dragon ratios, TOOL-2 and the performance guards pass. [Measurements](performance-profile.md#b2-single-thread-vertex-cache-and-meshlets) |
| B3 | ARCH-2: vertex cache, meshlets, simplification | Codex 1 | | | |
| B4 | 2.0.0 | Codex 1 | | | |
| P7 | OPT-3 | Codex 2 | [#43](https://github.com/ljramones/MeshForge/pull/43) | See linked merge record | All 14 shadow index buffers and exact remaps match. Large-mesh ratios are 1.318× and 1.525×. [Measurements](performance-profile.md#p7-shadow-indices-and-exact-weld) |
| P8 | ARCH-2: weld, normals, tangents | Codex 2 | [#51](https://github.com/ljramones/MeshForge/pull/51) | | Rebased after B1, P11 and P12. Shared P12 runner verified. Restored main’s crease kernel and revised weld dispatch. [Final performance gates](performance-profile.md#crease-and-weld-rework) await a quiet host. |
| P9 | ARCH-3 | Codex 2 | — | Deferred | When a consumer needs it. |
