# Work order: MeshForge Milestone A, measure and simplify

Status: Issued 2026-12-06. Starts when NNJava #10 merges.

| | |
|---|---|
| Implementer | Codex |
| Reviewer | Claude, against this document |
| Starting point | MeshForge `main` at `a05ff52` |
| Definitions | [AAA roadmap](meshforge-aaa-roadmap.md), sections "Tooling" and "A. Simplification and parity". The item IDs (TOOL, SIMP, OPT) and their acceptance checks come from there. This document sets their order and scope and settles the open details. |
| Yardstick | meshoptimizer through LWJGL 3.4.1, in `tools/benchmarks/meshopt-compare`. The 3.4.1 bindings include every reference function used here: `simplify`, `simplifyWithAttributes`, `simplifySloppy`, `simplifyScale`, the `SimplifyLockBorder`, `SimplifySparse`, `SimplifyErrorAbsolute` and `SimplifyPrune` options, per-vertex lock flags, `optimizeOverdraw`, `analyzeOverdraw`, `analyzeVertexFetch`, `analyzeCoverage`, `optimizeMeshlet` and `buildMeshletsSpatial`. |

**Why now.** The owner's primary goal is a state-of-the-art MeshForge. Simplification is the largest
gap (review M1). Every later milestone depends on it: LOD chains here, the cluster hierarchy in
Milestone C (CLOD-2 simplifies each cluster group with its border locked), and streaming in D. The
remaining restructure items that MeshForge doesn't need wait until after this milestone.

## Rules

