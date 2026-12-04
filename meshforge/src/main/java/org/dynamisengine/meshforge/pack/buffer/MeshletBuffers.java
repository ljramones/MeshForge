package org.dynamisengine.meshforge.pack.buffer;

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
        if (meshlets == null || meshlets.meshletCount() == 0) {
            return ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN);
        }

        int stride = descriptorStrideBytes(alignmentBytes);
        int count = meshlets.meshletCount();
        ByteBuffer out = ByteBuffer.allocateDirect(Math.multiplyExact(count, stride)).order(ByteOrder.LITTLE_ENDIAN);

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
        int count = 0;
        for (var m : meshlets.asList()) count = Math.addExact(count, m.uniqueVertexCount());
        var out = ByteBuffer.allocateDirect(Math.multiplyExact(count, 4)).order(ByteOrder.LITTLE_ENDIAN);
        var ints = out.asIntBuffer();
        for (var m : meshlets.asList()) ints.put(m.vertexView());
        out.position(ints.position() * Integer.BYTES);
        return out.flip();
    }

    /** Concatenated unsigned-byte local triangles. Descriptor offsets are in bytes. */
    public static ByteBuffer packTriangles(MeshletBufferView meshlets) {
        int count = 0;
        for (var m : meshlets.asList()) count = Math.addExact(count, m.indexCount());
        var out = ByteBuffer.allocateDirect(count).order(ByteOrder.LITTLE_ENDIAN);
        for (var m : meshlets.asList()) out.put(m.triangleView());
        return out.flip();
    }

    private static int align(int value, int alignment) {
        if (alignment <= 1) {
            return value;
        }
        int mask = alignment - 1;
        return (value + mask) & ~mask;
    }
}
