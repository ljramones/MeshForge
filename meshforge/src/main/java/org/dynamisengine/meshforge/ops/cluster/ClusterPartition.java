// Adapted from meshoptimizer v1.0, partition.cpp at 73583c3.
// Copyright (c) 2016-2025 Arseny Kapoulkine. MIT license, see META-INF/LICENSE-meshoptimizer.txt.
package org.dynamisengine.meshforge.ops.cluster;

import java.util.List;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;

/** Groups adjacent meshlets, optionally using spatial proximity to join disconnected groups. */
public final class ClusterPartition {
    private ClusterPartition() {}

    /** The caller owns the dense group IDs, one per input cluster in input order. */
    public record Result(int groupCount, int[] groups) {}

    /**
     * Partitions existing meshlets in draw order. An optional per-vertex representative map
     * connects duplicated vertices at seams. XYZ stride is measured in floats. Pass null
     * positions for adjacency alone. Neither the meshlets nor the input buffers are modified.
     */
    public static Result partitionMeshlets(List<Meshlet> meshlets, float[] positions, int vertexCount,
                                           int stride, int[] representatives, int target) {
        validateLayout(positions, vertexCount, stride, target);
        if (representatives != null && representatives.length < vertexCount)
            throw new IllegalArgumentException("Missing position representatives");
        int[] groups = new int[meshlets.size()];
        int totalGroups = 0;
        // Densify only the vertices of this draw so scratch space per draw is proportional
        // to its own geometry, even when hundreds of draws share one large vertex buffer.
        int[] local = new int[vertexCount];
        for (int first = 0; first < groups.length;) {
            int end = first;
            int cornerCount = 0;
            int draw = meshlets.get(first).submeshIndex();
            while (end < groups.length && meshlets.get(end).submeshIndex() == draw) {
                cornerCount = Math.addExact(cornerCount, meshlets.get(end++).indexCount());
            }
            int[] counts = new int[end - first];
            int[] corners = new int[cornerCount];
            int[] source = new int[Math.min(vertexCount, cornerCount)];
            int used = 0;
            int cursor = 0;
            for (int i = first; i < end; i++) {
                Meshlet meshlet = meshlets.get(i);
                counts[i - first] = meshlet.indexCount();
                var vertices = meshlet.vertexView();
                var triangles = meshlet.triangleView();
                if (triangles.remaining() != meshlet.indexCount())
                    throw new IllegalArgumentException("Meshlet needs local triangle data");
                while (triangles.hasRemaining()) {
                    int vertex = vertices.get(Byte.toUnsignedInt(triangles.get()));
                    if (representatives != null) vertex = representatives[vertex];
                    if (local[vertex] == 0) {
                        source[used++] = vertex;
                        local[vertex] = used;
                    }
                    corners[cursor++] = local[vertex] - 1;
                }
            }
            float[] xyz = positions == null ? null : new float[Math.multiplyExact(used, 3)];
            for (int i = 0; i < used; i++) {
                int vertex = source[i];
                if (xyz != null) System.arraycopy(positions, vertex * stride, xyz, i * 3, 3);
                local[vertex] = 0;
            }
            Result result = partition(corners, counts, xyz, used, 3, target);
            for (int i = first; i < end; i++) groups[i] = totalGroups + result.groups[i - first];
            totalGroups += result.groupCount;
            first = end;
        }
        return new Result(totalGroups, groups);
    }

    /**
     * Partitions one draw of concatenated vertex IDs, with one positive length per cluster.
     * Repeated IDs within a cluster count once. Pass canonical IDs to connect attribute seams.
     * Positions are optional and start at offset zero with XYZ in the first three floats.
     */
    public static Result partition(int[] corners, int[] counts, float[] positions, int vertexCount, int stride, int target) {
        validateLayout(positions, vertexCount, stride, target);
        int[] unique = new int[corners.length];
        int[] offsets = new int[counts.length + 1];
        int[] seen = new int[vertexCount];
        int read = 0;
        int write = 0;
        for (int i = 0; i < counts.length; i++) {
            if (counts[i] <= 0 || counts[i] > corners.length - read)
                throw new IllegalArgumentException("Invalid cluster length at " + i);
            int end = read + counts[i];
            for (; read < end; read++) {
                int v = corners[read];
                if (v < 0 || v >= vertexCount) throw new IllegalArgumentException("Vertex outside position buffer");
                if (seen[v] != i + 1) {
                    seen[v] = i + 1;
                    unique[write++] = v;
                }
            }
            offsets[i + 1] = write;
        }
        if (read != corners.length) throw new IllegalArgumentException("Unclaimed cluster indices");
        if (counts.length <= 1) return new Result(counts.length, new int[counts.length]);
        return new PartitionGroups(counts.length, target, positions != null)
            .build(unique, offsets, vertexCount, positions, stride);
    }

    private static void validateLayout(float[] positions, int vertexCount, int stride, int target) {
        if (target < 1 || vertexCount < 0 || positions != null &&
            (stride < 3 || vertexCount > 0 && (long) (vertexCount - 1) * stride + 3 > positions.length))
            throw new IllegalArgumentException("Invalid partition target or XYZ layout");
    }
}
