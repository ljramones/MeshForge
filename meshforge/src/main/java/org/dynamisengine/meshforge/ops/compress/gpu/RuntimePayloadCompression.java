package org.dynamisengine.meshforge.ops.compress.gpu;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;

/**
 * Small utility seam for runtime payload compression feasibility work.
 */
public final class RuntimePayloadCompression {
    private static final int BUFFER_CHUNK_BYTES = 8 * 1024;

    private RuntimePayloadCompression() {
    }

    /**
     * Compresses payload bytes using the requested mode.
     */
    public static byte[] compress(ByteBuffer payloadBytes, RuntimePayloadCompressionMode mode) {
        Objects.requireNonNull(payloadBytes, "payloadBytes");
        Objects.requireNonNull(mode, "mode");

        byte[] source = toByteArray(payloadBytes);
        return compress(source, mode);
    }

    /**
     * Compresses payload bytes using the requested mode.
     */
    public static byte[] compress(byte[] payloadBytes, RuntimePayloadCompressionMode mode) {
        Objects.requireNonNull(payloadBytes, "payloadBytes");
        Objects.requireNonNull(mode, "mode");

        return switch (mode) {
            case NONE -> payloadBytes.clone();
            case DEFLATE -> deflate(payloadBytes);
        };
    }

    /**
     * Decompresses payload bytes using the requested mode.
     */
    public static byte[] decompress(byte[] payloadBytes, int expectedBytes, RuntimePayloadCompressionMode mode) {
        Objects.requireNonNull(payloadBytes, "payloadBytes");
        Objects.requireNonNull(mode, "mode");
        if (expectedBytes < 0) {
            throw new IllegalArgumentException("expectedBytes must be >= 0");
        }

        byte[] out = switch (mode) {
            case NONE -> payloadBytes.clone();
            case DEFLATE -> inflate(payloadBytes, expectedBytes);
        };
        if (out.length != expectedBytes) {
            throw new IllegalArgumentException(
                "decompressed size mismatch: expected=" + expectedBytes + " actual=" + out.length
            );
        }
        return out;
    }

    private static byte[] deflate(byte[] source) {
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        deflater.setInput(source);
        deflater.finish();
        try (ByteArrayOutputStream out = new ByteArrayOutputStream(source.length)) {
            byte[] buffer = new byte[BUFFER_CHUNK_BYTES];
            while (!deflater.finished()) {
                int written = deflater.deflate(buffer);
                if (written == 0 && deflater.needsInput()) {
                    break;
                }
                out.write(buffer, 0, written);
            }
            return out.toByteArray();
        } catch (Exception ex) {
            throw new IllegalStateException("deflate failed", ex);
        } finally {
            deflater.end();
        }
    }

    private static byte[] inflate(byte[] source, int expectedBytes) {
        Inflater inflater = new Inflater();
        inflater.setInput(source);
        // Grow only as data arrives. A declared output size alone must never trigger allocation.
        var out = new ByteArrayOutputStream(Math.min(BUFFER_CHUNK_BYTES, expectedBytes));
        byte[] buffer = new byte[BUFFER_CHUNK_BYTES];
        try {
            while (!inflater.finished()) {
                int remaining = expectedBytes - out.size();
                int limit = remaining < buffer.length ? remaining + 1 : buffer.length;
                int written = inflater.inflate(buffer, 0, limit);
                if (written > remaining) {
                    throw new IllegalArgumentException("inflate output exceeds expected size");
                }
                if (written == 0 && !inflater.finished()) {
                    throw new IllegalArgumentException("incomplete deflate stream or missing dictionary");
                }
                out.write(buffer, 0, written);
            }
            return out.toByteArray();
        } catch (DataFormatException ex) {
            throw new IllegalArgumentException("invalid deflate stream", ex);
        } finally {
            inflater.end();
        }
    }

    private static byte[] toByteArray(ByteBuffer source) {
        ByteBuffer view = source.asReadOnlyBuffer();
        byte[] out = new byte[view.remaining()];
        view.get(out);
        return out;
    }
}

