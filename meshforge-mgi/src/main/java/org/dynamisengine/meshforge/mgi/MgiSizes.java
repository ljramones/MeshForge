package org.dynamisengine.meshforge.mgi;

/** Checks wire counts against the bytes available before narrowing or allocating. */
final class MgiSizes {
    private MgiSizes() {}

    static void directory(int count, long bytes) {
        requireFits("chunk directory", count, MgiConstants.CHUNK_ENTRY_SIZE_BYTES, bytes);
    }

    static void vertices(int count, int stride, long bytes) {
        requireFits("vertex count", count, stride, bytes);
    }

    static void schema(int count, long bytes) {
        requireFits("attribute schema count", count, 4 * Integer.BYTES, bytes);
    }

    static void submeshes(int count, long bytes) {
        requireFits("submesh count", count, MgiStaticMeshWriter.SUBMESH_ENTRY_INTS * Integer.BYTES, bytes);
    }

    static void requireFits(String field, int count, int stride, long available) {
        if (count < 0 || available < 0 || (long) count * stride > available) {
            throw new MgiValidationException(field + " exceeds payload");
        }
    }
}
