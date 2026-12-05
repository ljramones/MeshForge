package org.dynamisengine.meshforge.pack.packer;

import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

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
