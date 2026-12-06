package org.dynamisengine.meshforge.loader;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.Objects;

/** Stream over the caller's remaining bytes, with a private cursor. */
final class BufferInput extends InputStream {
    private final ByteBuffer bytes;

    BufferInput(ByteBuffer source) {
        bytes = source.slice();
    }

    @Override public int read() {
        return bytes.hasRemaining() ? Byte.toUnsignedInt(bytes.get()) : -1;
    }

    @Override public int read(byte[] dst, int offset, int length) {
        Objects.checkFromIndexSize(offset, length, dst.length);
        if (length == 0) return 0;
        if (!bytes.hasRemaining()) return -1;
        int count = Math.min(length, bytes.remaining());
        bytes.get(dst, offset, count);
        return count;
    }
}
