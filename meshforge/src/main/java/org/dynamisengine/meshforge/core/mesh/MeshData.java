package org.dynamisengine.meshforge.core.mesh;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.bounds.Boundsf;
import org.dynamisengine.meshforge.core.topology.Topology;

import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.dynamisengine.meshforge.ops.optimize.MeshletPartition;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Editable authoring-time mesh representation.
 * <p>
 * A {@code MeshData} instance owns topology, schema-backed vertex attributes,
 * optional index data, submesh partitions, optional morph targets, and optional
 * cached bounds.
 */
public final class MeshData {
    private static final int MAX_SUBMESH_COUNT = 1_000_000;

    private final Topology topology;
    private VertexSchema schema;
    private int vertexCount;
    private final Map<AttributeKey, AttributeStorage> attributes = new LinkedHashMap<>();
    private MemorySegment indices;
    private final List<Submesh> submeshes = new ArrayList<>();
    private final List<MorphTarget> morphTargets = new ArrayList<>();
    private final List<Submesh> submeshesView = Collections.unmodifiableList(submeshes);
    private final List<MorphTarget> morphTargetsView = Collections.unmodifiableList(morphTargets);
    private Boundsf bounds;
    private MeshletPartition meshletPartition;
    private List<LodLevel> lodLevels = List.of();
    private long lodSourceFingerprint;

    /**
     * Creates a triangle mesh with the provided schema and vertex count.
     *
     * @param schema vertex schema
     * @param vertexCount vertex count
     */
    public MeshData(VertexSchema schema, int vertexCount) {
        this(Topology.TRIANGLES, schema, vertexCount, null, List.of(), List.of());
    }

    /**
     * Creates a mesh with explicit topology, indices, and submesh ranges.
     *
     * @param topology mesh topology
     * @param schema vertex schema
     * @param vertexCount vertex count
     * @param indices optional index buffer
     * @param submeshes submesh ranges
     */
    public MeshData(
        Topology topology,
        VertexSchema schema,
        int vertexCount,
        int[] indices,
        List<Submesh> submeshes
    ) {
        this(topology, schema, vertexCount, indices, submeshes, List.of());
    }

    /**
     * Creates a mesh with explicit topology, indices, submeshes, and morph targets.
     *
     * @param topology mesh topology
     * @param schema vertex schema
     * @param vertexCount vertex count
     * @param indices optional index buffer
     * @param submeshes submesh ranges
     * @param morphTargets morph target list
     */
    public MeshData(
        Topology topology,
        VertexSchema schema,
        int vertexCount,
        int[] indices,
        List<Submesh> submeshes,
        List<MorphTarget> morphTargets
    ) {
        if (topology == null) {
            throw new NullPointerException("topology");
        }
        if (schema == null) {
            throw new NullPointerException("schema");
        }
        if (vertexCount < 0) {
            throw new IllegalArgumentException("vertexCount < 0");
        }
        if (submeshes == null) {
            throw new NullPointerException("submeshes");
        }
        if (morphTargets == null) {
            throw new NullPointerException("morphTargets");
        }
        if (submeshes.size() > MAX_SUBMESH_COUNT) {
            throw new IllegalArgumentException(
                "submeshCount exceeds limit: " + submeshes.size() + " > " + MAX_SUBMESH_COUNT);
        }
        this.topology = topology;
        this.schema = schema;
        this.vertexCount = vertexCount;
        this.indices = indices == null ? null : MemorySegment.ofArray(indices.clone());
        this.submeshes.addAll(submeshes);
        setMorphTargets(morphTargets);

        for (Map.Entry<AttributeKey, VertexFormat> entry : schema.entries()) {
            AttributeKey key = entry.getKey();
            VertexFormat format = entry.getValue();
            attributes.put(key, AttributeStorage.allocate(key, format, vertexCount));
        }
    }

    /** Copies all editable geometry. Immutable bounds, morph streams and meshlets may be shared. */
    public MeshData copy() {
        return copy(schema);
    }

