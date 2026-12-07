package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import org.dynamisengine.meshforge.ops.parallel.ParallelTasks;
import org.dynamisengine.meshforge.ops.parallel.TriangleRegions;
import org.dynamisengine.meshforge.ops.parallel.TriangleSubset;
import java.util.List;

/**
 * Forsyth-style vertex cache optimization for indexed triangle lists.
 *
 * Produces reordered indices and a vertex remap, then applies attribute reorder+compaction.
 */
public final class OptimizeVertexCacheOp implements MeshOp {
    private final int cacheSize;

    /**
     * Creates a new {@code OptimizeVertexCacheOp} instance.
     */
    public OptimizeVertexCacheOp() {
        this(32);
    }

    /**
     * Creates a new {@code OptimizeVertexCacheOp} instance.
     * @param cacheSize parameter value
     */
    public OptimizeVertexCacheOp(int cacheSize) {
        this.cacheSize = Math.max(3, cacheSize);
    }

    @Override
    public String identity() {
        return MeshOp.super.identity() + "(cacheSize=" + cacheSize + ")";
    }

    @Override
    /**
     * Executes apply.
     * @param mesh parameter value
     * @param context parameter value
     * @return resulting value
     */
    public MeshData apply(MeshData mesh, MeshContext context) {
        int[] indices = mesh.indicesOrNull();
        if (indices == null || indices.length < 3) {
            int[] identity = new int[mesh.vertexCount()];
            Arrays.setAll(identity, i -> i);
            context.put("optimizeVertexCache.vertexRemap", identity);
            return mesh;
        }

        int vertexCount = mesh.vertexCount();
        List<Submesh> remappedSubmeshes = mesh.submeshes();
        int[] reorderedIndices;
        if (indices.length >= TriangleRegions.MIN_DRAW_INDICES) {
            var draws = remappedSubmeshes.isEmpty() ? List.of(new Submesh(0, indices.length, null))
                : SubmeshRanges.ordered(remappedSubmeshes, indices.length, true);
            reorderedIndices = indices.clone();
            ParallelTasks.run(context.executor(), draws.size(), i -> {
                var draw = draws.get(i);
                reorderRange(indices, reorderedIndices, draw.firstIndex(), draw.indexCount(),
                    vertexCount, cacheSize, context.executor());
            });
        } else if (remappedSubmeshes.size() <= 1) {
            reorderedIndices = SubmeshRanges.reorder(indices, remappedSubmeshes,
                slice -> optimizeOrder(slice, vertexCount, cacheSize));
        } else {
            // A material draw often uses a tiny fraction of the model's vertices. Build adjacency
            // in draw-local space and reuse the global lookup across draws.
            int[] local = new int[vertexCount];
            reorderedIndices = SubmeshRanges.reorder(indices, remappedSubmeshes,
                slice -> optimizeDraw(slice, local, cacheSize));
        }

        int[] oldToNew = new int[vertexCount];
        Arrays.fill(oldToNew, -1);
        int nextVertex = 0;
        // Preserve the vertex addressing of uncovered draws as well as their index bytes.
        if (!remappedSubmeshes.isEmpty()
            && remappedSubmeshes.stream().mapToInt(Submesh::indexCount).sum() < indices.length) {
            for (int i = 0; i < vertexCount; i++) oldToNew[i] = i;
            nextVertex = vertexCount;
        }
        for (int i = 0; i < reorderedIndices.length; i++) {
            int oldIndex = reorderedIndices[i];
            int mapped = oldToNew[oldIndex];
            if (mapped < 0) {
                mapped = nextVertex++;
                oldToNew[oldIndex] = mapped;
            }
            reorderedIndices[i] = mapped;
        }

        context.put("optimizeVertexCache.vertexRemap", oldToNew);
        context.put("optimizeVertexCache.acmrBefore", CacheMetrics.meshAcmr(indices, vertexCount, cacheSize));
        context.put("optimizeVertexCache.acmrAfter", CacheMetrics.meshAcmr(reorderedIndices, nextVertex, cacheSize));

        return CompactVerticesOp.reorderAndCompact(
            mesh,
            reorderedIndices,
            oldToNew,
            nextVertex,
            remappedSubmeshes
        );
    }

