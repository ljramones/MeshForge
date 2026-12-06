package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;

/** Dense, range-local wedge indices. Storage and initialization depend only on the active range. */
final class LocalMesh {
    final int[] indices, original, position, sibling;
    final float[] xyz, values;
    final float[] sourcePositions; // Original coordinates for the optional source-space orientation audit.
    final byte[] flags;
    final int vertices, width;
    final float extent;
    int size;

    LocalMesh(int[] input, int first, int count, float[] positions, float[] attributes,
              float[] weights, byte[] globalFlags) {
        size = count;
        sourcePositions = positions;
        int limit = Math.min(positions.length / 3, count);
        int[] slots = new int[capacity(limit)];
        int[] global = new int[limit];
        indices = new int[count];
        int used = 0;
        for (int i = 0; i < count; i++) {
            int id = input[first + i];
            if (id < 0 || id >= positions.length / 3) throw new IllegalArgumentException("Invalid vertex index " + id);
            int slot = hash(id) & (slots.length - 1);
            while (slots[slot] != 0 && global[slots[slot] - 1] != id) slot = (slot + 1) & (slots.length - 1);
            if (slots[slot] == 0) {
                global[used++] = id;
                slots[slot] = used;
            }
            indices[i] = slots[slot] - 1;
        }
        vertices = used;
        original = Arrays.copyOf(global, used);
        xyz = new float[Math.multiplyExact(used, 3)];
        width = weights == null ? 0 : weights.length;
        values = new float[Math.multiplyExact(used, width)];
        flags = new byte[used];
        position = new int[used];
        sibling = new int[used];
        float[] min = {Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY};
        float[] max = {Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY};
        Arrays.fill(slots, 0);
        for (int v = 0; v < used; v++) {
            int id = original[v];
            int key = 0;
            for (int k = 0; k < 3; k++) {
                float x = positions[id * 3 + k];
                if (!Float.isFinite(x)) throw new IllegalArgumentException("Non-finite position at vertex " + id);
                xyz[v * 3 + k] = x;
                min[k] = Math.min(min[k], x);
                max[k] = Math.max(max[k], x);
                key = hash(key ^ Float.floatToIntBits(x == 0 ? 0 : x));
            }
            int slot = key & (slots.length - 1);
            while (slots[slot] != 0 && !samePosition(v, slots[slot] - 1)) slot = (slot + 1) & (slots.length - 1);
            if (slots[slot] == 0) {
                slots[slot] = v + 1;
                sibling[v] = v;
            } else {
                int root = slots[slot] - 1;
                sibling[v] = sibling[root];
                sibling[root] = v;
            }
            position[v] = slots[slot] - 1;
            if (globalFlags != null) {
                byte flag = globalFlags[id];
                if ((flag & ~(MeshSimplifier.LOCK | MeshSimplifier.PROTECT)) != 0)
                    throw new IllegalArgumentException("Unknown vertex flags at " + id);
                flags[position[v]] |= flag;
            }
            for (int k = 0; k < width; k++) {
                float value = attributes[id * width + k];
                if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite attribute at vertex " + id);
                values[v * width + k] = value * weights[k];
            }
        }
        extent = used == 0 ? 0 : Math.max(max[0] - min[0], Math.max(max[1] - min[1], max[2] - min[2]));
        float scale = extent == 0 ? 0 : 1f / extent;
        for (int i = 0; i < xyz.length; i++) xyz[i] = (xyz[i] - min[i % 3]) * scale;
    }

    private boolean samePosition(int a, int b) {
        return xyz[3*a] == xyz[3*b] && xyz[3*a+1] == xyz[3*b+1] && xyz[3*a+2] == xyz[3*b+2];
    }

    private static int capacity(int n) {
        int size = 2;
        while (size * 0.75 < n) size = Math.multiplyExact(size, 2);
        return size;
    }

    private static int hash(int x) {
        x = (x ^ (x >>> 16)) * 0x7feb352d;
        x = (x ^ (x >>> 15)) * 0x846ca68b;
        return x ^ (x >>> 16);
    }
}
