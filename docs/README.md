# Docs Index

Last updated 2026-12-06

## Releases

- [MeshForge 2.0.0-alpha.3](releases/2.0.0-alpha.3.md) includes the preview bundle, Milestone A comparisons and determinism results.
- [MeshForge 1.3.0](releases/1.3.0.md) includes the Maven bundle installation and upgrade guide.

## Core

- `API.md` - top-level public API reference
- `TECHNOLOGY_EXPLAINER.md` - architecture rationale and integration guide
- `docs/meshforge-v1-architecture.md` - v1 runtime geometry subsystem summary and canonical contracts
- `docs/api.md` - current API shape and usage flow
- `docs/meshforge-architecture.md` - authoring/runtime model split and boundaries
- `docs/internal-storage.md` - internal data representation
- `docs/boundaries.md` - cross-library boundary rules
- `docs/adr/0001-library-boundaries.md` - accepted boundary ADR
- `docs/adr/0002-runtime-geometry-layout.md` - accepted runtime layout ADR
- `docs/meshforge-noise-gpu-integration-plan.md` - how MeshForge, FastNoiseLite Nouveau and DynamisGPU fit together, with work items for Terrain, Sky and VFX

## Performance

- [M4 Max MeshForge benchmarks](meshforge-backend-benchmarks.md) covers CPU geometry work and native Metal and Vulkan asset activation.
- `docs/performance-profile.md` - measurement rules and profiler workflow
- `docs/perf-baseline.md` - baseline policy and tracked benchmark values
- [2026-12-03 MeshForge review](meshforge-review-2026-12-03.md) - full code review with findings, measured comparison against meshoptimizer, and suggested order of work
- [2026-12-03 work order](meshforge-review-2026-12-03-work-order.md) - phased work order for fixing the review findings, with defaults, targets and a status table
- [meshoptimizer comparison](../tools/benchmarks/meshopt-compare/README.md) - side-by-side MeshForge vs meshoptimizer comparison on any mesh
- `perf/baseline.csv` - perf-gate input

## Loaders and Fixtures

- `docs/loader-roadmap.md` - implemented vs placeholder loader formats
- `docs/mesh-fixtures.md` - fixture sources and repository layout
- `docs/runtime-geometry-cache-lifecycle.md` - historical 1.x sidecar placement, validation and rebuild policy
- `docs/runtime-geometry-flow.md` - canonical loader -> payload -> upload-plan engine flow
- `docs/stress-guarantees.md` - stress/fuzz guardrails and failure contract

## Planning / History

- [Dynamis restructure work order](dynamis-restructure-work-order.md) sets the acceptance checks and release rules through MeshForge 2.0.
- [Restructure Amendment 1](dynamis-restructure-amendment-2026-12-04.md) gives the current execution order, DynamisGPU and NNJava responsibilities, and G0 status.
- [Dynamis boundary audit](dynamis-boundary-audit-2026-12-04.md) records the findings and ownership decisions behind the restructure.
- [MeshForge AAA geometry roadmap](meshforge-aaa-roadmap.md) describes the approved geometry milestones.
- [Milestone B work order](meshforge-milestone-b-work-order.md) sets the storage, threading and performance gates for 2.0.0.
- [Milestone A work order](meshforge-milestone-a-work-order.md) sets the corpus, measurement rules and simplification acceptance checks.

- [MeshForge 1.3 release and API work order](meshforge-1.3-release-and-api-work-order.md) records the completed release and consumer upgrades, and the performance guards carried into the restructure.

- `docs/meshforge-mgi-v1-design.md` - canonical MeshForge Geometry Ingest (MGI) v1 format design
- `docs/meshforge-mgi-performance-results.md` - measured OBJ vs MGI vs runtime-only activation results and conclusions
- `docs/meshforge-meshlets-v1-plan.md` - meshlets v1 prototype goals, non-goals, and benchmark plan
- `docs/meshforge-mgi-fastpath-plan.md` - trusted runtime fast path design and phased rollout
- `docs/meshforge-mgi-meshlet-extension-plan.md` - meshlet extension architecture and chunk model
- `docs/meshforge-mgi-meshlet-benchmark-results.md` - runtime generation vs prebaked meshlet load results
- `docs/meshforge-capability-priority.md` - geometry subsystem capability priority roadmap
- `docs/meshforge-tessellation-subdivision-foundation.md` - tessellation/subdivision metadata and runtime handoff foundation

- `docs/roadmap.md` - active and next priorities
- `docs/plan-v1.md` - historical v1 completion snapshot
- `docs/release-notes-v1.0.0.md` - v1 release notes
- `docs/v2-clustered-runtime-contract.md` - v2 clustered runtime contract draft
- `docs/v2-clustered-cache-strategy.md` - v2 clustered cache strategy draft
- `docs/v2-lod-chunking-outline.md` - v2 LOD/chunking phased outline