    /**
     * Executes optimizeOrder.
     * @param indices parameter value
     * @param vertexCount parameter value
     * @param cacheSize parameter value
     * @return resulting value
     */
    public static int[] optimizeOrder(int[] indices, int vertexCount, int cacheSize) {
        return optimizeOrder(indices, vertexCount, cacheSize, ForkJoinPool.commonPool());
    }

    public static int[] optimizeOrder(int[] indices, int vertexCount, int cacheSize, Executor executor) {
        if (indices.length < TriangleRegions.MIN_DRAW_INDICES)
            return optimizeInternal(indices, vertexCount, cacheSize);
        int[] output = new int[indices.length];
        reorderRange(indices, output, 0, indices.length, vertexCount, cacheSize, executor);
        return output;
    }

    /**
     * Executes optimize.
     * @param indices parameter value
     * @param vertexCount parameter value
     * @param cacheSize parameter value
     * @return resulting value
     */
    public static Result optimize(int[] indices, int vertexCount, int cacheSize) {
        int[] output = optimizeOrder(indices, vertexCount, cacheSize);
        int[] oldToNew = new int[vertexCount];
        Arrays.fill(oldToNew, -1);
        int[] compactedIndices = new int[output.length];
        int nextVertex = 0;
        for (int i = 0; i < output.length; i++) {
            int oldIndex = output[i];
            int mapped = oldToNew[oldIndex];
            if (mapped < 0) {
                mapped = nextVertex++;
                oldToNew[oldIndex] = mapped;
            }
            compactedIndices[i] = mapped;
        }

        return new Result(compactedIndices, oldToNew, nextVertex);
    }

    private static void reorderRange(int[] input, int[] output, int start, int count, int vertexCount,
                                     int cacheSize, Executor executor) {
        if (count < TriangleRegions.MIN_DRAW_INDICES) {
            reorderRegion(input, output, start, count, vertexCount, cacheSize);
            return;
        }
        int regions = Math.ceilDiv(count, TriangleRegions.REGION_INDICES);
        ParallelTasks.run(executor, regions, region -> {
            int offset = region * TriangleRegions.REGION_INDICES;
            int length = Math.min(TriangleRegions.REGION_INDICES, count - offset);
            reorderRegion(input, output, start + offset, length, vertexCount, cacheSize);
        });
    }

    private static void reorderRegion(int[] input, int[] output, int start, int length, int vertexCount, int cacheSize) {
        var subset = TriangleSubset.of(input, start, start + length, vertexCount);
        int[] local = optimizeInternal(subset.corners(), subset.original().length, cacheSize);
        for (int i = 0; i < local.length; i++) output[start + i] = subset.original()[local[i]];
    }

    private static int[] optimizeDraw(int[] slice, int[] local, int width) {
        int[] global = new int[Math.min(local.length, slice.length)];
        int count = 0;
        for (int i = 0; i < slice.length; i++) {
            int v = slice[i];
            if (v < 0 || v >= local.length) throw new IllegalArgumentException("Index out of range: " + v);
            if (local[v] == 0) {
                global[count] = v;
                local[v] = ++count;
            }
            slice[i] = local[v] - 1;
        }
        int[] ordered = optimizeOrder(slice, count, width);
        for (int i = 0; i < ordered.length; i++) ordered[i] = global[ordered[i]];
        for (int i = 0; i < count; i++) local[global[i]] = 0;
        return ordered;
    }

