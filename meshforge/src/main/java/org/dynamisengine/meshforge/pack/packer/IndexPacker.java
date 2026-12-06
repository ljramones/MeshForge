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
        if (indices.length == Integer.MAX_VALUE) {
            throw new IllegalStateException("indexCount exceeds supported limit: " + indices.length);
        }
        boolean canUse16 = canUse16Bit(indices);
        if (indices.length > 0 && policy == PackSpec.IndexPolicy.FORCE_32) {
            canUse16 = false;
        }

        if (canUse16) {
            final ByteBuffer data;
            try {
                data = workspace.ensureIndexBufferCapacity(Math.multiplyExact(indices.length + (indices.length & 1), 2));
            } catch (ArithmeticException ex) {
                throw new IllegalStateException("Index buffer size overflow for UINT16 with indexCount=" + indices.length, ex);
            }
            data.position(0);
            for (int value : indices) {
                data.putShort((short) value);
            }
            if ((indices.length & 1) != 0) data.putShort((short) 0);
            workspace.setIndexPayload(PackedMesh.IndexType.UINT16, indices.length, data.position());
            return;
        }

        final ByteBuffer data;
        try {
            data = workspace.ensureIndexBufferCapacity(Math.multiplyExact(indices.length, 4));
        } catch (ArithmeticException ex) {
            throw new IllegalStateException("Index buffer size overflow for UINT32 with indexCount=" + indices.length, ex);
        }
        data.position(0);
        data.asIntBuffer().put(indices);
        workspace.setIndexPayload(PackedMesh.IndexType.UINT32, indices.length, indices.length * Integer.BYTES);
    }

    static PackedLodLevel packLevel(LodLevel level, PackSpec.IndexPolicy policy) {
        boolean narrow = policy != PackSpec.IndexPolicy.FORCE_32;
        for (int i = 0; narrow && i < level.indexCount(); i++) narrow = level.index(i) < 0xffff;
        int width = narrow ? 2 : 4;
        int size = Math.toIntExact((width * (long)level.indexCount() + 3) & ~3L);
        var data = ByteBuffer.allocateDirect(size).order(ByteOrder.LITTLE_ENDIAN);
        if (narrow) {
            for (int i = 0; i < level.indexCount(); i++) data.putShort(i * 2, (short)level.index(i));
        } else {
            for (int i = 0; i < level.indexCount(); i++) data.putInt(i * 4, level.index(i));
        }
        var type = narrow ? PackedMesh.IndexType.UINT16 : PackedMesh.IndexType.UINT32;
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
