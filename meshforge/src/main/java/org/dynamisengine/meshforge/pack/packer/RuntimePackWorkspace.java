package org.dynamisengine.meshforge.pack.packer;

import java.lang.foreign.MemorySegment;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.AbstractList;
import java.util.List;
import org.dynamisengine.meshforge.pack.buffer.PackedLodLevel;
import org.dynamisengine.meshforge.pack.buffer.MeshletBufferView;
import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;

/**
 * Reusable destination/scratch for allocation-disciplined runtime pack paths.
 */
public final class RuntimePackWorkspace {
    private static final ByteBuffer EMPTY = ByteBuffer.allocateDirect(0).order(ByteOrder.LITTLE_ENDIAN);
    private ByteBuffer vertexBuffer = EMPTY.duplicate().order(ByteOrder.LITTLE_ENDIAN);
    private ByteBuffer indexBuffer = EMPTY.duplicate().order(ByteOrder.LITTLE_ENDIAN);
    private final MemorySegment destination;
    private long offset;

    public RuntimePackWorkspace() {
        this.destination = null;
    }

    RuntimePackWorkspace(MemorySegment destination) {
        this.destination = java.util.Objects.requireNonNull(destination);
        if (destination.isReadOnly()) throw new IllegalArgumentException("Packing requires a writable destination");
    }

    private MemorySegment nextSlice(int bytes) {
        var slice = destination.asSlice(offset, bytes);
        offset += bytes;
        return slice;
    }

    private ByteBuffer nextBuffer(int bytes) {
        return nextSlice(bytes).asByteBuffer().order(ByteOrder.LITTLE_ENDIAN);
    }

    private PackedMesh.IndexType indexType;
    private int indexCount;
    private List<PackedLodLevel> lodLevels = List.of();
    private VertexLayout cachedLayout;
    private VertexFormat cachedUvFormat;
    private VertexFormat cachedJointsFormat;
    private PackSpec cachedSpec;
    private int cachedLayoutMask = Integer.MIN_VALUE;
    private int[] submeshFirst = new int[0];
    private int[] submeshCount = new int[0];
    private Object[] submeshMaterial = new Object[0];
    private int submeshSize;

    private VertexLayout packedLayout;
    private MeshletBufferView meshlets;
    private ByteBuffer descriptors;
    private int descriptorStride;

    private final List<PackedMesh.SubmeshRange> ranges = new AbstractList<>() {
        @Override public int size() { return submeshSize; }
        @Override public PackedMesh.SubmeshRange get(int i) {
            return new PackedMesh.SubmeshRange(submeshFirstIndex(i), submeshIndexCount(i), submeshMaterialId(i));
        }
    };

    private final PackedMeshView view = new PackedMeshView() {
        public VertexLayout layout() { return packedLayout; }
        public ByteBuffer vertexBuffer() { return readOnly(RuntimePackWorkspace.this.vertexBuffer); }
        public PackedMesh.IndexType indexType() { return indexType; }
        public int indexCount() { return indexCount; }
        public ByteBuffer indexBytes() { return indexBufferOrNull(); }
        public List<PackedMesh.SubmeshRange> submeshes() { return ranges; }
        public List<PackedLodLevel> lodLevels() { return lodLevels; }
        public MeshletBufferView meshletsOrNull() { return meshlets; }
        public ByteBuffer meshletDescriptorBufferOrNull() { return readOnly(descriptors); }
        public int meshletDescriptorStrideBytes() { return descriptorStride; }
    };

    /** Borrows the result of the most recent complete pack. */
    public PackedMeshView view() { return view; }

    void setLodLevels(List<PackedLodLevel> levels) { lodLevels = levels; }

    void setLayout(VertexLayout layout) { packedLayout = layout; }

    void setExtras(RuntimePackPlan plan) {
        meshlets = plan.meshlets;
        descriptorStride = plan.descriptorStride;
        if (plan.levels.isEmpty() && meshlets == null) {
            lodLevels = List.of();
            descriptors = null;
        } else if (destination == null) {
            var extras = plan.ownedExtras();
            lodLevels = extras.lods();
            descriptors = extras.descriptors();
        } else {
            lodLevels = plan.levels.stream().map(level -> {
                var type = IndexPacker.type(level, plan.indexPolicy);
                return IndexPacker.packLevel(level, type, nextBuffer(IndexPacker.byteSize(level.indexCount(), type)));
            }).toList();
            descriptors = meshlets == null ? null : MeshletBuffers.packDescriptors(meshlets, plan.alignment,
                nextSlice(Math.multiplyExact(meshlets.meshletCount(), descriptorStride)));
        }
    }

    void clearMeshlets() {
        meshlets = null;
        descriptors = null;
        descriptorStride = 0;
    }

