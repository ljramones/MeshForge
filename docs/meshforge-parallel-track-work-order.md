# Work order: MeshForge parallel track (second Codex session)

Status: Issued 2026-12-06. Starts now, alongside the [Milestone A work order](meshforge-milestone-a-work-order.md).

| | |
|---|---|
| Implementer | **Codex 2**, a second Codex session. Codex 1 keeps the critical path: Milestones A, B, C and the rest of D. |
| Reviewer | Claude, against this document. The owner relays reports and replies. |
| Starting point | MeshForge `main` at `a05ff52`. The DynamisGltf repository holds only its README. |
| Definitions | [AAA roadmap](meshforge-aaa-roadmap.md), sections "E. Content fidelity", STRM-2 and ING-1. [Restructure Phase 13](dynamis-restructure-work-order.md#phase-13-dynamisgltf-audit-n1-and-b6-plus-d5a). This document sets their order and settles the open details. |

**Why.** About a third of the remaining roadmap doesn't depend on the simplifier or on the
Milestone B storage rework. Running it in a second session shortens the path to an AAA MeshForge
from roughly 3–5 weeks to 2–3. The track covers:
- Phase 13, which Milestone B needs;
- the Milestone E content-fidelity items;
- the meshoptimizer-compatible codec, and compressed glTF loading on top of it.

## Rules

1. **Same rules as Milestone A:** its rules 1 and 3–8 apply. Measure against the reference;
   determinism; storage-neutral hot loops; attribution; guard values; format versions.
   [Milestone A rules](meshforge-milestone-a-work-order.md#rules)
2. **Scope.** MeshForge, DynamisGltf, Animis for Phase 13 only, and DynamisProving for P6.
   - Animis has uncommitted files the owner wants kept. Don't touch, stage or delete them, and
     list them in the Phase 13 report.
   - DynamisTexture is a separate stream.
3. **The coordination rules below bind both sessions.** Codex 1 follows them too.
4. **Outside the current phase.** Open an issue with the evidence for each finding outside the current phase. Fix it only if the phase cannot pass without it.

## Coordination between the two sessions

| Shared thing | Rule |
|---|---|
| **Branches** | Codex 1 uses `milestone/*` and Codex 2 uses `track/*`. Each rebases on `main` immediately before merging and merges only with green CI. |
| **Ownership** | Codex 1 owns `ops/simplify` (new), `ops/optimize`, the meshlet code, the packers, `tools/corpus` and `tools/benchmarks/meshopt-compare`. Codex 2 owns normals, tangents, skinning, morphs, bounds, the loaders, `ops/weld` and `ops/cluster`. To change a file the other session owns, ask the owner first. |
| **Cross-session repairs** | A change that breaks a file the other session owns fixes that file in the same PR, keeps the fix minimal, and names it in the report. |
| **P8 and B3 executors** | The first phase to merge supplies `MeshContext(Executor)` and the shared runner in `ops/parallel`. The second adopts both on rebase. P8 also migrates P12 hierarchy groups to that runner. |
| **Milestone B storage rework (ARCH-1)** | P7 merges before Codex 1 opens B1. If B1 starts first, pause P7. P8 develops from main alongside the packer-only B1 and merges after P11 and P12. P9 (ARCH-3) is deferred until a consumer needs it. Storage stays on primitive arrays. |
| **`Pipelines.BAKE_VERSION`** | Set it during the rebase just before merging: one more than the value on `main`. Never pick a number in advance. Whoever merges second also refreshes the golden bake CRCs. |
| **MGI** | The minor version is also set during the final rebase. Chunk IDs from `0x1200` are Codex 1's (LOD and clusters), and from `0x1300` are Codex 2's (animation and instancing). |
| **Shared files** | `perf/baseline.csv`, `docs/performance-profile.md` and `NOTICE` only gain rows or sections. Resolve conflicts by keeping both sides. |
| **Releases** | Only Codex 1 publishes MeshForge releases (A4, B's 2.0.0 and later). Codex 2's MeshForge changes ship in Codex 1's next release. Codex 2 publishes the DynamisGltf releases. |
| **Loader API** | During Phase 13, MeshForge's public loading API (`MeshLoaders` and the registry) keeps its shape, so the corpus tools and the Sponza showcase work without changes. |
| **The M4 Max** | Run every timing and any job expected to use more than about four cores for more than about a minute in the foreground through the shared, bounded benchmark-lock wrapper. This includes 16-thread determinism sweeps and corpus-wide hierarchy or meshlet runs. Run normal builds and tests directly. DynamisTexture is adopting the same rule. |
| **Reports** | Every report starts with the session's name ("Codex 1" or "Codex 2") and its current phase. |

## Phase P1. DynamisGltf (restructure Phase 13)

Do it as the restructure work order specifies:
- **Extract the reader** with its conformance tests, Khronos fixtures and hostile-input tests,
  with typed read-only access, and loading from a `Path`, a `ByteBuffer` or an `InputStream`.
- **MeshForge:** builds `MeshData` from DynamisGltf and deletes its own glTF reader. D5a's
  `ByteBuffer` and `InputStream` loading for OBJ, STL, PLY and OFF.
- **Animis:** `GltfAnimationLoader` uses DynamisGltf, and `GltfAccessorReader` and
  `GltfJsonHelper` are deleted.
- **Release:** DynamisGltf 1.0.0, as a bundle. MeshForge and Animis pin it.

Milestone B depends on this phase, so it goes first.

**Acceptance:**
- the restructure Phase 13 checks;
- the A0 corpus's glTF files (ToyCar, ABeautifulGame and Intel Sponza's glTF) load with
  identical `MeshData` CRCs before and after the extraction.

## Phase P2. Normals and MikkTSpace (NRM-1, TAN-1)

- **NRM-1** is as in the roadmap.
- **TAN-1:**
  - **Port:** MikkTSpace in Java, ported from the reference `mikktspace.c` (zlib-style license;
    keep its attribution in `NOTICE` and the file headers).
  - **Comparison tool:** `tools/benchmarks/mikk-compare` compiles the reference C locally. Native
    code stays in `tools/`, as with meshoptimizer.
  - **Realtime default:** it becomes the realtime default (RD8), with a bake bump. The Lengyel
    generator stays as the faster option. `Ops.mikkTangents()` returns the reference result.
    After splitting, the realtime presets repair only generated directions that fail validation.
    They project onto the normal plane and fall back to a perpendicular axis, preserving
    handedness and vertex splits. Report the number of repaired corners for each mesh.
- **Acceptance:**
  - the roadmap's checks: within 1e-4 of the reference C output, splits included, on the corpus;
    and at least 99.9% corner agreement on `NormalTangentMirrorTest`;
  - the Phase 5b tangent gate is re-baselined for MikkTSpace;
  - both generators get JMH rows.

## Phase P3. Skin weights and deforming bounds (ANIM-1, ANIM-3)

As defined in the roadmap. Settled details:
- **ANIM-1:**
  - retain four influences and renormalize, with float and largest-remainder U8 paths;
  - U8 weights sum to 255. After limiting and quantization, the maximum vertex displacement
    on Khronos skin poses is at most 0.5% of the bind-pose bounding-box diagonal relative
    to unlimited float skinning;
  - eight influences, U16 weights and bone-palette splitting wait until a consumer needs them.
- **ANIM-3:**
  - tight spheres with Vectrix's `BoundingVolumesf`;
  - include simultaneous independent morph weights in [0, 1] by default, with caller-supplied per-target ranges;
  - skinned-pose envelopes are a parameter the caller supplies. Animis produces them later.
- **Acceptance.** Apply the roadmap checks for ANIM-1 and ANIM-3. Compare the bounding
  spheres against meshoptimizer's `computeSphereBounds` in `meshopt-compare`.

ANIM-2 (morph compression), ING-2 (instancing) and OPT-4 (spatial sorting) wait for a
consumer. Codex 1 records their deferral in the roadmap.

## Phase P4. meshoptimizer codec and compressed glTF (STRM-2, ING-1)

**Where the codec lives.** A new zero-dependency artifact, `dynamis-meshopt-codec`, with module
`org.dynamisengine.meshopt.codec`, built and released from the DynamisGltf repository.
- DynamisGltf uses it to decode `EXT_meshopt_compression` and its KHR successor (ING-1).
- MeshForge's Milestone D page format uses it to encode and decode pages (STRM-3).
- Putting it inside MeshForge would create a cycle, because MeshForge depends on DynamisGltf
  after P1.

**STRM-2:**
- **Scope:** the vertex and index encoders and decoders, both index modes (buffer and sequence),
  and the octahedral, quaternion, exponent and colour filters. Match every format version that
  LWJGL 3.4.1's meshoptimizer writes.
- **Acceptance:**
  - meshoptimizer-encoded data decodes bit-exactly;
  - meshoptimizer correctly decodes Dynamis-encoded output. For the same input, version
    and level, its compression ratio is within 5% of meshoptimizer's;
  - decoding reaches at least 1 GB/s per core, measured with JMH under the lock;
  - test the decoders and glTF reader on deterministic truncations and seeded random
    bit flips across the corpus. Check that no read crosses an input boundary and
    that malformed streams produce a controlled error.

**ING-1:**
- For each corpus glTF, compare a DynamisGltf load of its `gltfpack -cc` file with a
  load of native meshoptimizer v1.0's expansion of that exact file. Require exact
  `MeshData` equality. Pin upstream `73583c335e541c139821d0de2bf5f12960a04941` with SIMD
  and floating-point contraction disabled as the reference for both filter parity and ING-1.
  Report the largest difference from the default M4 Max NEON build in quantization steps or ULPs.
  Report the authored-source CRC separately because gltfpack rewrites geometry.
- `gltfpack` runs only in `tools/`.

**Release:** DynamisGltf 1.1.0, bundling `dynamis-gltf` and `dynamis-meshopt-codec`.

## Phase P5. Report and stop

A report covering P1–P4, with:
- the comparison tables;
- the gates, determinism and corruption-test results;
- every release with its SHA-256.

Milestone D's remaining pieces (STRM-1, STRM-3–5) build on Milestone C's clusters, so they stay
on Codex 1's path.

## Phase P6. Sponza showcase (moved from A5)

Build the showcase exactly as [Milestone A's Phase A5](meshforge-milestone-a-work-order.md#phase-a5-showcase-sponza-cooked-by-dynamis-dynamisproving)
specifies, with these changes:
- **Why it moved.** It lives in DynamisProving and changes no MeshForge code. Moving it lets
  Codex 1 go straight from A4 to Milestone B.
- **Start now.** Develop against MeshForge `main` installed locally.
  - The viewer's MGI reader adds the `LOD_TABLE` chunk when A2 merges.
  - Before merging, pin the A4 bundle and the newest DynamisTexture bundle. CI builds from
    bundles alone.
- **MeshForge changes.** If the cook needs one, ask Codex 1 first, because it owns the packers,
  the meshlet code and the comparison tools. Running `meshopt-compare` is fine; changing it isn't.
- **DynamisTexture.** File gaps for the owner to pass to the DynamisTexture stream. Don't
  change DynamisTexture.
- **Waiting on A4.** If only the A4 pin remains, report and wait.
- **Then stop for review.** The report gives the scorecard, the screenshots, the self-check
  banner and the determinism hashes. Claude publishes the viewer as a shareable page.

## Phase P7. Shadow index buffers and exact weld (OPT-3)

The [Milestone B work order](meshforge-milestone-b-work-order.md#codex-2s-phases) defines P7–P9.
Merge P7 before Codex 1 opens B1. If P6 is waiting for A4 and P7 has merged, report the gap.
P8 develops from main alongside the packer-only B1 and merges after P11 and P12. P9 (ARCH-3) is deferred until a consumer needs it. Storage stays on primitive arrays.

## Phase P10. Milestone C reference modes (TOOL-2)

While B1 is open, build the native partition and cluster-LOD reference modes specified by
[TOOL-2](meshforge-aaa-roadmap.md#tooling). Add new comparison
files in Codex 1’s `tools/benchmarks/meshopt-compare` and register the modes in `run.sh`.
The Java cluster-hierarchy implementation belongs to Milestone C.

Run both modes on the 14 A-set meshes. Record group-size distributions and, at each level,
cluster and triangle counts, error, child-to-parent monotonicity and triangle reduction in
[`results/`](../tools/benchmarks/meshopt-compare/results). Merge, report and wait for B1.
[Reference configuration and table definitions](../tools/benchmarks/meshopt-compare/cluster-reference.md)

## Phase P11. Cluster partitioning (CLOD-1)

Port meshoptimizer’s MIT-licensed `partitionClusters` in Codex 2’s new `ops/cluster`
package. Credit upstream in the file header and in `NOTICE`. Read the existing meshlet
output. Ask Codex 1 before changing meshlet code. Keep the kernels on primitive arrays
and flat views as required by Milestone A rule 5.

Develop on `track/p11-cluster-partition` while B1 is open. Compare each of the 14 acceptance
meshes with the [P10 partition table](../tools/benchmarks/meshopt-compare/results/p10-partition.tsv).
The group count must be within 2% and the median group size must match. Report the exact
assignment match count as information. Check identical CRCs at 1, 2, 8 and 16 processors.
Measure single-thread time under the shared lock against the 2× meshoptimizer limit and
report the large-mesh split.

After B1 merges, rebase P11, verify the gates and merge. P12 merges next, followed by P8 when ready.

## Phase P12. Building the cluster hierarchy (CLOD-2)

Stack `track/p12-cluster-hierarchy` on P11. Port MIT-licensed upstream `clodBuild`
using MeshForge’s meshlet builder, P11 partitioning and the attribute-aware simplifier.
Use P10’s 64-vertex, 124-triangle meshlets, 16-meshlet target groups, shared group-border
locks and 50% triangle target. Read Codex 1’s code and ask before changing it.

Return an in-memory hierarchy with each cluster’s level, group, refinement link, own
and parent bounds and error. Process independent groups within a level on the common
ForkJoinPool or a caller-supplied Executor, publishing their results in deterministic
order. MGI, preset and bake changes belong to CLOD-4.

Compare all 14 meshes with [P10](../tools/benchmarks/meshopt-compare/results/p10-clod.tsv).
Every child-to-parent link must have nondecreasing error. Total clusters and total
triangles across all levels must each be within 10% of native. The average per-level
triangle reduction must be within 10 percentage points of the reference for that mesh.
Check CRCs at 1, 2, 8 and 16 threads. Report single-thread and all-core time against
native meshoptimizer. Merge after B1 and P11. P8 follows P12 when ready.

## Status (Codex 2 updates this table in each phase's pull request)

| Phase | IDs | PR | Merged | Notes |
|---|---|---|---|---|
| P1 | Restructure Phase 13, D5a | [DynamisGltf #2](https://github.com/ljramones/DynamisGltf/pull/2), [Animis #3](https://github.com/ljramones/animis/pull/3), [MeshForge #32](https://github.com/ljramones/MeshForge/pull/32) | See linked merge records | [DynamisGltf 1.0.0](https://github.com/ljramones/DynamisGltf/releases/tag/v1.0.0), SHA-256 `6c239ee7862b53bf3b43cc148c55f2c6e20c10a9f54e7791ac6ef855c2c94468`. All three A0 import CRCs matched. |
| P2 | NRM-1, TAN-1 | [MeshForge #37](https://github.com/ljramones/MeshForge/pull/37) | See linked merge record | Bake 13. Reference parity on the 14 acceptance meshes and three additional fixtures. MirrorTest 15,720/15,720. |
| P3 | ANIM-1, ANIM-3 | [MeshForge #38](https://github.com/ljramones/MeshForge/pull/38) | See linked merge record | Bake 14. Four influences, exact-sum U8 and float weights. Independent morph ranges and caller-supplied pose envelopes. |
| P4 | STRM-2, ING-1 | [DynamisGltf #3](https://github.com/ljramones/DynamisGltf/pull/3), [MeshForge #40](https://github.com/ljramones/MeshForge/pull/40) | See linked merge records | [DynamisGltf 1.1.0](https://github.com/ljramones/DynamisGltf/releases/tag/v1.1.0), SHA-256 `be5593b9350f1742f4d933a6c49d1565e22d4cf8a05fc76187db61663d8a4866`. All three compressed glTF imports matched the scalar reference. All six stream throughput rows exceeded 1 GB/s. |
| P5 | Report | — | — | Accepted 2026-12-06: the P4 report plus this table. |
| P6 | Sponza showcase (DynamisProving) | [DynamisProving #1](https://github.com/ljramones/DynamisProving/pull/1) | Accepted | A4 bake-16 cook, corrected material UVs and seven captures. Viewer published by the owner. |
| [P7](meshforge-milestone-b-work-order.md#codex-2s-phases) | OPT-3 | [MeshForge #43](https://github.com/ljramones/MeshForge/pull/43) | Accepted | Exact native output on all 14 meshes. Large-mesh ratios are 1.318× for shadow indices and 1.525× for exact remaps. [Measurements](performance-profile.md#p7-shadow-indices-and-exact-weld) |
| [P8](meshforge-milestone-b-work-order.md#codex-2s-phases) | ARCH-2: weld, normals and tangents | [MeshForge #51](https://github.com/ljramones/MeshForge/pull/51) | Draft | Started alongside the packer-only B1. Rebased after B1, P11 and P12 merged. Restored main’s 60° crease kernel and revised dispatch for both welds. [Matched performance gates](performance-profile.md#crease-and-weld-rework) await a quiet host. |
| [P9](meshforge-milestone-b-work-order.md#codex-2s-phases) | ARCH-3: out-of-core processing and large meshes | — | Deferred | Resume when a consumer needs out-of-core processing. |
| P10 | TOOL-2: partition and cluster LOD | [MeshForge #47](https://github.com/ljramones/MeshForge/pull/47) | Accepted | [10,176 partition groups](../tools/benchmarks/meshopt-compare/results/p10-partition.tsv) on 14 meshes. [151 hierarchy levels](../tools/benchmarks/meshopt-compare/results/p10-clod.tsv), with zero decreases across 3,016,004 child-to-parent error checks. |
| P11 | CLOD-1: cluster partitioning | [MeshForge #48](https://github.com/ljramones/MeshForge/pull/48) | See linked merge record | All 157,935 assignments match P10’s native reference on the same inputs. All 14 meshes meet the timing and determinism gates. [Per-mesh results](../tools/benchmarks/meshopt-compare/results/p11-partition.tsv). |
| P12 | CLOD-2: cluster hierarchy | [MeshForge #49](https://github.com/ljramones/MeshForge/pull/49) | See linked merge record | All 14 meshes passed the P10 geometry gates, with 0 decreases across 3,068,405 refinement links and identical CRCs at 1, 2, 8 and 16 threads. [Results](../tools/benchmarks/meshopt-compare/results/p12-hierarchy.tsv). |
