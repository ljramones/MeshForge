# MeshForge roadmap: AAA-class geometry in Java

Status: Approved 2026-12-04, with every recommended default in RD1–RD9 accepted. Milestone A starts after NNJava #10 merges. Codex 2 runs Phase 13 alongside A. MeshForge 2.0.0 ships after B. [Execution order](dynamis-restructure-amendment-2026-12-04.md#execution-order-replaces-the-table-in-the-work-order)

This roadmap replaces `docs/roadmap.md` (2026-02-23) and the priority order in
`docs/meshforge-capability-priority.md`.

| | |
|---|---|
| Owner | Project owner: approves decisions and milestones, merges and releases |
| Implementer | Codex, through one work order per milestone |
| Reviewer | Claude, against the IDs and acceptance checks in this document |
| Yardstick | meshoptimizer through LWJGL 3.4.1, in `tools/benchmarks/meshopt-compare` |

## Goal

Make MeshForge the geometry layer that lets a AAA-class game run on Java. It should cover:
- importing content;
- simplifying it and building LODs;
- building a cluster hierarchy for virtualized geometry;
- encoding compressed geometry pages for streaming;
- handing it to DynamisGPU in layouts ready for GPU-driven rendering.

**Speed:** within 1.5–2× of meshoptimizer on a single thread, and faster on wall-clock time
with all cores.

**What sets it apart:** Java engines can already call meshoptimizer natively through LWJGL, so
raw optimizer speed is not the differentiator. MeshForge wins by being pure Java and
deterministic, and by being the one integrated pipeline that no other Java library provides.

## Where MeshForge starts

Reference measurements on the M4 Max at `223db1e`.

| Area | Status |
|---|---|
| Correctness | No known silent data loss. One UV and tangent convention across formats, matching glTF. |
| Robustness | Hostile files fail with an `IOException`. Caches are checksummed and track their dependencies. |
| Loaders | OBJ, STL, PLY, OFF and glTF/GLB, conformance-tested on Khronos samples, Sponza and Holodeck |
| Vertex cache | Dragon in 65.5 ms vs meshoptimizer's 27.5 ms (2.4×). ACMR within 1.5%. |
| Meshlets | Dragon in 156 ms vs 67 ms (2.3×). Counts within 1%. Cone culling within 2.5%, with no false culls. |
| Runtime | Deterministic bakes. Meshlets in the runtime payload and cache. Camera-driven culling. |
| Missing | Simplification and LOD, cluster hierarchy, compression and streaming, MikkTSpace, overdraw optimization, data beyond the Java array limit |

## Principles

1. **Pure Java.** Published modules have no native code. meshoptimizer stays in `tools/` as the
   yardstick (see RD1).
2. **Determinism.** Every operation produces identical bytes for the same input. That holds for
   any thread count, any machine and any run.
3. **Measured against meshoptimizer.** Every item that has a meshoptimizer counterpart is
   compared with it for both quality and speed, and the output is pasted into the pull request.
4. **Subsystem boundaries:**
   - MeshForge builds geometry and defines its layouts.
   - DynamisGPU owns GPU decoding, culling and choosing the level of detail at runtime.
   - DynamisAssetPipeline orchestrates cooking.
   - DynamisCollision owns collision shapes.
5. **The previous work orders' rules still apply:** test first, guard values, proof of state, and
   file-format versioning.

## Decisions (approved by the owner on 2026-12-04)

