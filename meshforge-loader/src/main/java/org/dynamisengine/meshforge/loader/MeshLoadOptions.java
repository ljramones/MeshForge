package org.dynamisengine.meshforge.loader;

import java.io.IOException;
import org.dynamisengine.gltf.ResourceResolver;

/**
 * Loader-side options controlling import behavior.
 */
public final class MeshLoadOptions {
    private static final MeshLoadOptions DEFAULTS = builder().build();

    /** Called before reading a resolved external glTF buffer. */
    @FunctionalInterface
    public interface ExternalBufferObserver {
        void reading(String relativeUri, java.nio.file.Path resolvedFile) throws IOException;
    }

    /** Polygon counters for one completed OBJ, PLY or OFF import. */
    public record PolygonReport(int skippedZeroArea, int fanFallbacks, int authoredDegenerateTriangles) {}

    private final ResourceResolver resourceResolver;
    ResourceResolver resourceResolver() { return resourceResolver; }

    private final ExternalBufferObserver externalBufferObserver;
    private final java.util.function.Consumer<PolygonReport> polygonReporter;
    void externalBuffer(String uri, java.nio.file.Path file) throws IOException { externalBufferObserver.reading(uri, file); }
    void report(PolygonReport stats) { polygonReporter.accept(stats); }

    private final int maxVertices, maxIndices;
    private final long maxDecodedBytes;

    public int maxVertices() { return maxVertices; }
    public int maxIndices() { return maxIndices; }
    public long maxDecodedBytes() { return maxDecodedBytes; }

    void geometry(long vertices, long indices, long stride) throws IOException {
        if (vertices < 0 || vertices > maxVertices || indices < 0 || indices > maxIndices
                || stride < 0 || indices * 4 > maxDecodedBytes
                || (vertices != 0 && stride > (maxDecodedBytes - indices * 4) / vertices)) {
            throw new IOException("Mesh exceeds geometry limits");
        }
    }

    static int inputLength(long length, String field) throws IOException {
        if (length < 0 || length > Integer.MAX_VALUE - 8) throw new IOException(field + " exceeds Java array limit");
        return (int) length;
    }

    int arrayLength(long bytes, String field) throws IOException {
        if (bytes < 0 || bytes > maxDecodedBytes || bytes > Integer.MAX_VALUE - 8) {
            throw new IOException(field + " exceeds byte limit");
        }
        return (int) bytes;
    }

    private MeshLoadOptions(Builder builder) {
        resourceResolver = builder.resourceResolver;
        externalBufferObserver = builder.externalBufferObserver;
        polygonReporter = builder.polygonReporter;
        maxVertices = builder.maxVertices;
        maxIndices = builder.maxIndices;
        maxDecodedBytes = builder.maxDecodedBytes;
    }

    /**
     * Executes defaults.
     * @return resulting value
     */
    public static MeshLoadOptions defaults() {
        return DEFAULTS;
    }

    /**
     * Creates builder.
     * @return resulting value
     */
    public static Builder builder() {
        return new Builder();
    }

    /** @deprecated Both meshopt extensions currently require preprocessing. */
    @Deprecated
    public boolean meshoptDecodeEnabled() {
        return false;
    }

    public static final class Builder {
        private int maxVertices = 50_000_000, maxIndices = 150_000_000;
        private long maxDecodedBytes = 2L << 30;

        private ResourceResolver resourceResolver;

        /** Opens external glTF buffers for archive imports. Path imports resolve beside the asset. */
        public Builder resourceResolver(ResourceResolver resolver) {
            this.resourceResolver = java.util.Objects.requireNonNull(resolver);
            return this;
        }

        private ExternalBufferObserver externalBufferObserver = (uri, file) -> {};
        private java.util.function.Consumer<PolygonReport> polygonReporter = stats -> {};

        public Builder onExternalBuffer(ExternalBufferObserver observer) {
            externalBufferObserver = java.util.Objects.requireNonNull(observer);
            return this;
        }

        public Builder onPolygonReport(java.util.function.Consumer<PolygonReport> reporter) {
            polygonReporter = java.util.Objects.requireNonNull(reporter);
            return this;
        }

        public Builder maxVertices(int value) {
            if (value < 0) throw new IllegalArgumentException("Negative vertex limit");
            maxVertices = value;
            return this;
        }

        public Builder maxIndices(int value) {
            if (value < 0) throw new IllegalArgumentException("Negative index limit");
            maxIndices = value;
            return this;
        }

        public Builder maxDecodedBytes(long value) {
            if (value < 0) throw new IllegalArgumentException("Negative byte limit");
            maxDecodedBytes = value;
            return this;
        }

        /** @deprecated Retained for source compatibility. Both modes report unsupported compression. */
        @Deprecated
        public Builder meshoptDecodeEnabled(boolean enabled) {
            return this;
        }

        public MeshLoadOptions build() {
            return new MeshLoadOptions(this);
        }
    }
}

