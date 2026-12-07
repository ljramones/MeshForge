package org.dynamisengine.meshforge.pack.buffer;

import org.dynamisengine.meshforge.pack.layout.VertexLayout;

import java.nio.ByteBuffer;
import java.util.List;

/**
 * Immutable runtime-oriented mesh buffer payload produced by the packer.
 * <p>
 * The object contains packed vertex/index data, submesh index ranges, and
 * optional meshlet streams/descriptor metadata.
 */
public final class PackedMesh implements PackedMeshView {
    private final List<PackedLodLevel> lodLevels;
    private final VertexLayout layout;
    private final ByteBuffer vertexBuffer;
    private final IndexBufferView indexBuffer;
    private final List<SubmeshRange> submeshes;
    private final MeshletBufferView meshlets;
    private final ByteBuffer meshletDescriptorBuffer;
    private final int meshletDescriptorStrideBytes;

    /**
     * Creates a packed mesh without meshlet streams.
     *
     * @param layout packed vertex layout
     * @param vertexBuffer packed vertex buffer
     * @param indexBuffer packed index buffer
     * @param submeshes submesh index ranges
     */
    public PackedMesh(
        VertexLayout layout,
        ByteBuffer vertexBuffer,
        IndexBufferView indexBuffer,
        List<SubmeshRange> submeshes
    ) {
        this(layout, vertexBuffer, indexBuffer, submeshes, null);
    }

    /**
     * Creates a packed mesh with optional meshlet stream.
     *
     * @param layout packed vertex layout
     * @param vertexBuffer packed vertex buffer
     * @param indexBuffer packed index buffer
     * @param submeshes submesh index ranges
     * @param meshlets optional meshlet stream
     */
    public PackedMesh(
        VertexLayout layout,
        ByteBuffer vertexBuffer,
        IndexBufferView indexBuffer,
        List<SubmeshRange> submeshes,
        MeshletBufferView meshlets
    ) {
        this(layout, vertexBuffer, indexBuffer, submeshes, meshlets, null, 0);
    }

    /**
     * Creates a packed mesh with full optional meshlet descriptor payload.
     *
     * @param layout packed vertex layout
     * @param vertexBuffer packed vertex buffer
     * @param indexBuffer packed index buffer
     * @param submeshes submesh index ranges
     * @param meshlets optional meshlet stream
     * @param meshletDescriptorBuffer optional descriptor buffer
     * @param meshletDescriptorStrideBytes descriptor stride in bytes
     */
    public PackedMesh(
        VertexLayout layout,
        ByteBuffer vertexBuffer,
        IndexBufferView indexBuffer,
        List<SubmeshRange> submeshes,
        MeshletBufferView meshlets,
        ByteBuffer meshletDescriptorBuffer,
        int meshletDescriptorStrideBytes
    ) {
        this(snapshot(vertexBuffer), layout, indexBuffer, submeshes,
            meshlets, meshletDescriptorBuffer == null ? null : snapshot(meshletDescriptorBuffer),
            meshletDescriptorStrideBytes, List.of());
    }

    /**
     * Adopts freshly packed vertex and descriptor bytes. The caller transfers exclusive ownership
     * of the remaining ranges and must discard every writable alias. Use the constructors for
     * buffers owned or reused by application code.
     */
    public static PackedMesh takeOwnership(VertexLayout layout, ByteBuffer vertices, IndexBufferView indices,
                                          List<SubmeshRange> submeshes, MeshletBufferView meshlets,
                                          ByteBuffer descriptors, int descriptorStride) {
        return takeOwnership(layout, vertices, indices, submeshes, meshlets, descriptors, descriptorStride, List.of());
    }

    /** Adopts fresh buffers together with immutable lower levels sharing the supplied vertices. */
    public static PackedMesh takeOwnership(VertexLayout layout, ByteBuffer vertices, IndexBufferView indices,
                                          List<SubmeshRange> submeshes, MeshletBufferView meshlets,
                                          ByteBuffer descriptors, int descriptorStride, List<PackedLodLevel> lodLevels) {
        return new PackedMesh(vertices, layout, indices, submeshes, meshlets, descriptors, descriptorStride, lodLevels);
    }

    private PackedMesh(ByteBuffer vertices, VertexLayout layout, IndexBufferView indexBuffer,
                       List<SubmeshRange> submeshes, MeshletBufferView meshlets, ByteBuffer descriptors,
                       int meshletDescriptorStrideBytes, List<PackedLodLevel> lodLevels) {
        this.lodLevels = List.copyOf(lodLevels);
        this.layout = layout;
        this.vertexBuffer = vertices.slice().asReadOnlyBuffer().order(vertices.order());
        this.indexBuffer = indexBuffer;
        this.submeshes = List.copyOf(submeshes);
        this.meshlets = meshlets == null ? null : MeshletBufferView.of(meshlets.asList());
        this.meshletDescriptorBuffer = descriptors == null ? null
            : descriptors.slice().asReadOnlyBuffer().order(descriptors.order());
        this.meshletDescriptorStrideBytes = meshletDescriptorStrideBytes;
    }