| ID | Decision | Recommended default | Owner |
|---|---|---|---|
| RD1 | Native code | Published modules stay pure Java. meshoptimizer through LWJGL is used only in `tools/`, for comparison. | OK |
| RD2 | Storage for large meshes | Heap arrays are the working storage. Off-heap memory segments are used only at boundaries: packing destinations now, memory-mapped pages in D. Measured 2026-12-07: segment-backed kernels cost 24–80%. | OK |
| RD3 | Compression format | Bit-compatible with meshoptimizer's vertex and index codec and its filters, so that one decoder serves `EXT_meshopt_compression` glTF (and its KHR successor) and MeshForge pages, and `gltfpack` output is readable. Keep the MIT attribution, as for the vertex-cache optimizer. | OK |
| RD4 | Who runs the LOD hierarchy | MeshForge builds the hierarchy and page layouts, and provides a CPU reference for choosing detail levels, used by tests and tools. DynamisGPU owns GPU decoding, culling and level selection at runtime. | OK |
| RD5 | FBX and USD | Convert offline in DynamisAssetPipeline, for example FBX to glTF. MeshForge stays glTF-first and gets no FBX or USD parser. | OK |
| RD6 | Draw path for clusters | The format must work with mesh shaders and with compute-expanded index buffers drawn indirectly. Mesh shader support is not universal across Vulkan and Metal devices. | OK |
| RD7 | Threading | Use the common `ForkJoinPool` by default, or an `Executor` the caller supplies. Results are byte-identical for any thread count. Use virtual threads only for I/O. | OK |
| RD8 | Default tangent generator | After TAN-1, MikkTSpace becomes the default in the realtime pipelines, with a bake bump. The current generator stays available as a faster option. | OK |
| RD9 | Draco | Defer. Decode it only if the content requires it (ING-3). | OK |

## Milestones

Milestone A ships a preview. Milestone B ends with MeshForge 2.0.0. Later release numbers are planning estimates.

| Milestone | Items | Release | Size | Depends on |
|---|---|---|---|---|
| **A. Measure and simplify** | TOOL-1–3, SIMP-1–3, OPT-1, OPT-2 | 2.0.0-alpha.N | L | NNJava #10 |
| **B. Scale architecture** | ARCH-1–4, OPT-3 | 2.0.0 | L | A, Phase 13, RD2, RD7 |
| **C. Virtualized geometry** | CLOD-1–4 | 2.1.0 | L | A (SIMP-1), B |
| **D. Streaming** | STRM-1–5, ING-1 | 2.2.0 | L | B, C, RD3 |
| **E. Content fidelity** | NRM-1, TAN-1, ANIM-1, ANIM-3 | 2.3.0, or interleaved | M | P1 (Phase 13) |
| **F. Differentiators** | GEN-1–5, ING-3 | When a consumer needs them | M each | Varies |

The two sessions each follow a phased work order with acceptance checks and a status
table. Codex 1 owns A, B, C and the remaining streaming work. Codex 2 owns Phase 13,
E, STRM-2 and ING-1. The execution table records the dependencies between the tracks.

**Why this order:**
- A gives the one feature that unblocks everything else (simplification), plus the measuring
  tools.
- B establishes staging-buffer packing and the threading model for the larger features.
- C is the feature that separates modern AAA geometry from everything else.
- D makes C deliverable at open-world scale.

---

## Tooling

**TOOL-1: Benchmark corpus.**
- A fetch script with a SHA-256 for every file and a license table. Nothing is committed to
  git.
- **Contents:**
  - the current fixtures;
  - full-resolution scans (Stanford Lucy with about 28M triangles, Thai Statue with about 10M,
    the full XYZ RGB Dragon with about 7M);
  - one or two large scenes whose license permits benchmarking (for example Amazon Lumberyard
    Bistro and the newer Intel Sponza);
  - the Khronos tangent, skin and morph samples;
  - a deterministic synthetic generator that reaches 100M+ triangles without downloading
    anything.
- **Acceptance:** the script verifies every checksum, and the README lists each license.

**TOOL-2: More comparison modes.**
- **New `meshopt-compare` modes:**
  - `simplify`, against `simplifyWithAttributes` and `simplifySloppy`;
  - `overdraw`, against `optimizeOverdraw` and the analyzers;
  - `shadow`, against `generateShadowIndexBuffer`;
  - `partition`, against `partitionClusters`;
  - `clod`, against a reference hierarchy assembled from `buildMeshlets`, `partitionClusters`
    and `simplifyWithAttributes`;
  - `codec`, against the encoders, decoders and filters.
- **New metrics:**
  - symmetric Hausdorff error by sampling, relative to the bounding-box diagonal;
  - a crack checker for boundary edges;
  - a determinism checker that compares CRCs across thread counts 1, 2, 8 and all cores.
- **Acceptance:** each mode runs on the corpus and prints both libraries' results side by side.

**TOOL-3: Continuous tracking.**
- Add each milestone's gates to `perf/baseline.csv`.
- Record the results in `docs/performance-profile.md`.
- Add coverage-guided fuzzing of the loaders and decoders (for example Jazzer), run nightly.
- **Acceptance:** the gates pass twice, and the fuzzing job runs and records its coverage.

