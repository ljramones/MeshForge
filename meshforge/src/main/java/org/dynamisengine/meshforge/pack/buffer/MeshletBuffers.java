package org.dynamisengine.meshforge.pack.buffer;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Utilities for packing meshlet descriptors into GPU-uploadable buffers.
 */
public final class MeshletBuffers {
    /**
     * Eight integer fields, six AABB floats and eleven sphere/cone floats.
     */
    public static final int RAW_DESCRIPTOR_BYTES = 100;

    private MeshletBuffers() {
    }

    /**
     * Executes descriptorStrideBytes.
     * @param alignmentBytes parameter value
     * @return resulting value
     */
    public static int descriptorStrideBytes(int alignmentBytes) {
        return align(RAW_DESCRIPTOR_BYTES, alignmentBytes <= 0 ? 1 : alignmentBytes);
    }

    /**
     * Executes packDescriptors.
     * @param meshlets parameter value
     * @param alignmentBytes parameter value
     * @return resulting value
     */
    public static ByteBuffer packDescriptors(MeshletBufferView meshlets, int alignmentBytes) {
        int size = descriptorBytes(meshlets, alignmentBytes);
        return writeDescriptors(meshlets, alignmentBytes, ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN));
    }

    /** Writes little-endian descriptors at offset zero and returns a view of the bytes used. */
    public static ByteBuffer packDescriptors(MeshletBufferView meshlets, int alignmentBytes, MemorySegment destination) {
        return writeDescriptors(meshlets, alignmentBytes, buffer(destination, descriptorBytes(meshlets, alignmentBytes)));
    }

    private static int descriptorBytes(MeshletBufferView meshlets, int alignmentBytes) {
        return meshlets == null ? 0 : Math.multiplyExact(meshlets.meshletCount(), descriptorStrideBytes(alignmentBytes));
    }

    private static ByteBuffer writeDescriptors(MeshletBufferView meshlets, int alignmentBytes, ByteBuffer out) {
        int count = meshlets == null ? 0 : meshlets.meshletCount();
        int stride = descriptorStrideBytes(alignmentBytes);
        int vertexOffset = 0, triangleOffset = 0;
        for (int i = 0; i < count; i++) {
            Meshlet m = meshlets.meshlet(i);
            int start = out.position();
            out.putInt(m.firstTriangle());
            out.putInt(m.triangleCount());
            out.putInt(m.firstIndex());
            out.putInt(m.indexCount());
            out.putInt(m.uniqueVertexCount());
            out.putInt(m.submeshIndex());
            out.putInt(vertexOffset);
            out.putInt(triangleOffset);
            vertexOffset = Math.addExact(vertexOffset, m.uniqueVertexCount());
            triangleOffset = Math.addExact(triangleOffset, m.indexCount());
            out.putFloat(m.bounds().minX());
            out.putFloat(m.bounds().minY());
            out.putFloat(m.bounds().minZ());
            out.putFloat(m.bounds().maxX());
            out.putFloat(m.bounds().maxY());
            out.putFloat(m.bounds().maxZ());
            m.cullBounds().write(out.asFloatBuffer());
            out.position(out.position() + org.dynamisengine.meshforge.core.bounds.MeshletCullBounds.FLOATS * Float.BYTES);
            int wrote = out.position() - start;
            for (int pad = wrote; pad < stride; pad++) {
                out.put((byte) 0);
            }
        }

        out.flip();
        return out;
    }

    /** Concatenated 32-bit local-to-global vertex remaps in descriptor order. */
    public static ByteBuffer packVertices(MeshletBufferView meshlets) {
        return writeVertices(meshlets, ByteBuffer.allocateDirect(sizeOfVertices(meshlets)).order(ByteOrder.LITTLE_ENDIAN));
    }

    /** Writes directly into caller storage and returns a view of the occupied bytes. */
    public static ByteBuffer packVertices(MeshletBufferView meshlets, MemorySegment destination) {
        return writeVertices(meshlets, buffer(destination, sizeOfVertices(meshlets)));
    }

    private static int sizeOfVertices(MeshletBufferView meshlets) {
        int count = 0;
        for (var meshlet : meshlets.asList()) count = Math.addExact(count, meshlet.uniqueVertexCount());
        return Math.multiplyExact(count, Integer.BYTES);
    }

    private static ByteBuffer writeVertices(MeshletBufferView meshlets, ByteBuffer out) {
        var ints = out.asIntBuffer();
        for (var m : meshlets.asList()) ints.put(m.vertexView());
        out.position(ints.position() * Integer.BYTES);
        return out.flip();
    }

    /** Concatenated unsigned-byte local triangles. Descriptor offsets are in bytes. */
    public static ByteBuffer packTriangles(MeshletBufferView meshlets) {
        return writeTriangles(meshlets, ByteBuffer.allocateDirect(sizeOfTriangles(meshlets)).order(ByteOrder.LITTLE_ENDIAN));
    }

    /** Writes directly into caller storage and returns a view of the occupied bytes. */
    public static ByteBuffer packTriangles(MeshletBufferView meshlets, MemorySegment destination) {
        return writeTriangles(meshlets, buffer(destination, sizeOfTriangles(meshlets)));
    }

    private static int sizeOfTriangles(MeshletBufferView meshlets) {
        int count = 0;
        for (var meshlet : meshlets.asList()) count = Math.addExact(count, meshlet.indexCount());
        return count;
    }

    private static ByteBuffer writeTriangles(MeshletBufferView meshlets, ByteBuffer out) {
        for (var m : meshlets.asList()) out.put(m.triangleView());
        return out.flip();
    }

    private static ByteBuffer buffer(MemorySegment destination, int bytes) {
        if (destination.isReadOnly() || destination.byteSize() < bytes)
            throw new IllegalArgumentException("Writable meshlet destination needs " + bytes + " bytes");
        return destination.asSlice(0, bytes).asByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
    }

    private static int align(int value, int alignment) {
        if (alignment <= 1) {
            return value;
        }
        int mask = alignment - 1;
        return (value + mask) & ~mask;
    }
}
