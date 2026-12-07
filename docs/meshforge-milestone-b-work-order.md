# Work order: MeshForge Milestone B, scale architecture

Status: Issued 2026-12-06. Codex 1 starts B1 after the A4 review. Codex 2 starts P7 now. Ends with
MeshForge 2.0.0.

| | |
|---|---|
| Implementers | **Codex 1:** B1–B4. **Codex 2:** P7–P9, tracked in the [parallel-track work order](meshforge-parallel-track-work-order.md). |
| Reviewer | Claude, against this document. The owner relays reports and replies. |
| Starting point | MeshForge `main` after A4 |
| Definitions | [AAA roadmap](meshforge-aaa-roadmap.md), section "B. Scale architecture", the performance targets, and decisions RD2 (storage) and RD7 (threading). This document sets the order, splits the work between the sessions and settles the open details. |

**Why now.** Milestone C builds the cluster hierarchy on top of the simplifier and the meshlet
builder, and runs both on many cluster groups in parallel. Storage and threading change everything
underneath, so they land first. 2.0.0 is the breaking release, so the API changes land here too.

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
5. **Vector API.** Only where it measurably helps, with a scalar fallback. Output is byte-identical
   with it switched on and off.

## Order

| Step | Codex 1 | Codex 2 |
|---|---|---|
| Now | A4, then the A0–A4 review | P7: OPT-3. Merge before B1 opens. |
| 1 | B1: ARCH-1, storage | Waits for B1. Report if idle. |
| 2 | B2: ARCH-4, single thread | P8: ARCH-2 for weld, normals and tangents |
| 3 | B3: ARCH-2 for vertex cache, meshlets and simplification | P9: ARCH-3, large meshes |
| 4 | B4: MeshForge 2.0.0, after B1–B3 and P7–P9 merge | — |

P8 and P9 change code that B2 and B3 also touch only at the op boundary. Conflicts go by the
cross-session repair rule.

## Phase B1. Attribute storage and zero-copy packing (ARCH-1), Codex 1

- **One storage abstraction** with heap and off-heap (`MemorySegment`) implementations. Sizes and
  offsets are `long` everywhere in the public API, including vertex counts, index counts and
  submesh ranges.
- **One kernel per op.** Each op has one implementation that runs on both storages, not a heap
  copy and an off-heap copy. Try heap-backed segments (`MemorySegment.ofArray`) first. Report
  whether that holds every guard value on heap storage. If it doesn't, stop and report with the
  profile before choosing another design.
- **Selection** (RD2): heap is the default below the Java array limit. Off-heap is used above it,
  or when the caller asks.
- **Lifetime:** off-heap storage takes a caller-supplied `Arena`. Convenience overloads use
  `Arena.ofAuto()`. No cleaners or finalizers.
- **Packing:** the packers write directly into a caller-supplied `MemorySegment`, such as a
  DynamisGPU staging buffer.
- **Formats:** bakes and MGI files don't change. If 64-bit sizes would require an MGI major
  version, stop and report first.
- **API:** `int[] indicesOrNull()`, `int vertexCount()` and similar accessors change or go. List
  every breaking change in `docs/releases/unreleased.md`.
- **Acceptance (roadmap):**
  - every existing test passes on both storages;
  - packing into a segment is byte-identical to the `ByteBuffer` path;
  - an allocation test shows no intermediate copies when packing;
  - every guard value holds on heap storage, and golden bake CRCs are unchanged.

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

- **Release:** a GitHub bundle, built twice byte-identical, after B1–B3 and P7–P9 merge.
- **Docs:** `docs/api.md`, the release notes with every breaking change and its replacement,
  `docs/performance-profile.md`, and the roadmap's status table.
- **Showcase:** it stays on its A4 pin until Milestone C gives it something new to show. Bistro
  waits until the owner asks for it.
- **Then stop for review.** The report gives the B1–B3 and P7–P9 comparison tables, gates,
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

**P8. ARCH-2 for weld, normals and tangents.** After B1 merges.
- Same threading and region rules as B3.
- **Acceptance:**
  - identical CRCs at 1, 2, 8 and all threads;
  - golden bake CRCs unchanged;
  - single-thread guard values hold;
  - the speed-up at 8 and all threads is reported.

**P9. ARCH-3: out-of-core processing and large meshes.** After B1 merges.
- **Loaders:** stream into off-heap storage.
- **Limits:** configurable, with defaults sized for 100M triangles.
- **Acceptance (roadmap):** full-resolution Lucy and the synthetic 100M-triangle mesh go through
  load, weld, normals, meshlets and pack under `-Xmx4g`, with deterministic output.
- **Other people's code:** if meshlets or packing fail at that scale, ask Codex 1 first, or make a
  minimal cross-session repair and name it in the report.

## Status (each session updates its own rows in its phase's pull request)

| Phase | IDs | Session | PR | Merged | Notes |
|---|---|---|---|---|---|
| B1 | ARCH-1 | Codex 1 | [#45](https://github.com/ljramones/MeshForge/pull/45) | Open | Heap-segment experiment stopped at the performance gate. Three JMH rows exceeded their limits. Both P7 operations retained exact native outputs on all 14 meshes. [Comparison and profile](performance-profile.md#b1-heap-segment-experiment) |
| B2 | ARCH-4 | Codex 1 | | | |
| B3 | ARCH-2: vertex cache, meshlets, simplification | Codex 1 | | | |
| B4 | 2.0.0 | Codex 1 | | | |
| P7 | OPT-3 | Codex 2 | [#43](https://github.com/ljramones/MeshForge/pull/43) | See linked merge record | All 14 shadow index buffers and exact remaps match. Large-mesh ratios are 1.318× and 1.525×. [Measurements](performance-profile.md#p7-shadow-indices-and-exact-weld) |
| P8 | ARCH-2: weld, normals, tangents | Codex 2 | | | |
| P9 | ARCH-3 | Codex 2 | | | |
