# MeshForge Phase 2 GPU Meshlet Visibility Foundation

## Clustered meshlet layout

`MeshletVisibilityUploadPrep.fromMeshlets(view)` writes 17 little-endian floats per meshlet.
The six AABB components come first, followed by sphere center XYZ and radius, cone apex XYZ,
axis XYZ and cutoff. The payload retains the immutable meshlet view for building topology buffers.
The six-float `fromMeshletBounds` entry point remains available for AABB-only consumers.

| Descriptor byte offset | Little-endian fields |
|---:|---|
| 0 | Five int32 values for first triangle, triangle count, first index, index count and local vertex count |
| 20 | Three int32 values for submesh index, vertex-remap offset in elements and local-triangle offset in bytes |
| 32 | Six float32 AABB values, minimum XYZ then maximum XYZ |
| 56 | Eleven float32 sphere and cone components in visibility order |

`MeshletBuffers.packDescriptors` aligns the 100-byte record to the requested stride.
`packVertices` concatenates uint32 parent-vertex indices. `packTriangles` concatenates triples
of uint8 local indices in the same descriptor order. MeshForge prepares these buffers for
DynamisGPU to upload on either backend.

For perspective culling, reject when `dot(normalize(apex - camera), axis) >= cutoff`.
For orthographic culling use the normalized direction from camera toward geometry. A cutoff of
one disables cone rejection, including on legacy AABB-only input. A flat front-facing meshlet
has cutoff zero and a negative view-axis dot product. `MeshletCullBounds.rejectsCamera` and
`rejectsDirection` implement these tests. [meshoptimizer cluster culling](https://github.com/zeux/meshoptimizer#cluster-culling)

## Purpose
Introduce the minimal data and upload-preparation seam required for future GPU-driven meshlet visibility, without implementing compute visibility or draw integration yet.

Boundary rule:
- MeshForge prepares payloads.
- DynamisGPU performs upload, binding, dispatch, synchronization, and execution.

## Phase 1 Baseline
Phase 1 is complete and provides:
- CPU frustum culling over prebaked meshlet bounds
- fixture harness and results (`RevitHouse`, `dragon`)
- measured triangle reduction with low culling overhead

This Phase 2 foundation builds on that baseline and only adds GPU-ready payload preparation.

## What This Phase Introduces

### 1) GPU Visibility Payload Model
`GpuMeshletVisibilityPayload` stores the minimal GPU-culling input payload metadata and bytes contract:
- `meshletCount`
- `boundsOffsetFloats`
- `boundsStrideFloats`
- `boundsPayload` (flattened float array)

Derived helpers:
- `boundsStrideBytes()`
- `boundsByteSize()`
- `toBoundsByteBuffer()` (little-endian direct buffer)

### 2) Upload-Prep Seam
`MeshletVisibilityUploadPrep.fromMeshletBounds(List<Aabbf>)` packs meshlet bounds into a GPU-uploadable flat representation.

AABB layout (v1):
- per-meshlet element: 6 floats
- order: `minX, minY, minZ, maxX, maxY, maxZ`
- `boundsOffsetFloats = 0`
- `boundsStrideFloats = 6`

This gives a deterministic, mechanical bridge from runtime meshlet bounds to upload-ready payload bytes.

## Invariants
- zero meshlets -> empty payload, count=0, byte size=0
- non-empty -> payload length equals `meshletCount * boundsStrideFloats` (with offset accounted for)
- all entries are packed in strict meshlet index order
- no format/schema changes required

## Tests Added
The foundation includes focused tests for:
- payload model invariant checks
- zero/one/multiple meshlet packing
- layout correctness and byte-size/stride consistency

## Explicitly Deferred
This phase does **not** implement:
- compute visibility pass
- GPU-generated visible meshlet list
- indirect draw command integration
- cone/occlusion culling
- hierarchy/LOD
- streaming policy

## MeshForge -> DynamisGPU Handoff Contract
MeshForge hands off `GpuMeshletVisibilityPayload` as the formal contract for GPU visibility input.

Contract summary:
- per-meshlet layout: `minX, minY, minZ, maxX, maxY, maxZ`
- stride: 6 floats (24 bytes)
- little-endian byte export (`toBoundsByteBuffer()`)
- deterministic meshlet index ordering
- explicit count/size metadata:
  - `meshletCount`
  - `boundsStrideFloats` / `boundsStrideBytes`
  - `boundsFloatCount` / `boundsByteSize`

Responsibilities:
- MeshForge:
  - flatten and validate meshlet bounds payload
  - expose metadata and byte-ready export
- DynamisGPU (future phase):
  - upload payload to device buffers
  - bind resources for compute visibility
  - dispatch visibility kernels
  - manage synchronization/fences and downstream execution integration

## Next Step
Use this payload seam as the input contract for a minimal compute visibility prototype:
1. upload flattened bounds payload
2. run frustum visibility compute pass
3. produce visible meshlet index list on GPU
4. compare against CPU baseline before draw integration