    // Used exclusively with a new, unshared workspace for the owned entry point.
    PackedMesh takeOwnership() {
        var indices = indexType == null ? null : PackedMesh.IndexBufferView.takeOwnership(indexType, indexBuffer, indexCount);
        return PackedMesh.takeOwnership(packedLayout, vertexBuffer, indices, ranges, meshlets, descriptors, descriptorStride, lodLevels);
    }

    private static ByteBuffer readOnly(ByteBuffer buffer) {
        return buffer == null ? null : buffer.asReadOnlyBuffer().order(buffer.order());
    }

    public ByteBuffer vertexBuffer() {
        return readOnly(vertexBuffer);
    }

    public ByteBuffer indexBufferOrNull() {
        return indexType == null ? null : readOnly(indexBuffer);
    }

    public PackedMesh.IndexType indexTypeOrNull() {
        return indexType;
    }

    public int indexCount() {
        return indexCount;
    }

    public int vertexBytes() {
        return vertexBuffer.limit();
    }

    public int indexBytes() {
        return indexCount == 0 ? 0 : indexBuffer.limit();
    }

    public int submeshCount() {
        return submeshSize;
    }

    public int submeshFirstIndex(int index) {
        if (index < 0 || index >= submeshSize) {
            throw new IndexOutOfBoundsException("submesh index out of range: " + index);
        }
        return submeshFirst[index];
    }

    public int submeshIndexCount(int index) {
        if (index < 0 || index >= submeshSize) {
            throw new IndexOutOfBoundsException("submesh index out of range: " + index);
        }
        return submeshCount[index];
    }

    public Object submeshMaterialId(int index) {
        if (index < 0 || index >= submeshSize) {
            throw new IndexOutOfBoundsException("submesh index out of range: " + index);
        }
        return submeshMaterial[index];
    }

    VertexLayout resolveLayout(
        PackSpec spec,
        int layoutMask,
        VertexFormat positionFormat,
        VertexFormat normalFormat,
        VertexFormat tangentFormat,
        VertexFormat uvFormat,
        VertexFormat colorFormat,
        VertexFormat jointsFormat,
        VertexFormat weightsFormat
    ) {
        if (cachedLayout != null && cachedSpec == spec && cachedLayoutMask == layoutMask
            && cachedUvFormat == uvFormat && cachedJointsFormat == jointsFormat) {
            return cachedLayout;
        }

        cachedLayout = MeshPacker.buildLayout(spec, layoutMask, positionFormat, normalFormat, tangentFormat,
            uvFormat, colorFormat, jointsFormat, weightsFormat);
        cachedUvFormat = uvFormat;
        cachedJointsFormat = jointsFormat;
        cachedSpec = spec;
        cachedLayoutMask = layoutMask;
        return cachedLayout;
    }

    ByteBuffer ensureVertexBufferCapacity(int requiredBytes) {
        if (destination != null) vertexBuffer = nextBuffer(requiredBytes);
        else if (vertexBuffer.capacity() < requiredBytes) {
            vertexBuffer = ByteBuffer.allocateDirect(requiredBytes).order(ByteOrder.LITTLE_ENDIAN);
        }
        vertexBuffer.clear();
        vertexBuffer.limit(requiredBytes);
        return vertexBuffer;
    }

    ByteBuffer ensureIndexBufferCapacity(int requiredBytes) {
        if (destination != null) indexBuffer = nextBuffer(requiredBytes);
        else if (indexBuffer.capacity() < requiredBytes) {
            indexBuffer = ByteBuffer.allocateDirect(requiredBytes).order(ByteOrder.LITTLE_ENDIAN);
        }
        indexBuffer.clear();
        indexBuffer.limit(requiredBytes);
        return indexBuffer;
    }

    void setIndexPayload(PackedMesh.IndexType type, int count, int bytes) {
        this.indexType = type;
        this.indexCount = count;
        indexBuffer.limit(bytes);
        indexBuffer.position(0);
    }

    void clearIndexPayload() {
        this.indexType = null;
        this.indexCount = 0;
        indexBuffer.clear();
        indexBuffer.limit(0);
    }

    private void ensureSubmeshCapacity(int required) {
        if (submeshFirst.length < required) {
            submeshFirst = new int[required];
            submeshCount = new int[required];
            submeshMaterial = new Object[required];
        }
    }

    void setSubmeshes(List<Submesh> source) {
        int size = source.size();
        ensureSubmeshCapacity(size);
        for (int i = 0; i < size; i++) {
            Submesh submesh = source.get(i);
            submeshFirst[i] = submesh.firstIndex();
            submeshCount[i] = submesh.indexCount();
            submeshMaterial[i] = submesh.materialId();
        }
        submeshSize = size;
    }
}
