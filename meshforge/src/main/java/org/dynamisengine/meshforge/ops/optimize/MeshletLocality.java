package org.dynamisengine.meshforge.ops.optimize;

import java.util.Arrays;

/** In-place triangle and vertex ordering adapted from meshoptimizer v1.0 (Arseny Kapoulkine, MIT). */
public final class MeshletLocality {
    private MeshletLocality() {}

    /** Keeps each oriented triangle and assigns local vertex IDs in order of first use. */
    public static void optimize(int[] vertices, byte[] triangles) {
        if (vertices.length > 256 || triangles.length > 3 * 256 || triangles.length % 3 != 0)
            throw new IllegalArgumentException("Meshlet exceeds local limits or has an incomplete triangle");
        for (byte local : triangles)
            if (Byte.toUnsignedInt(local) >= vertices.length)
                throw new IllegalArgumentException("Meshlet references a missing vertex");

        byte[] lastUse = new byte[vertices.length];
        int clock = 128;
        for (int first = 0; first < triangles.length; first += 3) {
            int best = first;
            int bestScore = -1;
            for (int candidate = first; candidate < triangles.length; candidate += 3) {
                int a = triangles[candidate] & 255;
                int b = triangles[candidate + 1] & 255;
                int c = triangles[candidate + 2] & 255;
                int score = recent(clock, lastUse[a]) + recent(clock, lastUse[b]) + recent(clock, lastUse[c]);
                if (score > bestScore) {
                    best = candidate;
                    bestScore = score;
                    if (score >= 2) break;
                }
            }
            byte a = triangles[best], b = triangles[best + 1], c = triangles[best + 2];
            if (best != first) {
                System.arraycopy(triangles, first, triangles, first + 3, best - first);
                triangles[first] = a;
                triangles[first + 1] = b;
                triangles[first + 2] = c;
            }
            byte stamp = (byte) ++clock;
            lastUse[a & 255] = stamp;
            lastUse[b & 255] = stamp;
            lastUse[c & 255] = stamp;
        }

        int[] remap = new int[vertices.length];
        Arrays.fill(remap, -1);
        int[] ordered = new int[vertices.length];
        int next = 0;
        for (int i = 0; i < triangles.length; i++) {
            int old = triangles[i] & 255;
            if (remap[old] < 0) {
                ordered[next] = vertices[old];
                remap[old] = next++;
            }
            triangles[i] = (byte) remap[old];
        }
        for (int i = 0; i < remap.length; i++)
            if (remap[i] < 0) ordered[next++] = vertices[i];
        System.arraycopy(ordered, 0, vertices, 0, vertices.length);
    }

    private static int recent(int clock, byte stamp) {
        return ((clock - stamp) & 255) < 3 ? 1 : 0;
    }
}
