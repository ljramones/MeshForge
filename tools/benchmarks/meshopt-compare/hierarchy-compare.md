# P12 hierarchy comparison

`ClusterHierarchy.build(mesh)` uses the common ForkJoinPool. The overload with an
`Executor` supports a dedicated pool or `Runnable::run` for a serial build. Each draw
has its own refinement DAG. A cluster’s `group()` identifies the group containing it;
`refinedGroup()` identifies the complete finer group replaced by the cluster, or is -1
for a leaf. Several coarse clusters can refer to the same finer group. Group IDs index
`groups()`, whose contiguous ranges index `clusters()`. Cluster indices are read-only
views addressing the source mesh. `Group.draw()` preserves the original submesh index,
uses zero for the implicit whole-mesh draw and -1 for unassigned gaps.

The sphere and error of a coarse cluster come from its refined group. The parent sphere
encloses the child spheres. Its error is the maximum of the children’s actual errors and
the simplifier’s absolute error. A terminal group stores the upstream `Float.MAX_VALUE`
selection threshold in its parent bounds. Its clusters keep their actual errors.
Leaves use the MeshForge meshlet builder’s enclosing spheres.

## Acceptance

Both builds consume the original A-set assets through MeshForge’s loader, including
P10’s RevitHouse pre-weld. NORMAL and UV0 have unit component weights when present.
Shared group borders use exact XYZ position representatives so split UV and normal
vertices agree. Positions shared across source draws stay locked. Each group targets
half its triangles; a group retaining more than 85% becomes terminal. The Java build
uses the existing MeshForge meshlet builder and simplifier and the P11 partitioner.
[Native P10 configuration](cluster-reference.md)

- Sum P10’s `new_clusters` and `new_triangles` across all levels. Count each emitted
  cluster once. The Java totals must each be within 10% on every mesh.
- Compute consecutive percentage reductions on complete drawable triangle cuts, including
  earlier terminal groups. Average these percentages over that mesh’s non-leaf levels.
  Compare each implementation’s own mean, allowing a 10 percentage point difference.
- Check every coarse cluster against every actual child in its refined group. CRC32C
  covers ordered group ranges, draws, topology, vertex counts, refinement IDs, levels,
  and the raw float words of own and parent bounds/errors, in little-endian order. Each corpus CRC must repeat
  in three fresh JVMs at each of 1, 2, 8 and 16 active processors.
- Times are medians of three fresh JVMs per mesh and processor setting after one full
  warm-up on the same asset in each JVM. Both timed paths build the hierarchy and retain
  its geometry and bounds. Import, pre-weld and result auditing are outside the timers.
  Java timing starts at the in-memory MeshData API. Native timing starts with the flat
  arrays from P10’s loader adapter, before position remapping and draw compaction.
  The native reference is upstream’s serial `clodBuild` in both processor settings.

## Reproduction

Use JDK 25, the pinned corpus and a C++17 compiler. Prepare an empty scratch directory,
then run both the corpus determinism sweep and the timings in the foreground through the shared bounded benchmark lock on the M4 Max. Set `lock_wrapper` to the path of the host’s bounded Python lock wrapper.

```sh
tool=tools/benchmarks/meshopt-compare
scratch=$(mktemp -d)
"$tool/prepare-hierarchy.sh" "$scratch"
python3 "$lock_wrapper" python3 "$tool/determinism.py" -- python3 "$tool/hierarchy-sample.py" java "$scratch"
for threads in 1 16; do
  for repeat in 1 2 3; do
    python3 "$lock_wrapper" python3 "$tool/hierarchy-sample.py" native "$scratch" --threads "$threads"
  done
done
python3 "$tool/score-hierarchy.py" "$scratch"
```

[Per-mesh acceptance results](results/p12-hierarchy.tsv) · [Twelve CRC runs in corpus order](results/p12-determinism.txt)