    /** Copies geometry into a new schema. Channels with matching formats retain their values.
     * Added or reformatted channels start at zero. Position format must be preserved. */
    public MeshData copy(VertexSchema destination) {
        if (schema.format(AttributeSemantic.POSITION, 0) != destination.format(AttributeSemantic.POSITION, 0))
            throw new IllegalArgumentException("Geometry copies require the source position format");
        MeshData copy = new MeshData(topology, destination, vertexCount, indicesOrNull(), submeshes, morphTargets);
        attributes.forEach((key, storage) -> {
            var target = copy.attributes.get(key);
            if (target != null && target.format == storage.format) storage.copyInto(target);
        });
        copy.bounds = bounds;
        copy.meshletPartition = meshletPartition;
        copy.lodLevels = lodLevels;
        copy.lodSourceFingerprint = lodSourceFingerprint;
        return copy;
    }

    /**
     * Returns schema.
     * @return resulting value
     */
    public VertexSchema schema() {
        return schema;
    }

    /**
     * Returns topology.
     * @return resulting value
     */
    public Topology topology() {
        return topology;
    }

    /**
     * Returns vertexCount.
     * @return resulting value
     */
    public int vertexCount() {
        return vertexCount;
    }

    /**
     * In-place vertex-count resizing is intentionally unsupported.
     * Create a new {@code MeshData} with the desired vertex count instead.
     *
     * @param newVertexCount requested vertex count
     */
    public void setVertexCount(int newVertexCount) {
        if (newVertexCount != this.vertexCount) {
            throw new UnsupportedOperationException(
                "Resizing MeshData in place is unsupported; create a new MeshData with desired vertexCount");
        }
    }

    /**
     * Returns indicesOrNull.
     * @return resulting value
     */
    public int[] indicesOrNull() {
        return indices == null ? null : (int[]) indices.heapBase().orElseThrow();
    }

    /** Mutable native-order index storage, or null for a non-indexed mesh. */
    public MemorySegment indexSegmentOrNull() {
        return indices;
    }

    /**
     * Sets optional triangle indices. Input is defensively copied.
     *
     * @param newIndices new index buffer, or {@code null}
     */
    public void setIndices(int[] newIndices) {
        meshletPartition = null;
        lodLevels = List.of();
        this.indices = newIndices == null ? null : MemorySegment.ofArray(newIndices.clone());
    }

    /** Additional detail levels in decreasing resolution, sharing this mesh's vertex streams. */
    public List<LodLevel> lodLevels() {
        if (!lodLevels.isEmpty() && lodSourceFingerprint != lodFingerprint()) lodLevels = List.of();
        return lodLevels;
    }

    public void setLodLevels(List<LodLevel> levels) {
        var checked = List.copyOf(levels);
        double previousError = 0;
        for (var level : checked) {
            if (topology != Topology.TRIANGLES || indices == null || level.error() < previousError)
                throw new IllegalArgumentException("LOD levels require indexed triangles and nondecreasing error");
            if (level.draws().size() != Math.max(1, submeshes.size()))
                throw new IllegalArgumentException("LOD draw count differs from base");
            for (int i = 0; i < level.draws().size(); i++) {
                Object material = submeshes.isEmpty() ? null : submeshes.get(i).materialId();
                if (!java.util.Objects.equals(material, level.draws().get(i).range().materialId()))
                    throw new IllegalArgumentException("LOD material differs from base draw " + i);
            }
            for (int i = 0; i < level.indexCount(); i++) {
                if (level.index(i) < 0 || level.index(i) >= vertexCount)
                    throw new IllegalArgumentException("LOD index outside the shared vertex buffer");
            }
            previousError = level.error();
        }
        if (!checked.isEmpty()) lodSourceFingerprint = lodFingerprint();
        lodLevels = checked;
    }

    // Both indices and attributes have public mutable views. Check their contents on access.
    private long lodFingerprint() {
        var crc = new java.util.zip.CRC32C();
        var words = java.nio.ByteBuffer.allocate(4096).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (long i = 0; i < indices.byteSize() / Integer.BYTES; i++)
            appendWord(crc, words, indices.getAtIndex(JAVA_INT, i));
        for (var semantic : List.of(AttributeSemantic.POSITION, AttributeSemantic.NORMAL,
                                    AttributeSemantic.UV, AttributeSemantic.COLOR)) {
            var view = attributeOrNull(new AttributeKey(semantic, 0));
            if (view == null) continue;
            for (int v = 0; v < vertexCount; v++)
                for (int k = 0; k < view.format().components(); k++)
                    appendWord(crc, words, Float.floatToRawIntBits(view.getFloat(v, k)));
        }
        crc.update(words.array(), 0, words.position());
        return crc.getValue();
    }