    private static int[] optimizeInternal(int[] indices, int vertexCount, int cacheSize) {
        if ((indices.length % 3) != 0) {
            throw new IllegalArgumentException("Triangle index buffer length must be divisible by 3");
        }

        int triCount = indices.length / 3;
        if (triCount == 0) {
            return indices.clone();
        }

        // Local cache frontier and tuned scores adapted from meshoptimizer v0.25.
        // See META-INF/LICENSE-meshoptimizer.txt.
        // Limit the working frontier to nine recent vertices. The metrics still model the requested cache.
        int width = Math.clamp(cacheSize, 3, CACHE_SCORES.length);
        int[] live = new int[vertexCount];
        for (int index : indices) {
            if (index < 0 || index >= vertexCount) throw new IllegalArgumentException("Index out of range: " + index);
            live[index]++;
        }
        int[] offsets = new int[vertexCount];
        int total = 0;
        for (int v = 0; v < vertexCount; v++) {
            offsets[v] = total;
            total += live[v];
        }
        int[] adjacentCorners = new int[indices.length], cursor = offsets.clone();
        // Every triangle corner has one entry in its vertex's live adjacency list.
        // Remember its slot so emitting an ordinary triangle needs three constant-time removals.
        int[] cornerSlot = new int[indices.length];
        for (int i = 0; i < indices.length; i++) {
            int slot = cursor[indices[i]]++;
            adjacentCorners[slot] = i;
            cornerSlot[i] = slot;
        }

        float[] scores = new float[vertexCount], faceScores = new float[triCount];
        for (int v = 0; v < vertexCount; v++) scores[v] = LIVE_SCORES[Math.min(live[v], 8)];
        for (int t = 0; t < triCount; t++) {
            int i = t * 3;
            faceScores[t] = scores[indices[i]] + scores[indices[i + 1]] + scores[indices[i + 2]];
        }
        int[] cache = new int[width + 3], nextCache = new int[width + 3], output = new int[indices.length];
        boolean[] emitted = new boolean[triCount];
        int face = 0, seed = 1, count = 0;
        for (int out = 0; out < output.length; out += 3) {
            int first = face * 3;
            int a = indices[first], b = indices[first + 1], c = indices[first + 2];
            output[out] = a;
            output[out + 1] = b;
            output[out + 2] = c;
            emitted[face] = true;
            int touched = 0;
            nextCache[touched++] = a;
            if (b != a) nextCache[touched++] = b;
            if (c != a && c != b) nextCache[touched++] = c;
            for (int i = 0; i < count; i++) {
                int v = cache[i];
                if (v != a && v != b && v != c) nextCache[touched++] = v;
            }
            int[] swap = cache;
            cache = nextCache;
            nextCache = swap;
            count = Math.min(width, touched);

            if (a != b && a != c && b != c) {
                removeCorner(adjacentCorners, cornerSlot, cornerSlot[first], offsets[a] + --live[a]);
                removeCorner(adjacentCorners, cornerSlot, cornerSlot[first + 1], offsets[b] + --live[b]);
                removeCorner(adjacentCorners, cornerSlot, cornerSlot[first + 2], offsets[c] + --live[c]);
            } else {
                // Repeated corners share the same face. Keep the original first-match removal order.
                for (int k = first; k < first + 3; k++) {
                    int v = indices[k];
                    int slot = offsets[v];
                    while (adjacentCorners[slot] / 3 != face) slot++;
                    removeCorner(adjacentCorners, cornerSlot, slot, offsets[v] + --live[v]);
                }
            }
            int best = -1;
            float bestScore = Float.NEGATIVE_INFINITY;
            for (int i = 0; i < touched; i++) {
                int v = cache[i], neighbors = live[v];
                if (neighbors == 0) continue;
                float score = LIVE_SCORES[Math.min(neighbors, 8)] + (i < width ? CACHE_SCORES[i] : 0);
                float delta = score - scores[v];
                scores[v] = score;
                for (int j = offsets[v], end = j + neighbors; j < end; j++) {
                    int candidate = adjacentCorners[j] / 3;
                    float priority = faceScores[candidate] += delta;
                    if (priority > bestScore) {
                        bestScore = priority;
                        best = candidate;
                    }
                }
            }
            if (best < 0) {
                while (seed < triCount && emitted[seed]) seed++;
                best = seed;
            }
            face = best;
        }
        return output;
    }

    private static void removeCorner(int[] adjacentCorners, int[] cornerSlot, int slot, int end) {
        int moved = adjacentCorners[end];
        adjacentCorners[slot] = moved;
        cornerSlot[moved] = slot;
    }

    private static final float[] CACHE_SCORES = {
        .779f, .791f, .789f, .981f, .843f, .726f, .847f, .882f,
        .867f
    };
    private static final float[] LIVE_SCORES = {0, .995f, .713f, .450f, .404f, .059f, .005f, .147f, .006f};

    /**
     * Optimization output containing reordered indices and compacted vertex remap data.
     *
     * @param indices reordered and compacted indices
     * @param vertexRemap old-to-new vertex remap table
     * @param vertexCount compacted vertex count
     */
    public record Result(int[] indices, int[] vertexRemap, int vertexCount) {
    }

}
