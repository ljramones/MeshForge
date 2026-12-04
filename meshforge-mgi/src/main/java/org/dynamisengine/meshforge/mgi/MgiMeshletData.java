package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.pack.buffer.Meshlet;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.bounds.Aabbf;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.List;

/**
 * Container for meshlet descriptor/remap/triangle/bounds payloads.
 *
 * @param descriptors meshlet descriptors
 * @param vertexRemap local->parent vertex index remap payload
 * @param triangles packed local triangle indices
 * @param bounds meshlet bounds payload
 */
public record MgiMeshletData(
    List<MgiMeshletDescriptor> descriptors,
    int[] vertexRemap,
    int[] triangles,
    List<MgiMeshletBounds> bounds
) {
    static MgiMeshletData from(List<Meshlet> meshlets, List<MgiSubmeshRange> ranges) {
        if (meshlets.isEmpty()) return null;
        int vertexCount = 0, indexCount = 0;
        for (var m : meshlets) {
            vertexCount = Math.addExact(vertexCount, m.uniqueVertexCount());
            indexCount = Math.addExact(indexCount, m.indexCount());
        }
        int[] remap = new int[vertexCount], local = new int[indexCount];
        var descriptors = new ArrayList<MgiMeshletDescriptor>();
        var bounds = new ArrayList<MgiMeshletBounds>();
        int v = 0, i = 0;
        for (var m : meshlets) {
            int owner = m.submeshIndex();
            descriptors.add(new MgiMeshletDescriptor(owner, ranges.get(owner).materialSlot(), v,
                m.uniqueVertexCount(), i / 3, m.triangleCount(), bounds.size(), 0));
            var b = m.bounds();
            bounds.add(new MgiMeshletBounds(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ(), m.cullBounds()));
            var vertices = m.vertexView();
            vertices.get(remap, v, vertices.remaining());
            v += m.uniqueVertexCount();
            var triangles = m.triangleView();
            while (triangles.hasRemaining()) local[i++] = Byte.toUnsignedInt(triangles.get());
        }
        return new MgiMeshletData(descriptors, remap, local, bounds);
    }

    void restoreOn(MeshData mesh) {
        var meshlets = new ArrayList<Meshlet>(descriptors.size());
        var ranges = mesh.submeshes();
        int[] next = new int[ranges.size()];
        for (int i = 0; i < ranges.size(); i++) next[i] = ranges.get(i).firstIndex();
        for (var d : descriptors) {
            if (d.vertexCount() > 256) return; // older files may have wider local indices
            int owner = d.submeshIndex();
            var range = ranges.get(owner);
            int first = next[owner];
            if ((long)first + 3L * d.triangleCount() > (long)range.firstIndex() + range.indexCount()) return;
            int offset = d.triangleOffset() * 3;
            byte[] local = new byte[d.triangleCount() * 3];
            for (int i = 0; i < local.length; i++) local[i] = (byte) triangles[offset + i];
            int[] vertices = Arrays.copyOfRange(vertexRemap, d.vertexRemapOffset(), d.vertexRemapOffset() + d.vertexCount());
            var b = bounds.get(d.boundsIndex());
            var box = new Aabbf(b.minX(), b.minY(), b.minZ(), b.maxX(), b.maxY(), b.maxZ());
            meshlets.add(new Meshlet(first / 3, d.triangleCount(), first, local.length, vertices.length,
                box, owner, b.cullBounds(), vertices, local));
            next[owner] = Math.addExact(first, local.length);
        }
        mesh.restoreMeshlets(meshlets);
    }

    public MgiMeshletData {
        if (descriptors == null) {
            throw new NullPointerException("descriptors");
        }
        if (vertexRemap == null) {
            throw new NullPointerException("vertexRemap");
        }
        if (triangles == null) {
            throw new NullPointerException("triangles");
        }
        if (bounds == null) {
            throw new NullPointerException("bounds");
        }
        if (descriptors.isEmpty()) {
            throw new IllegalArgumentException("descriptors must not be empty");
        }
        if ((triangles.length % 3) != 0) {
            throw new IllegalArgumentException("triangles length must be divisible by 3");
        }

        descriptors = List.copyOf(descriptors);
        vertexRemap = vertexRemap.clone();
        triangles = triangles.clone();
        bounds = List.copyOf(bounds);

        for (MgiMeshletDescriptor descriptor : descriptors) {
            if (descriptor == null) {
                throw new NullPointerException("descriptor");
            }
            long remapEnd = (long) descriptor.vertexRemapOffset() + descriptor.vertexCount();
            if (remapEnd > vertexRemap.length) {
                throw new IllegalArgumentException("meshlet descriptor remap range exceeds payload");
            }
            long triIndexEnd = ((long) descriptor.triangleOffset() + descriptor.triangleCount()) * 3L;
            if (triIndexEnd > triangles.length) {
                throw new MgiValidationException("meshlet descriptor triangle range exceeds payload");
            }
            if (descriptor.boundsIndex() >= bounds.size()) {
                throw new IllegalArgumentException("meshlet descriptor boundsIndex out of range");
            }

            int remapStart = descriptor.vertexRemapOffset();
            int remapLimit = remapStart + descriptor.vertexCount();
            for (int i = remapStart; i < remapLimit; i++) {
                if (vertexRemap[i] < 0) {
                    throw new IllegalArgumentException("vertex remap entries must be >= 0");
                }
            }

            int triStart = descriptor.triangleOffset() * 3;
            int triLimit = triStart + descriptor.triangleCount() * 3;
            for (int i = triStart; i < triLimit; i++) {
                int local = triangles[i];
                if (local < 0 || local >= descriptor.vertexCount()) {
                    throw new IllegalArgumentException("triangle local index out of meshlet-local vertex range");
                }
            }
        }
    }
}
