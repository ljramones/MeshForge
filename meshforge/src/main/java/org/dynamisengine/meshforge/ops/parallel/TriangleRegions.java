package org.dynamisengine.meshforge.ops.parallel;

import java.util.concurrent.Executor;
import org.dynamisengine.meshforge.core.mesh.Submesh;

/** Draw-local spatial subdivision shared by the deterministic geometry operations. */
public final class TriangleRegions {
    public static final int MIN_DRAW_INDICES = 3 * 262_144;
    public static final int REGION_INDICES = 3 * 65_536;

    private static final int CELL_BITS = 5;
    private static final int CELLS = 1 << CELL_BITS;
    private static final int[] INTERLEAVED = new int[CELLS];
    static {
        for (int coordinate = 0; coordinate < CELLS; coordinate++) {
            for (int bit = 0; bit < CELL_BITS; bit++) {
                INTERLEAVED[coordinate] |= ((coordinate >>> bit) & 1) << (3 * bit);
            }
        }
    }

    private TriangleRegions() {}

    /** Stable counting sort by the 3D grid cell containing each triangle's centroid. */
    public static int[] spatialOrder(int[] indices, Submesh draw, float[] positions, int stride) {
        return spatialOrder(indices, draw, positions, stride, Runnable::run, 1);
    }

    public static int[] spatialOrder(int[] indices, Submesh draw, float[] positions, int stride, Executor executor) {
        int blocks = Math.clamp(Math.ceilDiv(draw.indexCount(), REGION_INDICES), 1, 32);
        return spatialOrder(indices, draw, positions, stride, executor, blocks);
    }

    private static int[] spatialOrder(int[] indices, Submesh draw, float[] positions, int stride,
                                      Executor executor, int blocks) {
        int triangles = draw.indexCount() / 3;
        int blockSize = Math.ceilDiv(triangles, blocks);
        double[][] bounds = new double[blocks][];
        ParallelTasks.run(executor, blocks, b -> {
            int first = draw.firstIndex() + 3 * (b * blockSize);
            int end = draw.firstIndex() + 3 * Math.min(triangles, (b + 1) * blockSize);
            bounds[b] = bounds(indices, first, end, positions, stride);
        });
        double[] minimumSum = new double[3], scale = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            double low = bounds[0][axis], high = bounds[0][axis + 3];
            for (int b = 1; b < blocks; b++) {
                low = Math.min(low, bounds[b][axis]);
                high = Math.max(high, bounds[b][axis + 3]);
            }
            if (high > low) scale[axis] = CELLS / (3 * (high - low));
            minimumSum[axis] = 3 * low;
        }
        int[][] offsets = new int[blocks][CELLS * CELLS * CELLS];
        short[] cells = new short[triangles];
        ParallelTasks.run(executor, blocks, block -> {
            int[] sizes = offsets[block];
            int first = block * blockSize;
            int end = Math.min(triangles, first + blockSize);
            for (int t = first, i = draw.firstIndex() + 3 * first; t < end; t++, i += 3) {
                int a = indices[i] * stride, b = indices[i + 1] * stride, c = indices[i + 2] * stride;
                int cell = 0;
                for (int axis = 0; axis < 3; axis++) {
                    double sum = (double)positions[a + axis] + positions[b + axis] + positions[c + axis];
                    int coordinate = Math.clamp((int)((sum - minimumSum[axis]) * scale[axis]), 0, CELLS - 1);
                    cell |= INTERLEAVED[coordinate] << axis;
                }
                cells[t] = (short)cell;
                sizes[cell] += 3;
            }
        });
        prefixOffsets(offsets);
        int[] spatial = new int[draw.indexCount()];
        ParallelTasks.run(executor, blocks, b -> {
            int[] cursors = offsets[b];
            int first = b * blockSize, end = Math.min(triangles, first + blockSize);
            for (int t = first; t < end; t++) {
                int cell = cells[t];
                System.arraycopy(indices, draw.firstIndex() + 3 * t, spatial, cursors[cell], 3);
                cursors[cell] += 3;
            }
        });
        return spatial;
    }

    private static double[] bounds(int[] indices, int first, int end, float[] positions, int stride) {
        double[] bounds = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (int i = first; i < end; i++) {
            int vertex = indices[i];
            if (vertex < 0 || vertex >= positions.length / stride)
                throw new IllegalArgumentException("Invalid vertex " + vertex);
            for (int axis = 0; axis < 3; axis++) {
                float v = positions[vertex * stride + axis];
                if (!Float.isFinite(v)) throw new IllegalArgumentException("Non-finite position");
                bounds[axis] = Math.min(bounds[axis], v);
                bounds[axis + 3] = Math.max(bounds[axis + 3], v);
            }
        }
        return bounds;
    }

    /** Within each bucket, earlier input blocks receive the earlier output slots. */
    static void prefixOffsets(int[][] counts) {
        int next = 0;
        for (int bucket = 0; bucket < counts[0].length; bucket++) {
            for (int[] block : counts) {
                int size = block[bucket];
                block[bucket] = next;
                next += size;
            }
        }
    }
}