## A. Simplification and parity

**SIMP-1: Attribute-aware simplifier (review M1).**
- **Algorithm:** quadric-error edge collapse that weights normals, UVs and colours.
- **Guarantees and options:**
  - seams collapse only along the seam;
  - optional locking of borders and of chosen vertices;
  - a target triangle count or target error, and it reports the error it achieved;
  - an option to prune small disconnected pieces.
- **Reference:** `simplifyWithAttributes`.
- **Acceptance**, on the corpus at 50%, 10% and 1%:
  - the triangle count is within ±2% of the target;
  - the geometric means of the paired MeshForge/meshoptimizer sampled worst-point and RMS
    Hausdorff errors are each at most 1.05× at comparable resolution. Publish per-run
    worst-point ratios for diagnosis;
  - across the entire acceptance set, totals for new boundary edges, new non-manifold edges and
    flagged faces are each at most 1.1× meshoptimizer’s corresponding total. Include all tested
    ratios and modes, and publish per-mesh counts as report-only data;
  - UV-seam vertices stay on their seams and locked vertices are bit-identical;
  - the result is deterministic;
  - the geometric mean of paired single-thread time ratios is at most 2×.

**SIMP-2: Fast "sloppy" simplifier.**
- Grid-based, for distant LODs and proxy meshes.
- **Reference:** `simplifySloppy`.
- **Acceptance:** over the full A set at 50%, 10% and 1%, use the geometric means of paired
  MeshForge/meshoptimizer ratios. Both sampled maximum and RMS Hausdorff means are at most
  1.2× at comparable triangle counts. ARCH-4 owns the 2× single-thread speed gate.
  Individual mesh results are report-only.

**SIMP-3: LOD chains.**
- `Ops.lodChain(ratios…)` produces LODs that keep their material ranges, with the error of each
  level.
- The LODs are stored in `MeshData` and MGI. This gives the hidden `ops.lod` package real content.
- It lets Terrain switch foliage to generated LODs (integration plan decision D4).
- **Acceptance:**
  - MGI round-trips the LOD chain;
  - each level's error is monotonic;
  - the material ranges are intact.

**OPT-1: Overdraw optimizer and analyzers (review M2).**
- Overdraw optimization with a vertex-cache threshold, plus vertex-cache, vertex-fetch and
  overdraw analyzers.
- **Acceptance:**
  - at threshold 1.05, overdraw is within 2% of meshoptimizer's, and ACMR is at most 1.05× its
    value before the optimization;
  - the time is at most 2× meshoptimizer's.

**OPT-2: Triangle order within meshlets.**
- Reorder each meshlet's triangles for locality against `optimizeMeshlet`.
- **Spatial builder — when a consumer needs it.** The `spatial` comparison tool keeps
  meshoptimizer's `buildMeshletsSpatial` reference for a future ray-tracing consumer.
- **Acceptance:** locality metrics are at least as good as meshoptimizer's, and the meshlet
  invariants and zero false culls still hold.

## B. Scale architecture

