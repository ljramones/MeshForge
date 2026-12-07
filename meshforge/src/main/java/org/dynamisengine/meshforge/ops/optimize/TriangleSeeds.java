package org.dynamisengine.meshforge.ops.optimize;

/** Balanced centroid k-d tree. Subtree live counts prune regions whose triangles have all been emitted. */
final class TriangleSeeds {
    private final float[] centers;
    private final int[] order, parent, node, live;
    private final byte[] axes;
    private final boolean[] emitted;
    private int best;
    private double distance;

    TriangleSeeds(float[] centers, boolean[] emitted) {
        this.centers = centers;
        this.emitted = emitted;
        int count = emitted.length;
        order = new int[count];
        parent = new int[count];
        node = new int[count];
        live = new int[count];
        axes = new byte[count];
        for (int i = 0; i < count; i++) order[i] = i;
        // Build-only keys preserve Float.compare order, including signed zero. The selection
        // loop scans one dense axis and performs one integer comparison per visited face.
        int[][] coordinates = new int[3][count];
        for (int axis = 0; axis < 3; axis++) {
            int[] keys = coordinates[axis];
            for (int i = 0; i < count; i++) {
                int bits = Float.floatToIntBits(centers[3*i + axis]);
                keys[i] = bits ^ ((bits >> 31) & 0x7fffffff);
            }
        }
        build(0, count, -1, 0, coordinates);
    }

    private void build(int lo, int hi, int ancestor, int axis, int[][] coordinates) {
        if (lo == hi) return;
        int mid = (lo + hi) >>> 1;
        select(lo, hi - 1, mid, coordinates[axis]);
        axes[mid] = (byte)axis;
        node[order[mid]] = mid;
        parent[mid] = ancestor;
        live[mid] = hi - lo;
        build(lo, mid, mid, (axis + 1) % 3, coordinates);
        build(mid + 1, hi, mid, (axis + 1) % 3, coordinates);
    }

    private void select(int lo, int hi, int k, int[] keys) {
        while (lo < hi) {
            int pivot = keys[order[(lo + hi) >>> 1]];
            int left = lo, right = hi;
            while (left <= right) {
                while (keys[order[left]] < pivot) left++;
                while (keys[order[right]] > pivot) right--;
                if (left <= right) {
                    int item = order[left];
                    order[left++] = order[right];
                    order[right--] = item;
                }
            }
            if (k <= right) hi = right;
            else if (k >= left) lo = left;
            else return;
        }
    }

    void remove(int triangle) {
        for (int at = node[triangle]; at >= 0; at = parent[at]) live[at]--;
    }

    int nearest(double x, double y, double z) {
        best = -1;
        distance = Double.POSITIVE_INFINITY;
        visit(0, order.length, x, y, z);
        return best;
    }

    private void visit(int lo, int hi, double x, double y, double z) {
        if (lo == hi) return;
        int mid = (lo + hi) >>> 1;
        if (live[mid] == 0) return;
        int triangle = order[mid], p = triangle * 3;
        double dx = x-centers[p], dy = y-centers[p+1], dz = z-centers[p+2];
        double squared = dx*dx + dy*dy + dz*dz;
        if (!emitted[triangle] && squared < distance) {
            distance = squared;
            best = triangle;
        }
        double split = axes[mid] == 0 ? dx : axes[mid] == 1 ? dy : dz;
        if (split < 0) {
            visit(lo, mid, x, y, z);
            if (split*split < distance) visit(mid+1, hi, x, y, z);
        } else {
            visit(mid+1, hi, x, y, z);
            if (split*split < distance) visit(lo, mid, x, y, z);
        }
    }
}
