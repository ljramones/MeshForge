package org.dynamisengine.meshforge.ops.optimize;

/** CPU estimates for one indexed triangle draw. Adapted from meshoptimizer v1.0 (Arseny Kapoulkine, MIT). */
public final class MeshAnalyzers {
    private MeshAnalyzers() {}

    /** ACMR is transforms per triangle. ATVR uses the number of distinct referenced vertices. */
    public record VertexCache(int verticesTransformed, int warpsExecuted, double acmr, double atvr) {}
    /** Overfetch is bytes fetched divided by the size of the referenced vertices. */
    public record VertexFetch(long bytesFetched, double overfetch) {}
    /** Counts from independent front and back depth buffers on three orthographic axes. */
    public record Overdraw(long pixelsCovered, long pixelsShaded, double overdraw) {}

    /** Simulates a FIFO cache. Zero disables the corresponding warp or primitive-group limit. */
    public static VertexCache vertexCache(int[] indices, int vertexCount, int cacheSize,
                                          int warpSize, int primitiveGroupSize) {
        if (cacheSize < 3 || warpSize < 0 || warpSize > 0 && warpSize < 3 || primitiveGroupSize < 0)
            throw new IllegalArgumentException("Invalid cache, warp or primitive group size");
        checkDraw(indices, vertexCount);
        if (indices.length == 0) return new VertexCache(0, 0, 0, 0);
        long[] inserted = new long[vertexCount];
        long clock = (long) cacheSize + 1;
        int transformed = 0, unique = 0, warps = 0, warpVertices = 0, groupTriangles = 0;
        for (int i = 0; i < indices.length; i += 3) {
            boolean flush = primitiveGroupSize > 0 && groupTriangles == primitiveGroupSize;
            if (warpSize > 0) {
                int misses = 0;
                for (int j = 0; j < 3; j++)
                    if (clock - inserted[indices[i + j]] > cacheSize) misses++;
                flush |= (long) warpVertices + misses > warpSize;
            }
            if (flush) {
                if (warpVertices > 0) warps++;
                clock += (long) cacheSize + 1;
                warpVertices = 0;
                groupTriangles = 0;
            }
            for (int j = 0; j < 3; j++) {
                int v = indices[i + j];
                if (clock - inserted[v] > cacheSize) {
                    if (inserted[v] == 0) unique++;
                    inserted[v] = clock++;
                    transformed++;
                    warpVertices++;
                }
            }
            groupTriangles++;
        }
        if (warpVertices > 0) warps++;
        return new VertexCache(transformed, warps, ratio(transformed, indices.length / 3), ratio(transformed, unique));
    }

    /** Models a 128 KiB direct-mapped cache with 64-byte lines. Vertex stride is in bytes. */
    public static VertexFetch vertexFetch(int[] indices, int vertexCount, int strideBytes) {
        if (strideBytes < 1 || strideBytes > 256) throw new IllegalArgumentException("Vertex stride must be 1–256 bytes");
        checkDraw(indices, vertexCount);
        if (indices.length == 0) return new VertexFetch(0, 0);
        boolean[] visited = new boolean[vertexCount];
        long[] cache = new long[128 * 1024 / 64];
        long fetched = 0;
        int unique = 0;
        for (int v : indices) {
            if (!visited[v]) {
                visited[v] = true;
                unique++;
            }
            long start = (long) v * strideBytes;
            long last = (start + strideBytes - 1) / 64;
            for (long tag = start / 64; tag <= last; tag++) {
                int slot = (int) (tag % cache.length);
                if (cache[slot] != tag + 1) {
                    fetched += 64;
                    cache[slot] = tag + 1;
                }
            }
        }
        return new VertexFetch(fetched, ratio(fetched, (long) unique * strideBytes));
    }

    /** Measures depth-passing fragments per covered pixel using packed XYZ positions. */
    public static Overdraw overdraw(int[] indices, float[] positions) {
        if (positions.length % 3 != 0) throw new IllegalArgumentException("Expected packed XYZ positions");
        checkDraw(indices, positions.length / 3);
        return OverdrawRasterizer.measure(indices, positions);
    }

    private static double ratio(long amount, long total) {
        return total == 0 ? 0 : (double) amount / total;
    }

    private static void checkDraw(int[] indices, int vertexCount) {
        if (vertexCount < 0 || indices.length % 3 != 0)
            throw new IllegalArgumentException("Expected a triangle list and a nonnegative vertex count");
        for (int v : indices)
            if (v < 0 || v >= vertexCount) throw new IllegalArgumentException("Invalid vertex index " + v);
    }
}
