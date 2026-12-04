package org.dynamisengine.meshforge.pack.buffer;

import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.core.bounds.MeshletCullBounds;

import java.util.Arrays;
import java.util.Objects;

/** A draw within the clustered index stream, with its independent mesh-shader topology. */
public record Meshlet(int firstTriangle, int triangleCount, int firstIndex, int indexCount,
                      int uniqueVertexCount, Aabbf bounds, int submeshIndex, MeshletCullBounds cullBounds,
                      int[] vertices, byte[] triangles) {
    public Meshlet {
        vertices = vertices.clone();
        triangles = triangles.clone();
    }

    /** Compatibility constructor for descriptor-only callers with the old minimum face cosine. */
    public Meshlet(int firstTriangle, int triangleCount, int firstIndex, int indexCount, int uniqueVertexCount,
                   Aabbf bounds, float axisX, float axisY, float axisZ, float minimumCosine) {
        this(firstTriangle, triangleCount, firstIndex, indexCount, uniqueVertexCount, bounds, 0,
            MeshletCullBounds.fromLegacyCone(bounds, axisX, axisY, axisZ, minimumCosine), new int[0], new byte[0]);
    }

    @Override public int[] vertices() { return vertices.clone(); }
    @Override public byte[] triangles() { return triangles.clone(); }
    public java.nio.IntBuffer vertexView() { return java.nio.IntBuffer.wrap(vertices).asReadOnlyBuffer(); }
    public java.nio.ByteBuffer triangleView() { return java.nio.ByteBuffer.wrap(triangles).asReadOnlyBuffer(); }

    public float coneAxisX() { return cullBounds.axisX(); }
    public float coneAxisY() { return cullBounds.axisY(); }
    public float coneAxisZ() { return cullBounds.axisZ(); }
    public float coneCutoffCos() { return cullBounds.cutoff(); }

    @Override
    public boolean equals(Object other) {
        return other instanceof Meshlet m && firstTriangle == m.firstTriangle && triangleCount == m.triangleCount
            && firstIndex == m.firstIndex && indexCount == m.indexCount && uniqueVertexCount == m.uniqueVertexCount
            && submeshIndex == m.submeshIndex && bounds.equals(m.bounds) && cullBounds.equals(m.cullBounds)
            && Arrays.equals(vertices, m.vertices) && Arrays.equals(triangles, m.triangles);
    }

    @Override
    public int hashCode() {
        int hash = Objects.hash(firstTriangle, triangleCount, firstIndex, indexCount, uniqueVertexCount,
            bounds, submeshIndex, cullBounds);
        return 31 * (31 * hash + Arrays.hashCode(vertices)) + Arrays.hashCode(triangles);
    }

    public Meshlet atFirstIndex(int first) {
        return new Meshlet(first / 3, triangleCount, first, indexCount, uniqueVertexCount, bounds, submeshIndex,
            cullBounds, vertices, triangles);
    }

    public void writeGlobalIndices(int[] target, int offset) {
        for (byte local : triangles) target[offset++] = vertices[Byte.toUnsignedInt(local)];
    }
}
