package org.dynamisengine.meshforge.ops.optimize;

import java.util.Arrays;
import java.util.List;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;

/** Immutable clustered indices and meshlets. Position snapshots detect edits through raw array views. */
public final class MeshletPartition {
    private final int[] indices;
    private final float[] positions;
    private final List<Meshlet> meshlets;
    private final int largestVertexCount, largestTriangleCount;

    MeshletPartition(int[] ordered, float[] positions, List<Meshlet> meshlets) {
        this.indices = ordered;
        this.positions = positions.clone();
        this.meshlets = List.copyOf(meshlets);
        int vertices = 0, triangles = 0;
        for (var meshlet : meshlets) {
            vertices = Math.max(vertices, meshlet.uniqueVertexCount());
            triangles = Math.max(triangles, meshlet.triangleCount());
        }
        largestVertexCount = vertices;
        largestTriangleCount = triangles;
    }

    /** Reuse a decoded partition only when it exactly reproduces the current draws and parent indices. */
    public static MeshletPartition fromExisting(MeshData mesh, List<Meshlet> meshlets) {
        int[] indices = mesh.indicesOrNull();
        if (indices == null || meshlets.isEmpty()) return null;
        var draws = mesh.submeshes();
        int[] used = new int[Math.max(1, draws.size())];
        for (var m : meshlets) {
            int owner = m.submeshIndex();
            if (owner < 0 || owner >= used.length) return null;
            int start = draws.isEmpty() ? 0 : draws.get(owner).firstIndex();
            int count = draws.isEmpty() ? indices.length : draws.get(owner).indexCount();
            if ((long)start + used[owner] != m.firstIndex() || (long)used[owner] + m.indexCount() > count
                || m.firstIndex() < 0 || (long)m.firstIndex() + m.indexCount() > indices.length) return null;
            int[] remap = m.vertices();
            byte[] triangles = m.triangles();
            if (triangles.length != m.indexCount() || remap.length != m.uniqueVertexCount()) return null;
            for (int i = 0; i < triangles.length; i++) {
                int local = Byte.toUnsignedInt(triangles[i]);
                if (local >= remap.length || indices[m.firstIndex()+i] != remap[local]) return null;
            }
            used[owner] += m.indexCount();
        }
        for (int owner = 0; owner < used.length; owner++) {
            if (used[owner] != (draws.isEmpty() ? indices.length : draws.get(owner).indexCount())) return null;
        }
        return new MeshletPartition(indices.clone(), mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull(), meshlets);
    }

    public int[] indices() { return indices.clone(); }
    public List<Meshlet> meshlets() { return meshlets; }

    public boolean fits(int vertices, int triangles) {
        return largestVertexCount <= vertices && largestTriangleCount <= triangles;
    }

    public boolean matchesGeometry(MeshData mesh) {
        return Arrays.equals(indices, mesh.indicesOrNull())
            && Arrays.equals(positions, mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull());
    }
}