1. **Restructure rules 1, 3, 4, 5 and 7 apply:** no compatibility work, one PR per phase, bundles
   only, test first, and stop and report.
   [Rules](dynamis-restructure-work-order.md#rules)
2. **Scope.** MeshForge only. No other repository changes in this milestone. Phase A5 moved
   to Codex 2 as [parallel track P6](meshforge-parallel-track-work-order.md#phase-p6-sponza-showcase-moved-from-a5). DynamisTexture is a separate stream: consume only its published bundles, and send
   feature requests to the owner instead of changing it.
3. **Measure against meshoptimizer.**
   - Each phase's PR includes `meshopt-compare` output from before and after the change.
   - Both libraries get the same input, limits, lock flags, target and attribute set.
   - Record the machine, the JDK and the MeshForge commit.
   - Take time measurements on the M4 Max under the shared benchmark lock, in fresh JVMs.
     - Gates use JMH.
     - Speed ratios use the median of `meshopt-compare`.
     - The comparison is single-threaded on both sides.
4. **Determinism.**
   - Every new op gives byte-identical output for the same input on every run, on every machine
     and at any thread count.
   - Break ties by vertex or triangle index, never by hash-map order or object identity.
   - Test this with TOOL-2's determinism checker.
5. **Storage-neutral hot loops.**
   - Milestone B will replace attribute storage (ARCH-1). Write the new kernels over primitive
     arrays and flat views, with no objects per vertex or per edge.
   - This is the Phase 5 lesson: boxed keys cost 10×.
6. **Attribution.**
   - Porting meshoptimizer's algorithms is allowed: it is MIT-licensed. Each ported file credits
     it in its header, and `NOTICE` lists it, as already done for the vertex-cache optimizer.
   - Don't copy test data that has an incompatible license.
7. **Guard values.**
   - Every row of `perf/baseline.csv` and the 1.3 work order's guard table must hold, except
     where a phase below explicitly re-baselines a value.
   - Each new op adds its own row.
   - Collect RevitHouse timings as diagnostics while the pipeline variance is under
     investigation. [Measurements and tracking](https://github.com/ljramones/MeshForge/issues/31)
8. **Format versions.** A change to baked bytes increments `Pipelines.BAKE_VERSION`. A new MGI
   chunk bumps the MGI minor version, and the reader keeps accepting files without the chunk.
   Allocate Codex 1's chunk IDs from `0x1200`. Set both version numbers against main at
   the final rebase.
9. **Findings outside the phase.** Open an issue in the owning repository with the
   evidence. Fix the finding in the current phase only if it blocks that phase's acceptance.

## Phase A0. Measurement (TOOL-1, TOOL-2, TOOL-3)

Land this work order in `docs/` in this phase's PR.

**TOOL-1: the corpus.**
- **Fetch script:** `tools/corpus/fetch.sh` reads `tools/corpus/corpus.tsv`, which has one row per
  file: name, URL, SHA-256, license, triangle count and source.
  - Files go to `~/.cache/meshforge-corpus`, never into git.
  - The script fails on any checksum mismatch.
- **Contents:**
  - the `fixtures/baseline` meshes, already in git;
  - the full-resolution XYZ RGB Dragon and Lucy, plus Stanford's public 10M-triangle Thai Statue decimation of the 38.8M-triangle reconstruction;
  - Intel Sponza and Amazon Lumberyard Bistro, provided their licenses permit benchmarking;
  - at least two textured glTF models with UV seams and several materials, under permissive
    licenses.
- **Synthetic generator:** `tools/corpus/Synth.java` deterministically generates:
  - a noise-displaced, UV-mapped sphere with seams;
  - a heightfield with holes;
  - both at sizes up to 100M+ triangles.
- **The "A set"** is what this milestone's acceptance runs on, and it is fixed in `corpus.tsv`:
  - the nine baseline OBJs, with RevitHouse welded;
  - the full XYZ RGB Dragon;
  - Sponza;
  - the two seam models;
  - the synthetic sphere at 1M triangles.

  Lucy and the 100M+ synthetic meshes belong to Milestone B.
- **README:** add a license table for every file.

**TOOL-2: metrics, and the comparison modes this milestone needs.**
- **Hausdorff error:**
  - symmetric, sampled uniformly by area with seed 42;
  - max(100,000, 4 × triangles) samples per side, capped at 4M;
  - point-to-triangle distance through a BVH;
  - report the maximum and the RMS, relative to the bounding-box diagonal.
- **Attribute deviation:** at the same sample points, the RMS normal angle and the RMS UV
  difference between each sample and its closest point on the source. Geometry error alone
  misses smeared normals and stretched UVs.
- **Crack checker:** counts boundary edges in the output that weren't boundary edges in the input.
- **Determinism checker:** CRC32C of the output index and vertex bytes over three runs, at thread
  counts 1, 2, 8 and all cores.
- **New `meshopt-compare` modes:**
  - `simplify`, against `simplifyWithAttributes` and against `simplify` (positions only);
  - `sloppy`;
  - `lod`;
  - `overdraw`, which prints the optimizer and all three analyzers;
  - `meshlet-order`, against `optimizeMeshlet`;
  - `spatial`, a reference-only comparison tool using `buildMeshletsSpatial`.

  Each mode prints both libraries side by side. Until its phase lands, the MeshForge column reads
  `not implemented`. Spatial building remains a reference measurement until a consumer needs it.
- **Deferred to the milestone that needs them:** `shadow` (Milestone E), `partition` and `clod`
  (C), `codec` (D).

**TOOL-3: tracking.**
- Add gates for each new op to `perf/baseline.csv` in the phase that adds it. Use JMH states on
  real fixtures (bunny, the baseline dragon, RevitHouse after welding).
- Record each phase's results in `docs/performance-profile.md`.
- Loader fuzzing moves to Phase 13 (DynamisGltf) and Milestone D (decoders). This milestone adds
  no parsers.

**Refresh the reference point.** Rerun the existing `cache`, `cone` and `stages` modes at the A0 commit.
Record the vertex-cache and meshlet ratios against meshoptimizer. The roadmap's figures (2.4× and
2.3×) predate the restructure.

**Acceptance:**
- On an empty cache, `fetch.sh` downloads and verifies every file.
- Metric self-tests pass:
  - a mesh's Hausdorff error against itself is 0;
  - against a copy translated by *d*, it equals *d* to within 1e-6 relative;
  - a deliberately opened edge is reported by the crack checker;
  - a changed byte changes the determinism checker's CRC.
- Every new mode runs on the A set.

## Phase A1. Attribute-aware simplifier (SIMP-1)

**Kernel.** `org.dynamisengine.meshforge.ops.simplify` works on primitive arrays.
- **Input:**
  - an index range over a larger vertex array, in sparse mode. Cost must scale with the number of
    indices in the range, not the number of vertices, because CLOD-2 runs this on every cluster
    group;
  - positions;
  - optional attribute streams, each with a weight;
  - optional per-vertex flags: locked, or protected from moving;
  - a target index count and a maximum error, as relative or absolute error;
  - options for locking the border and for pruning.
- **Output:** writes into an index array the caller supplies, and reports the error it achieved.
  Vertices are never modified: the output indexes the input vertex array, as in meshoptimizer.
  So skin weights, morph deltas and colours stay exact, and compaction is a separate step.
- **Algorithm:**
  - quadric-error edge collapse (Garland–Heckbert) with attribute quadrics (Hoppe 1999);
  - every vertex is classified as manifold, border, seam, complex or locked, and these kinds limit
    which collapses are allowed, as in meshoptimizer's `simplifier.cpp`;
  - the reference flip check examines surviving neighbours before committing a collapse;
  - seam vertices collapse only along their seam.

**Op.** `Ops.simplify(SimplifyOptions)` is a `MeshOp` over `MeshData`.
- It simplifies each submesh separately, keeping material ranges.
- Attributes come from the mesh's normals, UV0 and colour, with documented default weights.
- It ends with vertex compaction.

**Acceptance**, on the A set at 50%, 10% and 1% of the triangles:
- the triangle count is within ±2% of the target. If a target can't be reached without breaking
  a guarantee, report the stall and its reason;
- **Surface error.** Compute the geometric mean of MeshForge/native ratios over the acceptance
  set separately for sampled maximum (worst-point) and RMS Hausdorff distance. Each mean must
  be at most 1.05×. Publish individual worst-point ratios for diagnosis. Include positions-only
  and attribute-aware runs, using identical normal and UV0 weights. If achieved counts differ by
  more than 2%, retarget MeshForge to native’s achieved per-material counts and record both counts.
- **Attribute deviation.** Retain the 1.1× reference comparison on meshes carrying the attribute.
- **Topology.** Sum counts over the entire acceptance set, including all tested ratios and
  attribute modes. Total new boundary edges, new non-manifold edges and flagged faces must each
  be at most 1.1× the corresponding meshoptimizer total. Per-mesh counts are report-only. Compare edges by
  welded position. Count each surviving face that an accepted collapse reverses or flattens in
  source coordinates, excluding faces already collinear before that collapse.
- **Seams, locks and determinism.** Seam vertices stay on original seams, locked vertices stay
  referenced, locked borders stay intact and repeated runs produce identical output.
- **Speed.** The geometric mean of paired single-thread time ratios over the acceptance set must
  be at most 2×. Retain per-run timings, including RevitHouse as a diagnostic fixture. Track the
  Suzanne and sphere outliers in Milestone B’s ARCH-4 simplifier rows.

## Phase A2. Sloppy simplifier and LOD chains (SIMP-2, SIMP-3)

**SIMP-2: sloppy simplifier.**
- Grid-based vertex clustering that searches for the grid size reaching the target count, with
  locked vertices honoured.
- **Acceptance** (from the roadmap):
  - use A1's paired geometric means over all 14 A-set meshes at 50%, 10% and 1%. At comparable
    achieved triangle counts, the maximum and RMS sampled Hausdorff error means must each be at
    most 1.2× meshoptimizer's. ARCH-4 now owns the 2× single-thread time target;
  - publish each mesh's measurements as report-only. If the time mean exceeds 2×, profile
    allocations and copies in both implementations before changing the algorithm;
  - deterministic.

**SIMP-3: LOD chains.** `Ops.lodChain(LodOptions)`.
- **Levels:** the default ratios are 1/2, 1/4, 1/8 and 1/16.
  - Each level simplifies the previous level's indices.
  - Its reported error is accumulated, so it bounds the error against LOD 0.
  - When a level stalls more than 10% short of its target, `LodOptions` lets it fall back to the
    sloppy simplifier. The level records which simplifier produced it.
- **Storage:**
  - Every level shares LOD 0's vertex buffer.
  - `MeshData` gains an immutable LOD table: for each level, per-submesh index ranges and the
    level's error.
  - Each level's indices are optimized for the vertex cache. Vertex-fetch order is optimized for
    LOD 0.
- **MGI and packing:**
  - A new optional `LOD_TABLE` chunk. Set the MGI minor version at the final rebase.
    MGI 2.0 files without the chunk still load.
  - The packed payload carries the level index ranges.
  - Bump `BAKE_VERSION`.
- **Pipelines:** the realtime presets don't generate LODs unless `RealtimeOptions` asks for them.
  Choosing a level is the consumer's job (roadmap RD4).
- **Acceptance:**
  - MGI round-trips the LOD table;
  - error never decreases from one level to the next;
  - material ranges stay intact at every level;
  - every level is within ±2% of its target count or is marked as a stall with its reason;
  - the result is deterministic;
  - the `lod` mode prints each level's triangle count, error and Hausdorff error against LOD 0 for
    both libraries.

## Phase A3. Overdraw and meshlet locality (OPT-1, OPT-2)

**OPT-1: overdraw optimizer and analyzers.**
- **Optimizer:** `Ops.optimizeOverdraw(float threshold)`, after Sander, Nehab and Barczak (2007),
  as in meshoptimizer. It runs after vertex-cache optimization.
- **Analyzers:** pure-Java analyzers for vertex cache, vertex fetch and overdraw. They
  let MeshForge measure itself without native code.
- **Realtime presets:** add `optimizeOverdraw(1.05)` after vertex-cache optimization, and bump
  `BAKE_VERSION`.
- **Re-baselined guard:** this phase may raise the realtime presets' ACMR guard by up to 5%, the
  intended cost of reducing overdraw. Record the new values and the overdraw gained.
- **Acceptance:**
  - at threshold 1.05, overdraw is within 2% of meshoptimizer's, and ACMR is at most 1.05× its
    value before the optimization;
  - time is at most 2× meshoptimizer's;
  - MeshForge's analyzers agree with meshoptimizer's within 1% on the A set.

**OPT-2: meshlet locality.**
- **Triangle order:** the meshlet builder reorders each meshlet's triangles and local vertices for
  locality by default, as `optimizeMeshlet` does. Bump `BAKE_VERSION`.
- **Acceptance:**
  - **triangle order:** per-meshlet ACMR, with a 16-entry FIFO, is at most meshoptimizer's, and
    local vertices appear in order of first use;
  - **existing guarantees still hold:** the meshlet limits, zero false culls in the cone test,
    and meshlet counts within 1% of the Phase 3 values.

## Phase A4. Pre-release and report

- **Release:** publish MeshForge 2.0.0-alpha.N as a GitHub bundle, built twice byte-identical. The
  roadmap's 1.5.0 release number is retired. 2.0.0 final ships after Milestone B.
- **Docs:** update `docs/api.md`, `docs/releases/unreleased.md`, `docs/performance-profile.md` and
  the roadmap's status table.

**Then stop for review.** The report covers A0–A4. For each item it gives the comparison table
against meshoptimizer, the gates and the determinism results, plus the bundle's SHA-256. The [Milestone B work order](meshforge-milestone-b-work-order.md) is issued. Open B1 after the owner accepts A0–A4 and [P7 (OPT-3)](https://github.com/ljramones/MeshForge/pull/43) has merged.

## Phase A5. Showcase: Sponza, cooked by Dynamis (DynamisProving)

**Moved on 2026-12-06 to Codex 2 as [parallel track P6](meshforge-parallel-track-work-order.md#phase-p6-sponza-showcase-moved-from-a5).**
It touches no MeshForge code, so Codex 1 stops at A4 for owner review. The
specification below still applies, with P6's changes.

A demo that pairs MeshForge with DynamisTexture, its peer for textures. It cooks a real scene with
both libraries, scores the result against each library's reference tools, and shows the cooked
data in a browser.

**Repository.** `DynamisProving`. It exists but is empty, and it sits above every library, so it
can depend on both. Neither library depends on the other.
- **Build:**
  - One Maven project on `dynamis-parent` 1.0.1.
  - Java module `org.dynamisengine.proving.showcase`.
  - Add `LICENSE` and `NOTICE` matching MeshForge's.
- **Dependencies:**
  - MeshForge comes from the A4 bundle.
  - DynamisTexture comes from its newest published bundle when this phase starts. 0.1.0 is
    public.
  - Pin both SHA-256s in `scripts/ci-dependencies.sh`, following DynamisTerrain's pattern.
- **Input:** a fetch script takes `fixtures/sponza` from MeshForge at a pinned commit and checks
  every file against a SHA-256 manifest. Don't copy the 92 MB into this repository's git.
  - The scene is the Crytek Sponza as modified by Morgan McGuire.
  - Carry its `copyright.txt` into the output and the viewer.

**Cook.** One command produces an output directory.
- **Geometry:**
  - Load `sponza.obj` and its materials with MeshForge's loader.
  - Bake it with the realtime preset, with meshlets and an LOD chain, into the MGI version published in A4.
- **Textures:** cook each texture its MTL references with `TextureCooker`.
  - Diffuse textures with alpha (foliage, chains) use `COLOR_CUTOUT`, and the rest use `COLOR`.
  - `*_bump.png` files are height maps. Skip them until DynamisTexture can convert height to
    normals.
  - Skip separate `*_mask.png` files whose masks are already in the diffuse alpha.
  - Every skipped file is listed with its reason. Cook only what the published libraries
    support.
- **Scene manifest:** `scene.json` lists:
  - each submesh's material, textures, usage and colour space;
  - each file's SHA-256;
  - the counts a reader must reproduce: vertices, indices, meshlets, LOD levels, and each texture's
    size and mip count.

**Scorecard.** `docs/showcase-sponza.md`, regenerated by one script. Reuse MeshForge's
`meshopt-compare` and DynamisTexture's `bc7-compare` at the pinned release commits. Don't copy
comparison code into DynamisProving.
- **Geometry against meshoptimizer:**
  - cook time;
  - ACMR, overdraw and overfetch;
  - meshlet count and cone-culling fraction;
  - each LOD level's triangle count, error and Hausdorff error.
- **Textures against bc7enc_rdo:**
  - PSNR, SSIM and alpha coverage at every mip level;
  - encode time;
  - the `ktx validate` result for every file.
- **Sizes:** source files (OBJ, MTL and PNG) against cooked files (MGI and KTX2), by category.
- **Determinism:** two cooks in fresh JVMs produce identical SHA-256s for every file.
- **Timings:** taken on the M4 Max under the shared benchmark lock, with the machine and JDK
  recorded. Hosted CI omits them.

**Viewer.** A static WebGPU page in `viewer/`. It reads the cooked MGI and KTX2 bytes directly,
through small JavaScript readers, so the page shows exactly what a GPU would receive.
- **Self-check:** the page compares its parsed counts with `scene.json` and shows a red banner on
  any mismatch.
- **Camera and LOD:** an orbit camera and a manual LOD level selector.
- **Colouring:** by meshlet or by selected LOD level.
- **Statistics:** one line showing triangles drawn, meshlets drawn and texture bytes.
- **Size:** the viewer bundle is at most 60 MB, with no single file over 15 MB, so it can be
  published as a shareable page. If it doesn't fit, drop mip 0 for the viewer only and say so on
  the page. The full-resolution cook and scorecard are unaffected.
- **Serving:** `scripts/serve-viewer.sh` serves it on localhost. At the review, Claude publishes
  it as a shareable page.

**CI** on GitHub-hosted Linux:
- build from bundles alone, in a fresh Maven repository;
- cook twice and compare hashes;
- validate every MGI with `MgiValidator`, and every KTX2 with `ktx validate`;
- generate the scorecard without timings.

**Acceptance:**
- Everything in CI passes.
- The viewer runs in Chrome on the M4 Max and displays the cooked BC7 textures.
- Capture three manual LOD settings, meshlet and LOD colouring, and close-up and distant
  views of the cut-out foliage for the PR. The distant view shows mip levels keeping
  alpha coverage.
- The self-check banner is green.
- The scorecard is complete, and every skipped texture has its reason.

**Then stop for review.** The P6 report gives the showcase scorecard, the screenshots and the
viewer bundle.

## After this milestone

Codex 1 continues with Milestone B and MeshForge 2.0.0, then G3 and the GPU meshlet
culling kernel, then C and D's remaining streaming work (STRM-1 and STRM-3–5).
The owner verified P2 and P3 have merged, satisfying the coordination prerequisite for
the earlier coordination requirement. Confirm that P7 has merged before opening B1. In parallel, Codex 2 owns Phase 13
(DynamisGltf), Milestone E and STRM-2 with compressed glTF (ING-1).
[Execution order](dynamis-restructure-amendment-2026-12-04.md#execution-order-replaces-the-table-in-the-work-order)

The showcase grows with each milestone: B adds scale, with Bistro next to Sponza; C adds the
cluster hierarchy with continuous LOD; D adds streaming pages. When the new Dynamis renderer
exists, the cooked showcase scene becomes its first scene.

## Status (Codex updates this table in each phase's pull request)

| Phase | IDs | PR | Merged | Notes |
|---|---|---|---|---|
| A0 | TOOL-1, TOOL-2, TOOL-3 | [#30](https://github.com/ljramones/MeshForge/pull/30) | [Merge record](https://github.com/ljramones/MeshForge/pull/30) | 17 verified corpus entries, six modes on 14 meshes and 200 reference rows. [Measurements](performance-profile.md#milestone-a-measurement-baseline) |
| A1 | SIMP-1 | [#35](https://github.com/ljramones/MeshForge/pull/35) | [`a8404df`](https://github.com/ljramones/MeshForge/commit/a8404dfacff674f06bb24f617d889541cd945087) | Strict-float sphere matches byte-for-byte in both modes. The 60-run geometric means pass. Aggregate topology ratios are 1.027× for boundary edges, 0.986× for non-manifold edges and 0.854× for flagged faces. [Results](performance-profile.md#a1-strict-float-sphere-check-and-revised-parity-gates) |
| A2 | SIMP-2, SIMP-3 | [#39](https://github.com/ljramones/MeshForge/pull/39) | [`3319b75`](https://github.com/ljramones/MeshForge/commit/3319b75c8f6064fcabc005283a89cfeaffdf6ecd) | Grid simplification and opt-in LOD chains share the base vertex stream. Owned and borrowed packing, MGI 2.1 round-trips and the bake 15 golden pass. Full A-set time was 3.697× after profiling (speed gate moved to ARCH-4). Achieved counts agree on all 42 pairs. All 56 LOD levels passed the draw, vertex and error checks. [Measurements](performance-profile.md#a2-grid-simplification-and-lod-chains). |
| A3 | OPT-1, OPT-2 | [#42](https://github.com/ljramones/MeshForge/pull/42) | [`2dcec2c`](https://github.com/ljramones/MeshForge/commit/2dcec2c73146d7976c001d4e18722dbc087c6bd2) | All 14 analyzer, overdraw and local-reorder comparisons passed. Overall time ratios are 1.565× and 1.544×, with 0.461× and 1.501× on the >5 ms split. ARCH-4 tracks small-mesh warm-up. [Measurements](performance-profile.md#a3-overdraw-and-meshlet-locality). |
| A4 | Pre-release | [#44](https://github.com/ljramones/MeshForge/pull/44) | [Merge record](https://github.com/ljramones/MeshForge/pull/44) | 2.0.0-alpha.3, bake 16, MGI 2.1. Two isolated builds produced identical bytes. [Owner review and comparison tables](releases/2.0.0-alpha.3.md). |
| A5 | Sponza showcase (DynamisProving) | — | — | Moved to [parallel track P6](meshforge-parallel-track-work-order.md#phase-p6-sponza-showcase-moved-from-a5). |