    /**
     * Executes layout.
     * @return resulting value
     */
    public VertexLayout layout() {
        return layout;
    }

    /**
     * Returns an independent read-only view positioned at the first packed vertex byte.
     * @return packed vertices in layout order
     */
    public ByteBuffer vertexBuffer() {
        return readOnlyView(vertexBuffer);
    }

    /**
     * Executes indexBuffer.
     * @return resulting value
     */
    public IndexBufferView indexBuffer() {
        return indexBuffer;
    }

    /**
     * Returns submeshes.
     * @return resulting value
     */
    public List<SubmeshRange> submeshes() {
        return submeshes;
    }

    /**
     * Executes meshletsOrNull.
     * @return resulting value
     */
    public MeshletBufferView meshletsOrNull() {
        return meshlets;
    }

    /**
     * Checks whether this instance has hasMeshlets.
     * @return resulting value
     */
    public boolean hasMeshlets() {
        return meshlets != null && meshlets.meshletCount() > 0;
    }

    /**
     * Executes meshletDescriptorBufferOrNull.
     * @return resulting value
     */
    public ByteBuffer meshletDescriptorBufferOrNull() {
        return meshletDescriptorBuffer == null ? null : readOnlyView(meshletDescriptorBuffer);
    }

    /**
     * Executes meshletDescriptorStrideBytes.
     * @return resulting value
     */
    public int meshletDescriptorStrideBytes() {
        return meshletDescriptorStrideBytes;
    }

    @Override
    public IndexType indexType() {
        return indexBuffer == null ? null : indexBuffer.type();
    }

    @Override
    public ByteBuffer indexBytes() {
        return indexBuffer == null ? null : indexBuffer.buffer();
    }

    @Override
    public int indexCount() {
        return indexBuffer == null ? 0 : indexBuffer.indexCount();
    }

    @Override public List<PackedLodLevel> lodLevels() { return lodLevels; }

    @Override
    public PackedMesh copy() {
        return this;
    }

    static PackedMesh snapshotOf(PackedMeshView view) {
        var indices = view.indexType() == null ? null : new IndexBufferView(view.indexType(), view.indexBytes(), view.indexCount());
        var descriptors = view.meshletDescriptorBufferOrNull();
        var levels = view.lodLevels().stream().map(level -> {
            var stream = level.indices();
            return new PackedLodLevel(new IndexBufferView(stream.type(), stream.buffer(), stream.indexCount()),
                level.error(), level.draws());
        }).toList();
        return takeOwnership(view.layout(), snapshot(view.vertexBuffer()), indices, view.submeshes(), view.meshletsOrNull(),
            descriptors == null ? null : snapshot(descriptors), view.meshletDescriptorStrideBytes(), levels);
    }

    private static ByteBuffer snapshot(ByteBuffer source) {
        ByteBuffer copy = source.isDirect()
            ? ByteBuffer.allocateDirect(source.remaining())
            : ByteBuffer.allocate(source.remaining());
        copy.order(source.order()).put(source.duplicate()).flip();
        return readOnlyView(copy);
    }

    private static ByteBuffer readOnlyView(ByteBuffer source) {
        return source.asReadOnlyBuffer().order(source.order());
    }

    /**
     * Immutable index range + material binding for one submesh.
     *
     * @param firstIndex first index in the packed index buffer
     * @param indexCount number of indices in this range
     * @param materialId optional material identifier
     */
    public record SubmeshRange(int firstIndex, int indexCount, Object materialId) {
    }

    /**
     * Packed index primitive width.
     */
    public enum IndexType {
        /** 16-bit unsigned indices. */
        UINT16,
        /** 32-bit unsigned indices. */
        UINT32
    }

    /**
     * Immutable view of index buffer bytes and metadata.
     *
     */
    public static final class IndexBufferView {
        private final IndexType type;
        private final ByteBuffer bytes;
        private final int count;

        public IndexBufferView(IndexType type, ByteBuffer buffer, int indexCount) {
            this(snapshot(buffer), type, indexCount);
        }

        private IndexBufferView(ByteBuffer bytes, IndexType type, int count) {
            this.bytes = bytes.slice().asReadOnlyBuffer().order(bytes.order());
            this.type = type;
            this.count = count;
        }

        /** Adopts exclusive ownership of freshly allocated index bytes. */
        public static IndexBufferView takeOwnership(IndexType type, ByteBuffer bytes, int count) {
            return new IndexBufferView(bytes, type, count);
        }

        public IndexType type() { return type; }
        public int indexCount() { return count; }
        public ByteBuffer buffer() { return readOnlyView(bytes); }
    }
}
