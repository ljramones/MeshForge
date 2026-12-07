package org.dynamisengine.meshforge.ops.simplify;

import java.util.concurrent.Executor;
import java.util.function.IntConsumer;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.ops.parallel.ParallelTasks;
import org.dynamisengine.meshforge.ops.parallel.TriangleRegions;
import org.dynamisengine.meshforge.ops.parallel.TriangleSubset;

/** Reduce region interiors independently, then simplify across the formerly locked boundaries. */
final class SimplifyRegions {
    private SimplifyRegions() {}

    static MeshSimplifier.Result reduce(int[] output, int[] indices, int first, int count, float[] xyz,
                                        float[] attributes, float[] weights, byte[] flags, int target,
                                        SimplifyOptions.Constraints limits, Executor executor, IntConsumer flaggedFaces) {
        if (xyz.length / 3 > count) {
            // Bound the position table by the active draw when many sparse draws run together.
            var subset = TriangleSubset.of(indices, first, first + count, xyz.length / 3);
            byte[] localFlags = null;
            if (flags != null) {
                localFlags = new byte[subset.original().length];
                for (int i = 0; i < localFlags.length; i++) localFlags[i] = flags[subset.original()[i]];
            }
            int width = weights == null ? 0 : weights.length;
            var result = reduce(output, subset.corners(), 0, count, subset.gather(xyz, 3),
                width == 0 ? null : subset.gather(attributes, width), weights, localFlags, target, limits, executor, flaggedFaces);
            for (int i = 0; i < result.indexCount(); i++) output[i] = subset.original()[output[i]];
            return result;
        }
        // Both preparations read the original positions. Run them independently before
        // classifying which exact positions occur on more than one region.
        int[][] prepared = new int[2][];
        ParallelTasks.run(executor, 2, i -> {
            if (i == 0) prepared[0] = TriangleRegions.spatialOrder(indices, new Submesh(first, count, null), xyz, 3, executor);
            else prepared[1] = TriangleSubset.representatives(xyz, executor);
        });
        int[] ordered = prepared[0], root = prepared[1];
        int[] owner = new int[root.length];
        byte[] locks = new byte[root.length];
        float[] min = {Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY};
        float[] max = {Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
        int block = TriangleRegions.REGION_INDICES;
        int regions = Math.ceilDiv(count, block);
        for (int r = 0; r < regions; r++) {
            int start = r * block, size = Math.min(block, count - start);
            for (int i = start; i < start + size; i++) {
                int v = ordered[i], p = root[v];
                if (owner[p] != 0 && owner[p] != r + 1) {
                    owner[p] = -1;
                    locks[p] |= MeshSimplifier.LOCK;
                }
                if (flags != null) locks[p] |= flags[v];
                if (owner[p] == 0) {
                    for (int k = 0; k < 3; k++) {
                        min[k] = Math.min(min[k], xyz[3*v+k]);
                        max[k] = Math.max(max[k], xyz[3*v+k]);
                    }
                    owner[p] = r + 1;
                }
            }
        }
        // Preserve an entire welded seam even when different vertex IDs author the two wedges.
        for (int v = 0; v < locks.length; v++) locks[v] = locks[root[v]];
        double extent = Math.max(max[0]-min[0], Math.max(max[1]-min[1], max[2]-min[2]));
        double units = limits.absoluteError() ? 1 : extent;
        double budget = units == 0 ? 0 : limits.maxError() * units;
        var localLimits = absoluteLimits(limits, budget);
        var results = new MeshSimplifier.Result[regions];
        int[][] chunks = new int[regions][];
        // Leave a small share of the requested collapses for the draw-wide boundary pass.
        // With locked borders, a tiny per-region target can spend almost every surviving
        // triangle on its seam and flatten the interior. Unlock the draw before that point.
        int interiorTarget = Math.max(3 * (count / 12), target + 3 * ((count - target) / 3 / 100));
        ParallelTasks.run(executor, regions, r -> {
            int start = r * block, size = Math.min(block, count - start);
            int localTarget = 3 * (int)Math.round((double)(size / 3) * interiorTarget / count);
            int[] local = new int[size];
            results[r] = MeshSimplifier.simplify(local, ordered, start, size, xyz, attributes, weights,
                locks, localTarget, localLimits, null, flaggedFaces);
            chunks[r] = local;
        });
        int used = 0;
        double error = 0;
        for (int i = 0; i < regions; i++) {
            int size = results[i].indexCount();
            System.arraycopy(chunks[i], 0, output, used, size);
            used += size;
            error = Math.max(error, results[i].error());
        }
        var reason = MeshSimplifier.StopReason.TARGET_REACHED;
        if (used > target) {
            var finalLimits = absoluteLimits(limits, Math.max(0, budget - error));
            if (target >= count / 4) {
                int interior = 0;
                // Gather every triangle incident to a former seam. Only seam positions may
                // move in this pass, so the remaining triangles can be copied verbatim.
                int seamSize = 0;
                for (int i = 0; i < used; i += 3) {
                    boolean seam = owner[root[output[i]]] < 0 || owner[root[output[i+1]]] < 0
                        || owner[root[output[i+2]]] < 0;
                    if (seam) {
                        System.arraycopy(output, i, ordered, seamSize, 3);
                        seamSize += 3;
                    } else {
                        System.arraycopy(output, i, output, interior, 3);
                        interior += 3;
                    }
                }
                for (int v = 0; v < locks.length; v++) {
                    locks[v] = owner[root[v]] < 0 ? (flags == null ? 0 : flags[v]) : MeshSimplifier.LOCK;
                }
                var seamResult = MeshSimplifier.simplify(ordered, ordered, 0, seamSize, xyz, attributes, weights,
                    locks, Math.max(0, target - interior), finalLimits, null, flaggedFaces);
                used = interior + seamResult.indexCount();
                System.arraycopy(ordered, 0, output, interior, seamResult.indexCount());
                error += seamResult.error();
                finalLimits = absoluteLimits(limits, Math.max(0, budget - error));
            }
            if (used <= target) return new MeshSimplifier.Result(used, units == 0 ? 0 : error / units, reason);
            // Very low targets, or seams that could not absorb their quota, need the entire draw.
            var result = MeshSimplifier.simplify(output, output, 0, used, xyz, attributes, weights,
                flags, target, finalLimits, null, flaggedFaces);
            used = result.indexCount();
            error += result.error();
            reason = result.reason();
        }
        return new MeshSimplifier.Result(used, units == 0 ? 0 : error / units, reason);
    }

    private static SimplifyOptions.Constraints absoluteLimits(SimplifyOptions.Constraints limits, double budget) {
        float bounded = (float)Math.min(Float.MAX_VALUE, budget);
        if (bounded > budget) bounded = Math.nextDown(bounded);
        return new SimplifyOptions.Constraints(bounded, true, limits.lockBorder(), limits.prune());
    }
}
