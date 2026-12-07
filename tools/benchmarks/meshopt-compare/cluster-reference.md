# Milestone C reference measurements

Run from the MeshForge checkout with JDK 25, a C++17 compiler, and the A-set corpus fetched.
Both commands print tab-separated data to standard output. Pass mesh paths to select a subset.

```sh
tools/benchmarks/meshopt-compare/run.sh partition > tools/benchmarks/meshopt-compare/results/p10-partition.tsv
tools/benchmarks/meshopt-compare/run.sh clod > tools/benchmarks/meshopt-compare/results/p10-clod.tsv
python3 tools/benchmarks/meshopt-compare/test-cluster-reference.py
```

The launcher builds native meshoptimizer v1.0 at `73583c335e541c139821d0de2bf5f12960a04941`
with `-O2 -DMESHOPTIMIZER_NO_SIMD -ffp-contract=off`. It verifies the source archive against
SHA-256 `a1fa86eb2faaac14ce6259d72a1a3a7dcf9c7f02b1778f19a366aeba10d82425` before
compiling it in scratch space. For offline use, set `MESHOPT_REFERENCE_ARCHIVE` to a copy of
that archive. Java loads the same indexed geometry as the Milestone A modes, including the
RevitHouse pre-weld at 1e-6. Draws are processed separately; gaps are separate unassigned
ranges. Each draw numbers its used vertices in first-use order.

## Native configuration

- Both modes use 64 vertices, 124 triangles and cone weight zero per meshlet. The target group
  size is 16 meshlets. Partition adjacency uses exact position representatives, including
  coincident vertices at attribute seams. Spatial merging uses vertex positions.
- `partition` calls `meshopt_buildMeshlets`, optimizes local meshlet order and calls
  `meshopt_partitionClusters` on every nonempty draw. Each histogram entry gives a group
  size and the number of groups of that size.
- `clod` runs upstream `clodBuild`. Its Flex builder with equal minimum and maximum triangles
  and a zero split factor is the implementation of `meshopt_buildMeshlets`. At each level
  the example partitions the active meshlets, locks shared group-border positions across
  attribute seams, simplifies merged groups with `meshopt_simplifyWithAttributes`, and
  builds coarse meshlets. Shared positions between draws are permanently locked. Supplied
  NORMAL and UV0 components carry unit weight. The simplifier uses sparse, absolute-error
  mode, with permissive simplification and sloppy fallback disabled.
- The upstream target is half the triangles. A group keeping more than 85% of its input
  triangles becomes terminal. The example places any remaining set of at most 16 meshlets
  in one group; the standalone mode measures the partition function directly, including
  for small inputs. [Upstream cluster-LOD example](https://github.com/zeux/meshoptimizer/blob/73583c335e541c139821d0de2bf5f12960a04941/demo/clusterlod.h)

## Reading the hierarchy table

Level zero is the authored geometry after the standard corpus import. `new_*` counts the
clusters first present at that depth. `terminal_*` is the subset which will remain drawable
at every coarser cut. `cut_clusters` and `cut_triangles` include the current level and all
earlier terminal geometry. `reduction_pct` compares consecutive complete triangle totals.
Late cuts can therefore reduce by less than 40% as branches stop simplifying.

`max_error_absolute` is the largest cluster error in the complete cut, in mesh units.
Leaves have zero error. The native defaults take the maximum of the group’s finer errors
and the current simplification error. The terminal group’s infinite selection threshold
is excluded. Each coarse cluster’s actual error is checked against every child in its
refined group. `links_checked` counts those pairs and `violations` counts decreases.
Monotonicity and reduction are inapplicable on the leaf row. The histogram is over the new
clusters at that depth. CRC32C covers ordered membership and topology in partition mode and
group boundaries, terminal markers, refinement IDs, errors and topology at each CLOD depth.