    private static void appendWord(java.util.zip.CRC32C crc, java.nio.ByteBuffer words, int value) {
        if (!words.hasRemaining()) {
            crc.update(words.array(), 0, words.position());
            words.clear();
        }
        words.putInt(value);
    }

    /** Cluster indexed draws and retain the exact partition for later packing. */
    public void clusterMeshlets(int maxVertices, int maxTriangles) {
        if (topology != Topology.TRIANGLES || indices == null) {
            throw new IllegalStateException("Meshlet clustering requires indexed triangles");
        }
        var partition = MeshletClusters.partition(this, indicesOrNull(), maxVertices, maxTriangles);
        indices = MemorySegment.ofArray(partition.indices());
        meshletPartition = partition;
    }

    /** Reorder compatible stored clusters as units, retaining their bounds and local topology. */
    public void orderMeshlets(int maxVertices, int maxTriangles) {
        var partition = meshletPartitionOrNull();
        if (partition == null || !partition.fits(maxVertices, maxTriangles)) {
            clusterMeshlets(maxVertices, maxTriangles);
        }
        meshletPartition = MeshletClusters.mortonOrder(this, meshletPartition);
        indices = MemorySegment.ofArray(meshletPartition.indices());
    }

    /** Attach matching decoded meshlets. Partial or differently ordered streams remain available to the decoder. */
    public boolean restoreMeshlets(List<org.dynamisengine.meshforge.pack.buffer.Meshlet> meshlets) {
        var candidate = MeshletPartition.fromExisting(this, meshlets);
        if (candidate == null) return false;
        meshletPartition = candidate;
        return true;
    }

    public MeshletPartition meshletPartitionOrNull() {
        if (meshletPartition != null && !meshletPartition.matchesGeometry(this)) meshletPartition = null;
        return meshletPartition;
    }

    /**
     * Returns submeshes.
     * @return resulting value
     */
    public List<Submesh> submeshes() {
        return submeshesView;
    }

    /**
     * Replaces submesh partitions with the provided list.
     *
     * @param newSubmeshes new submesh ranges
     */
    public void setSubmeshes(List<Submesh> newSubmeshes) {
        if (newSubmeshes == null) {
            throw new NullPointerException("newSubmeshes");
        }
        if (newSubmeshes.size() > MAX_SUBMESH_COUNT) {
            throw new IllegalArgumentException(
                "submeshCount exceeds limit: " + newSubmeshes.size() + " > " + MAX_SUBMESH_COUNT);
        }
        meshletPartition = null;
        lodLevels = List.of();
        submeshes.clear();
        submeshes.addAll(newSubmeshes);
    }

    /**
     * Returns boundsOrNull.
     * @return resulting value
     */
    public Boundsf boundsOrNull() {
        return bounds;
    }

    /**
     * Sets optional cached bounds.
     *
     * @param newBounds bounds payload, or {@code null}
     */
    public void setBounds(Boundsf newBounds) {
        this.bounds = newBounds;
    }

    /**
     * Returns morphTargets.
     * @return resulting value
     */
    public List<MorphTarget> morphTargets() {
        return morphTargetsView;
    }

    /**
     * Replaces morph targets after validating delta lengths against {@code vertexCount}.
     *
     * @param newMorphTargets replacement morph target list
     */
    public void setMorphTargets(List<MorphTarget> newMorphTargets) {
        if (newMorphTargets == null) {
            throw new NullPointerException("newMorphTargets");
        }
        morphTargets.clear();
        for (MorphTarget target : newMorphTargets) {
            if (target == null) {
                throw new NullPointerException("morphTarget");
            }
            validateMorphTarget(target);
            morphTargets.add(target);
        }
    }

    /**
     * Adds addMorphTarget.
     * @param target parameter value
     */
    public void addMorphTarget(MorphTarget target) {
        if (target == null) {
            throw new NullPointerException("target");
        }
        validateMorphTarget(target);
        morphTargets.add(target);
    }

