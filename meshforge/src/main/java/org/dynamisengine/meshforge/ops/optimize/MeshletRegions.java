package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;

import org.dynamisengine.meshforge.ops.parallel.ParallelTasks;
import org.dynamisengine.meshforge.ops.parallel.TriangleSubset;
import org.dynamisengine.meshforge.ops.parallel.TriangleRegions;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** Spatial regions write disjoint index ranges and publish descriptors in draw order. */
final class MeshletRegions {
    private MeshletRegions() {}

    static void build(int[] indices, Submesh draw, int owner, float[] positions, int stride,
                      int maxVerts, int maxTris, Executor executor, List<Meshlet> meshlets, int[] ordered) {
        int[] spatial = TriangleRegions.spatialOrder(indices, draw, positions, stride);
        int regions = Math.ceilDiv(spatial.length, TriangleRegions.REGION_INDICES);
        @SuppressWarnings("unchecked")
        List<Meshlet>[] results = (List<Meshlet>[]) new List<?>[regions];
        ParallelTasks.run(executor, regions, i -> {
            int first = i * TriangleRegions.REGION_INDICES;
            int count = Math.min(TriangleRegions.REGION_INDICES, spatial.length - first);
            results[i] = buildRegion(spatial, first, count, owner, positions, stride,
                maxVerts, maxTris, ordered, draw.firstIndex() + first);
        });
        for (var result : results) meshlets.addAll(result);
    }

    static List<Meshlet> buildRegion(int[] indices, int first, int count, int owner,
                                             float[] positions, int stride, int maxVerts, int maxTris,
                                             int[] ordered, int outputStart) {
        var subset = TriangleSubset.of(indices, first, first + count, positions.length / stride);
        var result = new ArrayList<Meshlet>();
        new MeshletBuilder(subset.corners(), 0, count, positions, stride, maxVerts, maxTris,
            new MeshletBuilder.Workspace(subset.original().length), subset.original())
            .build(owner, result, ordered, outputStart);
        return result;
    }
}
