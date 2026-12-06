package org.dynamisengine.meshforge.pack.buffer;

import java.nio.ByteBuffer;
import java.util.List;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;

/**
 * Read-only packed geometry. A view returned by a workspace borrows its storage until the next
 * pack into that workspace. Use {@link #copy()} to retain the result across packs or threads.
 * Each buffer accessor returns an independent cursor.
 */
public interface PackedMeshView {
    VertexLayout layout();
    ByteBuffer vertexBuffer();
    PackedMesh.IndexType indexType();
    int indexCount();
    ByteBuffer indexBytes();
    List<PackedMesh.SubmeshRange> submeshes();
    /** Additional index streams. Each level shares this view's vertex buffer. */
    default List<PackedLodLevel> lodLevels() { return List.of(); }
    MeshletBufferView meshletsOrNull();
    ByteBuffer meshletDescriptorBufferOrNull();
    int meshletDescriptorStrideBytes();

    default int vertexCount() {
        int stride = layout().strideBytes();
        return stride == 0 ? 0 : vertexBuffer().remaining() / stride;
    }

    default boolean hasMeshlets() {
        return meshletsOrNull() != null && meshletsOrNull().meshletCount() > 0;
    }

    /** Returns an owned snapshot of the vertex, index, submesh and meshlet streams. */
    default PackedMesh copy() {
        return PackedMesh.snapshotOf(this);
    }
}
