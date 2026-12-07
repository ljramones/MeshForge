package org.dynamisengine.meshforge.pack.packer;

import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import org.dynamisengine.meshforge.pack.buffer.PackedLodLevel;
import org.dynamisengine.meshforge.core.mesh.LodLevel;
import java.nio.ByteOrder;
import java.nio.ByteBuffer;

/**
 * Packs the logical index stream and zero-fills its four-byte upload padding.
 */
final class IndexPacker {

    private IndexPacker() {
    }

    static void packIndicesInto(int[] indices, PackSpec.IndexPolicy policy, RuntimePackWorkspace workspace) {
        var type = type(indices, policy);
        int bytes = byteSize(indices.length, type);
        var data = workspace.ensureIndexBufferCapacity(bytes);
        if (type == PackedMesh.IndexType.UINT16) {
            for (int value : indices) data.putShort((short) value);
            if ((indices.length & 1) != 0) data.putShort((short) 0);
        } else {
            data.asIntBuffer().put(indices);
        }
        workspace.setIndexPayload(type, indices.length, bytes);
    }

    static PackedLodLevel packLevel(LodLevel level, PackSpec.IndexPolicy policy) {
        var type = type(level, policy);
        return packLevel(level, type, ByteBuffer.allocateDirect(byteSize(level.indexCount(), type)).order(ByteOrder.LITTLE_ENDIAN));
    }

    static PackedMesh.IndexType type(int[] indices, PackSpec.IndexPolicy policy) {
        boolean narrow = canUse16Bit(indices) && (indices.length == 0 || policy != PackSpec.IndexPolicy.FORCE_32);
        return narrow ? PackedMesh.IndexType.UINT16 : PackedMesh.IndexType.UINT32;
    }

    static PackedMesh.IndexType type(LodLevel level, PackSpec.IndexPolicy policy) {
        boolean narrow = policy != PackSpec.IndexPolicy.FORCE_32;
        for (int i = 0; narrow && i < level.indexCount(); i++) narrow = level.index(i) < 0xffff;
        return narrow ? PackedMesh.IndexType.UINT16 : PackedMesh.IndexType.UINT32;
    }

    static int byteSize(int count, PackedMesh.IndexType type) {
        int width = type == PackedMesh.IndexType.UINT16 ? 2 : 4;
        long bytes = (width * (long) count + 3) & ~3L;
        if (bytes > Integer.MAX_VALUE)
            throw new IllegalStateException("Index buffer size overflow for " + type + " with indexCount=" + count);
        return (int) bytes;
    }

    static PackedLodLevel packLevel(LodLevel level, PackedMesh.IndexType type, ByteBuffer data) {
        if (type == PackedMesh.IndexType.UINT16) {
            for (int i = 0; i < level.indexCount(); i++) data.putShort(i * 2, (short)level.index(i));
        } else {
            for (int i = 0; i < level.indexCount(); i++) data.putInt(i * 4, level.index(i));
        }
        if ((level.indexCount() & 1) != 0 && type == PackedMesh.IndexType.UINT16)
            data.putShort(data.limit() - Short.BYTES, (short) 0);
        var indices = PackedMesh.IndexBufferView.takeOwnership(type, data, level.indexCount());
        return new PackedLodLevel(indices, level.error(), level.draws());
    }

    private static boolean canUse16Bit(int[] indices) {
        boolean fits = true;
        for (int value : indices) {
            if (value < 0) {
                throw new IllegalStateException("Index buffer contains negative index: " + value);
            }
            if (value >= 0xffff) {
                fits = false;
            }
        }
        return fits;
    }
}
