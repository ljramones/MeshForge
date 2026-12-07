package org.dynamisengine.meshforge.ops.parallel;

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
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        int first = draw.firstIndex();
        int end = first + draw.indexCount();
        for (int i = first; i < end; i++) {
            int vertex = indices[i];
            if (vertex < 0 || vertex >= positions.length / stride)
                throw new IllegalArgumentException("Invalid vertex " + vertex);
            int start = vertex * stride;
            for (int axis = 0; axis < 3; axis++) {
                float value = positions[start + axis];
                if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite position");
                min[axis] = Math.min(min[axis], value);
                max[axis] = Math.max(max[axis], value);
            }
        }
        double[] scale = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            if (max[axis] > min[axis]) scale[axis] = CELLS / (3 * (max[axis] - min[axis]));
            min[axis] *= 3;
        }
        int[] cursors = new int[CELLS * CELLS * CELLS];
        short[] cells = new short[draw.indexCount() / 3];
        for (int t = 0, i = first; i < end; t++, i += 3) {
            int a = indices[i] * stride, b = indices[i + 1] * stride, c = indices[i + 2] * stride;
            int cell = 0;
            for (int axis = 0; axis < 3; axis++) {
                double sum = (double) positions[a + axis] + positions[b + axis] + positions[c + axis];
                int coordinate = Math.clamp((int) ((sum - min[axis]) * scale[axis]), 0, CELLS - 1);
                cell |= INTERLEAVED[coordinate] << axis;
            }
            cells[t] = (short) cell;
            cursors[cell] += 3;
        }
        int next = 0;
        for (int i = 0; i < cursors.length; i++) {
            int size = cursors[i];
            cursors[i] = next;
            next += size;
        }
        int[] spatial = new int[draw.indexCount()];
        for (int t = 0; t < cells.length; t++) {
            int cell = cells[t];
            System.arraycopy(indices, first + 3 * t, spatial, cursors[cell], 3);
            cursors[cell] += 3;
        }
        return spatial;
    }
}
