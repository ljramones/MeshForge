package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;

import org.dynamisengine.meshforge.ops.parallel.TriangleRegions;
import org.dynamisengine.meshforge.ops.parallel.ParallelTasks;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import org.dynamisengine.meshforge.core.mesh.Submesh;

/**
 * Deterministic CPU meshlet clustering helpers.
 */
public final class MeshletClusters {
    private MeshletClusters() {
    }

    /** Index-only compatibility entry point. Vertex numbering supplies a spatial ordering hint. */
    public static int[] reorderIndicesByMeshlets(int[] indices, int maxVerts, int maxTris) {
        if (indices == null || indices.length == 0) return indices == null ? null : indices.clone();
        validateLimits(indices, maxVerts, maxTris);
        // Sparse vertex identifiers need only one slot per distinct referenced vertex.
        var ids = new java.util.HashMap<Integer, Integer>();
        int[] dense = new int[indices.length];
        int[] original = new int[indices.length];
        for (int i = 0; i < indices.length; i++) {
            int index = indices[i];
            int ordinal = ids.computeIfAbsent(index, unused -> ids.size());
            dense[i] = ordinal;
            original[ordinal] = index;
        }
        int count = ids.size();
        float[] points = new float[Math.multiplyExact(count, 3)];
        for (int i = 0; i < count; i++) points[3*i] = original[i];
        int[] ordered = new int[indices.length];
        new MeshletBuilder(dense, 0, dense.length, points, 3, maxVerts, maxTris, new MeshletBuilder.Workspace(count))
            .build(0, new ArrayList<>(), ordered);
        for (int i = 0; i < ordered.length; i++) ordered[i] = original[ordered[i]];
        return ordered;
    }

    /** The descriptors address the partition's reordered index stream. */
    public static List<Meshlet> buildMeshlets(MeshData mesh, int[] indices, int maxVerts, int maxTris) {
        if (indices == null || indices.length == 0) return List.of();
        return partition(mesh, indices, maxVerts, maxTris).meshlets();
    }

    public static MeshletPartition partition(MeshData mesh, int[] indices, int maxVerts, int maxTris) {
        return partition(mesh, indices, maxVerts, maxTris, ForkJoinPool.commonPool());
    }

    /** Builds a partition synchronously, scheduling large-draw regions on the supplied executor. */
    public static MeshletPartition partition(MeshData mesh, int[] indices, int maxVerts, int maxTris, Executor executor) {
        Objects.requireNonNull(executor);
        validateLimits(indices, maxVerts, maxTris);
        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        float[] points = position.rawFloatArrayOrNull();
        int stride = position.format().components();
        if (points == null || stride < 3) throw new IllegalArgumentException("Meshlets require float XYZ positions");
        var meshlets = new ArrayList<Meshlet>();
        int[] ordered = indices.clone();
        List<Submesh> draws = mesh.submeshes();
        if (draws.isEmpty()) draws = List.of(new Submesh(0, indices.length, null));
        else SubmeshRanges.ordered(draws, indices.length, true);
        if (draws.size() > 1 && indices.length >= TriangleRegions.MIN_DRAW_INDICES) {
            List<Submesh> ranges = draws;
            @SuppressWarnings("unchecked")
            List<Meshlet>[] results = (List<Meshlet>[]) new List<?>[ranges.size()];
            ParallelTasks.run(executor, results.length, owner -> {
                var draw = ranges.get(owner);
                var result = new ArrayList<Meshlet>();
                if (draw.indexCount() >= TriangleRegions.MIN_DRAW_INDICES) {
                    MeshletRegions.build(indices, draw, owner, points, stride, maxVerts, maxTris, executor, result, ordered);
                } else if (draw.indexCount() > 0) {
                    result.addAll(MeshletRegions.buildRegion(indices, draw.firstIndex(), draw.indexCount(), owner,
                        points, stride, maxVerts, maxTris, ordered, draw.firstIndex()));
                }
                results[owner] = result;
            });
            for (var result : results) meshlets.addAll(result);
        } else {
            MeshletBuilder.Workspace workspace = null;
            for (int owner = 0; owner < draws.size(); owner++) {
                var draw = draws.get(owner);
                if (draw.indexCount() == 0) continue;
                if (draw.indexCount() >= TriangleRegions.MIN_DRAW_INDICES) {
                    MeshletRegions.build(indices, draw, owner, points, stride, maxVerts, maxTris, executor, meshlets, ordered);
                } else {
                    if (workspace == null) workspace = new MeshletBuilder.Workspace(mesh.vertexCount());
                    new MeshletBuilder(indices, draw.firstIndex(), draw.indexCount(), points, stride, maxVerts, maxTris, workspace)
                        .build(owner, meshlets, ordered);
                }
            }
        }
        return new MeshletPartition(ordered, points, meshlets);
    }

    private static void validateLimits(int[] indices, int maxVerts, int maxTris) {
        if (indices.length % 3 != 0) throw new IllegalArgumentException("Incomplete meshlet triangle");
        if (maxVerts < 3 || maxVerts > 256 || maxTris < 1 || maxTris > 256) {
            throw new IllegalArgumentException("Meshlet limits require 3..256 vertices and 1..256 triangles");
        }
    }