**ARCH-1: Direct packing into caller storage.**
- MeshData and its kernels use primitive arrays and int counts. Each attribute has at most 2³¹−1 scalar elements per mesh. Its component count sets the corresponding vertex limit.
- Packers write from those arrays into a caller-supplied memory segment, including a DynamisGPU staging buffer.
- Acceptance requires byte parity with the ByteBuffer path, an allocation test for intermediate payload copies, unchanged golden bakes and all performance guards. [Storage experiments](performance-profile.md#b1-single-backing-experiments)

**ARCH-2: Parallel and deterministic.**
- Parallel versions of weld, normals, tangents, vertex cache (per draw), meshlets (per draw and
  region) and simplification.
- **Acceptance:**
  - identical CRCs at 1, 2, 8 and all threads;
  - at least 3× speed-up for meshlets and simplification on dragon-sized meshes on 8 or more
    cores;
  - wall-clock time at least as fast as meshoptimizer single-threaded.

**ARCH-3: Out-of-core processing and large meshes. Deferred until a consumer needs it.**
- Loaders stream into off-heap storage.
- Limits are configurable, with defaults sized for 100M triangles.
- **Acceptance:** Lucy at full resolution and the synthetic 100M-triangle mesh go through load,
  weld, normals, meshlets and pack under `-Xmx4g`, with deterministic output.

**ARCH-4: Single-thread performance.**
- Use the Vector API only in hot spots where it measurably helps, and keep a scalar fallback.
- **Acceptance:**
  - vertex-cache optimization and meshlet building each take at most 2× meshoptimizer's single-thread time on the baseline dragon,
    measured in the same `meshopt-compare` run.
  - track the A1 simplifier outliers, A2 sloppy simplifier and A3 small-mesh warm-up in the same single-thread comparison.

    | Fixture and targets | Operation or mode | MeshForge / meshoptimizer (ms) | Ratio |
    |---|---|---:|---:|
    | Suzanne at 50% | Positions only | 0.152 / 0.059 | 2.58× |
    | Million-triangle sphere at 50% | Positions only | 354.322 / 145.614 | 2.43× |
    | Million-triangle sphere at 50% | Normals and UV0 | 524.189 / 217.788 | 2.41× |
    | Full Stanford dragon, 50%, 10% and 1% | Sloppy | 312.693 / 125.827 | 2.485× |
    | 16 asset/target pairs with meshoptimizer time >5 ms | Sloppy | 71.131 / 27.573 | 2.58× |
    | 9 pairs with meshoptimizer time ≤5 ms | Overdraw, 1.05 | 1.150 / 0.373 | 3.085× |
    | Suzanne (smallest local reorder) | Meshlet locality | 0.402 / 0.113 | 3.548× |

    A3's larger pairs pass on both operations. Track the short-run warm-up here.
    [A3 measurements](performance-profile.md#a3-overdraw-and-meshlet-locality)

    The sloppy rows use geometric means of paired timings. The 2× gate covers the full
    A set. JVM warm-up accounts for most of the small-mesh gap. At the 50% target,
    150 additional warm-ups reduced Suzanne's ratio from 32.0× to 7.7× and Cow's
    from 11.0× to 2.8×. [A2 measurements](performance-profile.md#a2-grid-simplification-and-lod-chains)

  - track OPT-3’s short-mesh timings on cow, Suzanne and teapot. The nine native ≤5 ms
    rows measured 2.560× for shadow indices and 2.749× for exact remaps. The five native >5 ms
    rows measured 1.318× and 1.525×. [P7 measurements](performance-profile.md#p7-shadow-indices-and-exact-weld)

  - every Part 2 guard value holds.

**OPT-3: Shadow index buffers and exact weld (review M5).**
- A position-only index buffer, and an exact weld path that hashes the raw bits.
- **References:** `generateShadowIndexBuffer` and `generateVertexRemap`.
- **Acceptance:** unique-vertex counts identical to meshoptimizer's, in at most 2× its time.

## C. Virtualized geometry

**CLOD-1: Cluster partitioning.**
- Group meshlets into groups of a target size by adjacency and position.
- **Reference:** `partitionClusters`.
- **Acceptance:** the distribution of group sizes is comparable to meshoptimizer's, and the
  result is deterministic.

**CLOD-2: Building the hierarchy.**
- Each level does the following:
  1. partition the clusters into groups;
  2. merge each group;
  3. simplify it to about 50%, with the group border locked (SIMP-1);
  4. re-cluster the result;
  5. record each parent's and child's error.
- **Acceptance:**
  - error is monotonic from child to parent;
  - for each mesh, average per-level triangle reduction is within 10 percentage points of its TOOL-2 reference;
  - total clusters and triangles are within 10% of the TOOL-2 reference hierarchy;
  - the result is deterministic and the build runs in parallel.

**CLOD-3: Error bounds and a reference for choosing detail.**
- Conservative bounding spheres for projecting error to the screen.
- A CPU reference that picks the clusters to draw for a given camera and error threshold.
- **Acceptance:**
  - at every threshold tested, the selected clusters form a mesh with no cracks: boundary edges
    match the original's;
  - the screen-space error stays at or below the threshold.

**CLOD-4: Runtime contract with DynamisGPU.**
- Descriptors for clusters and groups, and a bounding-volume hierarchy over groups, documented
  as a layout spec.
- DynamisGPU implements the GPU culling and level selection in its own repository.
- **Acceptance:**
  - the spec document exists;
  - MeshForge's encoder tests pass;
  - a DynamisGPU test on its mock backend selects the same clusters as CLOD-3's reference.

## D. Streaming

MeshForge encodes geometry pages. DynamisAssetPipeline cooks them into assets. DynamisContent
owns asset residency, memory-maps the cooked pages and streams them. DynamisGPU uploads the
pages and decodes them on the GPU.

**STRM-1: Quantization (review M6).**
- Quantize positions on a grid shared across the whole mesh, then store them as offsets within
  each cluster. Vertices shared between clusters must dequantize identically, or the clusters
  crack apart.
- Octahedral normals, with an optional quaternion encoding that packs normal and tangent
  together.
- 16-bit UVs and 8-bit colours.
- **Acceptance:**
  - zero cracks;
  - position error at most half a grid step;
  - the size reduction is reported.

**STRM-2: Codec (review M7).**
- Vertex and index encoders and decoders, plus the octahedral, quaternion, exponent and colour
  filters, bit-compatible with meshoptimizer (RD3).
- **Acceptance:**
  - bit-exact decoding of meshoptimizer-encoded data;
  - the compression ratio is within 5% of meshoptimizer's;
  - decoding runs at 1 GB/s or more per core in Java;
  - corrupt input is rejected without reading out of bounds.

**STRM-3: Page format.**
- Fixed-size pages of clusters and hierarchy (128 KB is a common choice), with a CRC32C per page
  and links between pages.
- It is versioned in MGI 2.0, with a written spec.
- **Acceptance:**
  - pages round-trip;
  - any single page can be read on its own;
  - a corrupt page is rejected;
  - the format is fuzzed under TOOL-3.

**STRM-4: Memory-mapped, zero-copy loading.**
- DynamisContent maps cooked MGI pages as memory segments and hands slices to DynamisGPU staging without
  copying.
- **Acceptance:**
  - activation is limited by I/O;
  - no heap allocation per page in steady state, shown by an allocation test.

**STRM-5: Position-only stream.**
- Implement the `MULTI_STREAM` layout, with a position-only stream that works together with
  OPT-3.
- **Acceptance:** the depth-pass layout tests pass, and positions are byte-identical with the
  interleaved layout.

**ING-1: Compressed glTF.**
- DynamisGltf owns compressed glTF ingestion. It decodes `EXT_meshopt_compression` and its KHR
  successor using the STRM-2 codec. MeshForge consumes the decoded accessors.
- **Acceptance:** for each corpus glTF, load the same `gltfpack -cc` file through DynamisGltf
  and through native scalar meshoptimizer v1.0 expansion (SIMD and FP contraction disabled). Both paths must produce exactly equal
  `MeshData`. Report the authored-source CRC separately. gltfpack rewrites geometry during packing.

## E. Content fidelity

**NRM-1. Normal weighting**
- Implement `AREA` (default), `ANGLE` and `AREA_ANGLE` natively in MeshForge.
- Include the selected mode in the bake cache identity.
- **Acceptance.** Subdividing a planar face preserves the angle-weighted normal at existing
  vertices, including vertices shared with a non-coplanar face. The default produces the
  existing normals and golden bake CRCs.

**TAN-1: MikkTSpace (review M4).**
- MikkTSpace’s normalized, angle-weighted accumulation supersedes the current Lengyel weighting
  as the realtime default and receives its own bake version.
- A Java port of the reference implementation, which is under a permissive zlib-style license;
  keep its attribution.
- **Acceptance:**
  - it matches the reference C output within 1e-4, including vertex splits, on the corpus;
  - on Khronos `NormalTangentMirrorTest`, at least 99.9% of corners agree with the authored
    tangents on direction and handedness;
  - it becomes the realtime default (RD8).

**ANIM-1: Skin weights (review M8).**
- Retain four influences and renormalize. Support float weights and largest-remainder U8.
- Eight influences, U16 weights and bone-palette splitting wait until a consumer needs them.
- **Acceptance:** U8 weights sum to 255. After limiting and quantization, the largest vertex
  displacement from the unlimited float skin on Khronos poses is at most 0.5% of the
  bind-pose bounding-box diagonal.

**ANIM-2: Morph-target compression — when a consumer needs it.**
- Sparse deltas that store only the vertices that move, with quantization.
- **Acceptance:** lossless index round-trip, and a delta error within the quantization step.

**ANIM-3: Bounds for deforming meshes (review M10).**
- Bounds that include morph extents and caller-supplied skinned-pose envelopes. The envelopes
  come from Animis.
- Compute tighter spheres with Vectrix `BoundingVolumes` and its Welzl sphere implementation.
- **Reference:** `computeSphereBounds`.
- **Acceptance:** no deformed geometry falls outside its bounds in the test poses, and sphere
  radius is at most 1.01× meshoptimizer's.

**ING-2: `EXT_mesh_gpu_instancing` — when a consumer needs it.**
- Expose instance transforms as data, instead of baking copies of the mesh.
- **Acceptance:** the instance count and transforms match the Khronos sample.

**OPT-4: Spatial sort — when a consumer needs it.**
- Sort unordered triangles and points before welding and clustering.
- **References:** `spatialSortRemap` and `spatialSortTriangles`.

## F. Differentiators (when a consumer needs them)

- **GEN-1: isosurface op** (integration plan W9). Watertight output, error within one grid step,
  deterministic.
- **GEN-2: lightmap UV generation.** Chart packing, for projects that bake lighting.
- **GEN-3: ray-tracing prep.** Opaque flags, layouts friendly to acceleration-structure
  compaction, and simplified proxies through SIMP.
- **GEN-4: impostor capture data.** Octahedral view directions and bounds.
- **GEN-5: mesh repair.** Detect non-manifold edges, remove duplicate triangles, report
  T-junctions.
- **ING-3: Draco decoding.** Only if content requires it (RD9).

## Performance targets

Measure on the reference machine with the TOOL-2 modes. Record the machine and JDK in every pull
request. Single-thread figures compare against meshoptimizer's single-thread time. The vertex-cache and meshlet rows use the baseline dragon on the M4 Max at A0 commit `8924350`.

| Measure | Today | Target | Milestone |
|---|---|---|---|
| Vertex cache, single thread | 2.19× | ≤ 2× in the same `meshopt-compare` run | B |
| Meshlets, single thread | 2.26× | ≤ 2× in the same `meshopt-compare` run | B |
| Simplification with attributes | — | Geometric means ≤ 2× time and ≤ 1.05× each for worst-point and RMS Hausdorff at comparable resolution | A |
| Sloppy simplification | — | geometric means ≤ 2× time and ≤ 1.2× sampled maximum and RMS Hausdorff error at equal triangle count | A |
| Overdraw optimization | — | ≤ 2× time; overdraw within 2% | A |
| Meshlets and simplification, all cores | — | ≥ 3× speed-up on 8+ cores; faster than meshoptimizer single-threaded | B |
| Cluster hierarchy build | — | Within 10% of the reference on cluster and triangle totals; parallel | C |
| Decoding | — | ≥ 1 GB/s per core; within 5% of meshoptimizer's ratio | D |
| Largest mesh | 50M vertices | 100M+ triangles out of core under `-Xmx4g` | When a consumer needs it |
| Activating cached data | MGI fast path | Memory-mapped and zero-copy, limited by I/O | D |
| Quality guards | ACMR within 1.5%; cone culling within 2.5% | Equal or better throughout | All |
| Determinism | Single-threaded, deterministic | Identical bytes at any thread count | B onward |

## Out of scope

- FBX and USD parsers (RD5).
- GPU kernels for decoding, culling and level selection, which belong to DynamisGPU.
- Shading and materials, which belong to the renderer.
- Collision shapes and convex decomposition, which belong to DynamisCollision. MeshForge may
  supply simplified input for them.
- Scene graphs and instance placement beyond ING-2, which belong to DynamisSceneGraph and
  DynamisAssetPipeline.

## Status

| Milestone | Work order | Release | State |
|---|---|---|---|
| A. Measure and simplify | [Work order](meshforge-milestone-a-work-order.md) | [2.0.0-alpha.3](releases/2.0.0-alpha.3.md) | Accepted |
| B. Scale architecture | [Work order](meshforge-milestone-b-work-order.md) | 2.0.0 | Issued |
| C. Virtualized geometry | | 2.1.0 | Not started |
| D. Streaming | | 2.2.0 | Not started |
| E. Content fidelity | | 2.3.0, or interleaved | Not started |
| F. Differentiators | | When needed | Not started |
