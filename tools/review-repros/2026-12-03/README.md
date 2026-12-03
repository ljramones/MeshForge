# Repro programs for the 2026-12-03 review

These are standalone programs that reproduced the findings in
`docs/meshforge-review-2026-12-03.md`. Each one runs against the current build and prints what
happens.

Use them in two ways:
- As the starting point for a regression test. Turn the case into a JUnit test in the owning
  module before fixing it.
- To check a fix. After the fix, the printed output should show correct behaviour.

```bash
tools/review-repros/2026-12-03/run.sh core/Repro1.java              # all cases in the file
tools/review-repros/2026-12-03/run.sh core/Repro1.java submeshGap   # one case
tools/review-repros/2026-12-03/run.sh loader/Perf.java              # defaults to fixtures/
```

How `run.sh` sets up each run:
- It compiles the four modules if they haven't been compiled, and builds the classpath.
- It gives programs that write test files a fresh temp directory.
- It uses `-Xmx1g` by default, so the out-of-memory repros fail quickly. Override with
  `REPRO_JAVA_OPTS`.

These are not tests and not part of the build. Delete this folder once every finding has a real
regression test.

## Which program covers which finding

| Program | Findings | Cases |
|---|---|---|
| `core/Repro1.java` | F1, F5, F6, F7, F8, D3, D9 | `submeshGap`, `submeshOverlap`, `normalsSeam`, `normalsCube`, `tangentZeroUv`, `weldChain`, `weldDegenerate`, `unsigned`, `cone`, `meshletMaterial`, `tangent3` |
| `core/Repro2.java` | P2, P3, P1 | `weld`, `cluster`, `vcache`. `cluster` takes minutes by design. |
| `core/Repro3.java` | F6 | Ridge with and without a UV seam, through `Pipelines.realtime` |
| `core/Repro4.java` | D1, P1 | Input mutation by `Pipelines.realtime`; vertex-cache timing at 180k triangles |
| `core/Repro5.java` | F1 | `removeDegenerates` and `optimizeMeshletOrder` with an uncovered triangle |
| `core/Repro6.java` | F7 | Tangents on a mirrored-UV plane |
| `loader/StlRepro.java` | L1, L9 | ASCII STL read through a path; `vertex\t` lines |
| `loader/ObjRepro.java` | L2, L6, L11 | UVs and normals, negative indices, continuation lines, concave faces, long and huge numbers |
| `loader/GltfRepro.java` | L4, L5, L9, R4, R5, D5 | External `.bin`, normalized and quantized accessors, sparse, missing bufferView, strips, index count not a multiple of 3, overflow, deep nesting, two meshes |
| `loader/MeshoptRepro.java` | L3, R4 | Spec-conformant meshopt streams, missing filters and modes, octahedral scratch reuse, decode bomb |
| `loader/MergeRepro.java` | L10 | Missing WEIGHTS on one primitive; shared accessor duplication |
| `loader/PlyOffRepro.java` | L7, L8, R4 | Property and element order, face prefix property, binary PLY, OFF variants, huge counts |
| `loader/Perf.java` | strengths, D5 | Fast vs legacy OBJ, binary STL, glTF timings. Its argument is `fixtures/`. |
| `pack-cache-mgi/Cache.java` | F2, R1, R6 | Sidecar collision, older-mtime replacement, corrupt ordinals and counts, out-of-range index, read-only directory |
| `pack-cache-mgi/Mgi.java` | R2, R3, F9 | Hostile header and table counts, meshlet offset, NaN through the trusted path, dropped attributes and material IDs |
| `pack-cache-mgi/Pack.java` | F3, F11, P4, P5, D2 | Packer byte parity, workspace reuse padding, stride padding, index 0xFFFF, index byte size, empty index array, meshlet spec through the loader |
| `pack-cache-mgi/Plan.java` | F12 | Stale `RuntimePackPlan` after mesh edits |
| `pack-cache-mgi/Meshlet.java` | F4 | Meshlets spanning two materials |
| `pack-cache-mgi/Joints.java` | F10 | UNORM8 weight sums; joint index above 255 |
| `pack-cache-mgi/Quant.java` | F10, strengths | F16 UV error; Half and octahedral exhaustive checks |
| `pack-cache-mgi/Bench.java` | P5 | SIMD vs scalar normal packing |