    /**
     * Executes reorderIndicesByMeshletMorton.
     * @param mesh parameter value
     * @param indices parameter value
     * @param maxVerts parameter value
     * @param maxTris parameter value
     * @return resulting value
     */
    public static int[] reorderIndicesByMeshletMorton(MeshData mesh, int[] indices, int maxVerts, int maxTris) {
        if (indices == null || indices.length == 0) {
            return indices == null ? null : new int[0];
        }
        if ((indices.length % 3) != 0) {
            throw new IllegalStateException("Triangle index buffer length must be divisible by 3");
        }

        return mortonOrder(mesh, partition(mesh, indices, maxVerts, maxTris)).indices();
    }

    /** Sort complete clusters by Morton code within each material draw. */
    public static MeshletPartition mortonOrder(MeshData mesh, MeshletPartition partition) {
        List<Meshlet> meshlets = partition.meshlets();
        if (meshlets.size() <= 1) return partition;
        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;
        for (Meshlet m : meshlets) {
            Aabbf b = m.bounds();
            if (b.minX() < minX) minX = b.minX();
            if (b.minY() < minY) minY = b.minY();
            if (b.minZ() < minZ) minZ = b.minZ();
            if (b.maxX() > maxX) maxX = b.maxX();
            if (b.maxY() > maxY) maxY = b.maxY();
            if (b.maxZ() > maxZ) maxZ = b.maxZ();
        }

        List<ScoredMeshlet> scored = new ArrayList<>(meshlets.size());
        for (Meshlet m : meshlets) {
            Aabbf b = m.bounds();
            float cx = (b.minX() + b.maxX()) * 0.5f;
            float cy = (b.minY() + b.maxY()) * 0.5f;
            float cz = (b.minZ() + b.maxZ()) * 0.5f;
            int qx = quantize21(cx, minX, maxX);
            int qy = quantize21(cy, minY, maxY);
            int qz = quantize21(cz, minZ, maxZ);
            long morton = morton3d21(qx, qy, qz);
            scored.add(new ScoredMeshlet(m, morton));
        }
        scored.sort((a, b) -> {
            int owner = Integer.compare(a.meshlet.submeshIndex(), b.meshlet.submeshIndex());
            if (owner != 0) return owner;
            int c = Long.compareUnsigned(a.morton, b.morton);
            if (c != 0) return c;
            return Integer.compare(a.meshlet.firstTriangle(), b.meshlet.firstTriangle());
        });

        int[] out = partition.indices();
        var relocated = new ArrayList<Meshlet>(scored.size());
        int owner = -1, write = 0;
        for (var item : scored) {
            var m = item.meshlet;
            if (owner != m.submeshIndex()) {
                owner = m.submeshIndex();
                write = mesh.submeshes().isEmpty() ? 0 : mesh.submeshes().get(owner).firstIndex();
            }
            m.writeGlobalIndices(out, write);
            relocated.add(m.atFirstIndex(write));
            write += m.indexCount();
        }
        return new MeshletPartition(out, mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull(), relocated);
    }

    private static int quantize21(float value, float min, float max) {
        if (max <= min) {
            return 0;
        }
        float t = (value - min) / (max - min);
        if (t < 0.0f) t = 0.0f;
        if (t > 1.0f) t = 1.0f;
        return Math.min(0x1FFFFF, Math.max(0, Math.round(t * 0x1FFFFF)));
    }

    private static long morton3d21(int x, int y, int z) {
        long xx = splitBy2(x);
        long yy = splitBy2(y) << 1;
        long zz = splitBy2(z) << 2;
        return xx | yy | zz;
    }

    private static long splitBy2(int v) {
        long x = v & 0x1FFFFF;
        x = (x | (x << 32)) & 0x1F00000000FFFFL;
        x = (x | (x << 16)) & 0x1F0000FF0000FFL;
        x = (x | (x << 8)) & 0x100F00F00F00F00FL;
        x = (x | (x << 4)) & 0x10C30C30C30C30C3L;
        x = (x | (x << 2)) & 0x1249249249249249L;
        return x;
    }

    /**
     * Executes averageMeshletCenterStep.
     * @param meshlets parameter value
     * @return resulting value
     */
    public static double averageMeshletCenterStep(List<Meshlet> meshlets) {
        if (meshlets == null || meshlets.size() < 2) {
            return 0.0;
        }
        double sum = 0.0;
        int steps = 0;
        float px = 0.0f, py = 0.0f, pz = 0.0f;
        boolean hasPrev = false;
        for (Meshlet m : meshlets) {
            Aabbf b = m.bounds();
            float cx = (b.minX() + b.maxX()) * 0.5f;
            float cy = (b.minY() + b.maxY()) * 0.5f;
            float cz = (b.minZ() + b.maxZ()) * 0.5f;
            if (hasPrev) {
                double dx = cx - px;
                double dy = cy - py;
                double dz = cz - pz;
                sum += Math.sqrt(dx * dx + dy * dy + dz * dz);
                steps++;
            }
            px = cx;
            py = cy;
            pz = cz;
            hasPrev = true;
        }
        return steps == 0 ? 0.0 : (sum / steps);
    }

    private record ScoredMeshlet(Meshlet meshlet, long morton) {
    }
}
