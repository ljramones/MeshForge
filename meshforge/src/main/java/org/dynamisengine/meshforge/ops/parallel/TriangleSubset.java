// Geometry preparation for meshoptimizer clodBuild (73583c3, Arseny Kapoulkine, MIT).
package org.dynamisengine.meshforge.ops.parallel;

import java.util.Arrays;
import java.util.concurrent.Executor;

/** Dense first-use vertex numbering and the corresponding source IDs for a triangle range. */
public record TriangleSubset(int[] corners, int[] original) {
    private static final int BUCKET_BITS = 6;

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
        for (int v = 0; v < n; v++) remap[v] = insertPosition(xyz, v, positionHash(xyz, v), slots);
        return remap;
    }

    /** Partition by hash before lookup. Equal positions always share a bucket, and stable
     * scattering leaves the lowest original vertex ID as their representative. */
    public static int[] representatives(float[] xyz, Executor executor) {
        int n = xyz.length / 3;
        if (n < 65_536) return representatives(xyz);
        int blocks = Math.min(32, Math.ceilDiv(n, 32_768));
        int blockSize = Math.ceilDiv(n, blocks);
        int buckets = 1 << BUCKET_BITS;
        int[][] offsets = new int[blocks][buckets];
        int[] hashes = new int[n], vertices = new int[n], remap = new int[n];
        ParallelTasks.run(executor, blocks, b -> {
            int end = Math.min(n, (b + 1) * blockSize);
            for (int v = b * blockSize; v < end; v++) {
                int key = positionHash(xyz, v);
                hashes[v] = key;
                offsets[b][key >>> (Integer.SIZE - BUCKET_BITS)]++;
            }
        });
        TriangleRegions.prefixOffsets(offsets);
        int[] starts = Arrays.copyOf(offsets[0], buckets + 1);
        starts[buckets] = n;
        ParallelTasks.run(executor, blocks, b -> {
            int end = Math.min(n, (b + 1) * blockSize);
            for (int v = b * blockSize; v < end; v++) vertices[offsets[b][hashes[v] >>> (Integer.SIZE - BUCKET_BITS)]++] = v;
        });
        ParallelTasks.run(executor, buckets, b -> {
            int[] slots = new int[capacity(starts[b + 1] - starts[b])];
            for (int i = starts[b]; i < starts[b + 1]; i++) {
                int v = vertices[i];
                remap[v] = insertPosition(xyz, v, hashes[v], slots);
            }
        });
        return remap;
    }

    private static int positionHash(float[] xyz, int v) {
        int key = 0;
        for (int c = 0; c < 3; c++) {
            float f = xyz[3*v+c];
            key = hash(key ^ Float.floatToIntBits(f == 0 ? 0 : f));
        }
        return key;
    }

    private static int insertPosition(float[] xyz, int v, int key, int[] slots) {
        int slot = key & (slots.length-1);
        while (slots[slot] != 0) {
            int p = 3*(slots[slot]-1);
            if (xyz[p] == xyz[3*v] && xyz[p+1] == xyz[3*v+1] && xyz[p+2] == xyz[3*v+2]) break;
            slot = (slot+1) & (slots.length-1);
        }
        if (slots[slot] == 0) slots[slot] = v+1;
        return slots[slot]-1;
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