    /**
     * Checks whether this instance has has.
     * @param semantic parameter value
     * @param setIndex parameter value
     * @return resulting value
     */
    public boolean has(AttributeSemantic semantic, int setIndex) {
        return attributes.containsKey(new AttributeKey(semantic, setIndex));
    }

    /**
     * Checks whether this instance has the given attribute key.
     *
     * @param key attribute key
     * @return {@code true} when present
     */
    public boolean has(AttributeKey key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        return attributes.containsKey(key);
    }

    /**
     * Returns a mutable view for the requested schema attribute.
     *
     * @param semantic attribute semantic
     * @param setIndex attribute set index
     * @return mutable attribute view
     * @throws NoSuchElementException if the attribute is absent
     */
    public VertexAttributeView attribute(AttributeSemantic semantic, int setIndex) {
        AttributeKey key = new AttributeKey(semantic, setIndex);
        AttributeStorage storage = attributes.get(key);
        if (storage == null) {
            throw new NoSuchElementException("Missing attribute: " + key);
        }
        return storage;
    }

    /**
     * Returns a mutable view for the requested schema attribute key.
     *
     * @param key attribute key
     * @return mutable attribute view
     * @throws NoSuchElementException if the attribute is absent
     */
    public VertexAttributeView attribute(AttributeKey key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        AttributeStorage storage = attributes.get(key);
        if (storage == null) {
            throw new NoSuchElementException("Missing attribute: " + key);
        }
        return storage;
    }

    /**
     * Returns a mutable view for the requested schema attribute key or {@code null} when absent.
     *
     * @param key attribute key
     * @return mutable attribute view or {@code null}
     */
    public VertexAttributeView attributeOrNull(AttributeKey key) {
        if (key == null) {
            throw new NullPointerException("key");
        }
        AttributeStorage storage = attributes.get(key);
        return storage;
    }

    /**
     * Adds addAttribute.
     * @param semantic parameter value
     * @param setIndex parameter value
     * @param format parameter value
     * @return resulting value
     */
    public VertexAttributeView addAttribute(AttributeSemantic semantic, int setIndex, VertexFormat format) {
        AttributeKey key = new AttributeKey(semantic, setIndex);
        if (attributes.containsKey(key)) {
            throw new IllegalStateException("Attribute already exists: " + key);
        }
        AttributeStorage storage = AttributeStorage.allocate(key, format, vertexCount);
        attributes.put(key, storage);
        schema = appendSchemaEntry(schema, key, format);
        return storage;
    }

    /**
     * Returns attributeFormats.
     * @return resulting value
     */
    public Map<AttributeKey, VertexFormat> attributeFormats() {
        Map<AttributeKey, VertexFormat> result = new LinkedHashMap<>();
        for (Map.Entry<AttributeKey, AttributeStorage> entry : attributes.entrySet()) {
            result.put(entry.getKey(), entry.getValue().format);
        }
        return Collections.unmodifiableMap(result);
    }

    private static VertexSchema appendSchemaEntry(VertexSchema base, AttributeKey key, VertexFormat format) {
        VertexSchema.Builder builder = VertexSchema.builder();
        for (Map.Entry<AttributeKey, VertexFormat> entry : base.entries()) {
            AttributeKey existing = entry.getKey();
            builder.add(existing.semantic(), existing.setIndex(), entry.getValue());
        }
        builder.add(key.semantic(), key.setIndex(), format);
        return builder.build();
    }

    private void validateMorphTarget(MorphTarget target) {
        final int required;
        try {
            required = Math.multiplyExact(vertexCount, 3);
        } catch (ArithmeticException ex) {
            throw new IllegalArgumentException(
                "vertexCount is too large for morph target deltas: " + vertexCount, ex);
        }
        if (target.positionView().remaining() != required) {
            throw new IllegalArgumentException(
                "Morph target '" + target.name() + "' POSITION delta length must be " + required);
        }
        var normals = target.normalView();
        if (normals != null && normals.remaining() != required) {
            throw new IllegalArgumentException(
                "Morph target '" + target.name() + "' NORMAL delta length must be " + required);
        }
        var tangents = target.tangentView();
        if (tangents != null && tangents.remaining() != required) {
            throw new IllegalArgumentException(
                "Morph target '" + target.name() + "' TANGENT delta length must be " + required);
        }
    }
}
