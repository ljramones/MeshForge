// Geometry preparation for meshoptimizer clodBuild (73583c3, Arseny Kapoulkine, MIT).
package org.dynamisengine.meshforge.ops.parallel;

import java.util.Arrays;

/** Dense first-use vertex numbering and the corresponding source IDs for a triangle range. */
public record TriangleSubset(int[] corners, int[] original) {
    private static int capacity(int n) {
        int capacity = 2;
        while ((long) capacity * 3 < (long) n * 4) capacity = Math.multiplyExact(capacity, 2);
        return capacity;
    }

    private static int hash(int x) {
        x = (x ^ (x >>> 16)) * 0x7feb352d;
        x = (x ^ (x >>> 15)) * 0x846ca68b;
        return x ^ (x >>> 16);
    }

    public static int[] representatives(float[] xyz) {
        int n = xyz.length / 3;
        int[] slots = new int[capacity(n)], remap = new int[n];
        for (int v = 0; v < n; v++) {
            int key = 0;
            for (int c = 0; c < 3; c++) {
                float f = xyz[3*v+c];
                key = hash(key ^ Float.floatToIntBits(f == 0 ? 0 : f));
            }
            int slot = key & (slots.length-1);
            while (slots[slot] != 0) {
                int p = 3*(slots[slot]-1);
                if (xyz[p] == xyz[3*v] && xyz[p+1] == xyz[3*v+1] && xyz[p+2] == xyz[3*v+2]) break;
                slot = (slot+1) & (slots.length-1);
            }
            if (slots[slot] == 0) slots[slot] = v+1;
            remap[v] = slots[slot]-1;
        }
        return remap;
    }

    public static TriangleSubset of(int[] input, int first, int end, int vertexCount) {
        int limit = Math.min(end-first, vertexCount);
        int[] slots = new int[capacity(limit)], source = new int[limit], local = new int[end-first];
        int used = 0;
        for (int i = first; i < end; i++) {
            int v = input[i];
            if (v < 0 || v >= vertexCount) throw new IllegalArgumentException("Invalid vertex index " + v);
            int slot = hash(v) & (slots.length-1);
            while (slots[slot] != 0 && source[slots[slot]-1] != v) slot = (slot+1) & (slots.length-1);
            if (slots[slot] == 0) {
                source[used++] = v;
                slots[slot] = used;
            }
            local[i-first] = slots[slot]-1;
        }
        return new TriangleSubset(local, Arrays.copyOf(source, used));
    }

    public float[] gather(float[] data, int width) {
        float[] result = new float[Math.multiplyExact(original.length, width)];
        for (int i = 0; i < original.length; i++)
            System.arraycopy(data, original[i]*width, result, i*width, width);
        return result;
    }
}
