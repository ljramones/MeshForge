package org.dynamisengine.meshforge.pack.packer;

import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import java.util.List;
import org.dynamisengine.meshforge.core.mesh.LodLevel;
import org.dynamisengine.meshforge.pack.buffer.PackedLodLevel;
import java.nio.ByteBuffer;
import org.dynamisengine.meshforge.pack.buffer.MeshletBufferView;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;

/**
 * Independent snapshot of the geometry and layout at plan creation.
 * This removes repeated per-call attribute/layout/index/submesh resolution.
 */
public final class RuntimePackPlan {
    final MeshletBufferView meshlets;
    final List<LodLevel> levels;
    final int alignment;
    final VertexAttributeView uvView;
    final VertexAttributeView jointsView;
    final int descriptorStride;
    final VertexLayout layout;
    final int vertexCount;
    final int stride;
    final float[] positionData;
    final int posOff;
    final float[] normalData;
    final boolean hasNormal;
    final int normalOff;
    final VertexFormat normalFormat;
    final float[] tangentData;
    final VertexLayout.Entry tangentEntry;
    final float[] uvData;
    final VertexLayout.Entry uvEntry;
    final float[] colorData;
    final VertexLayout.Entry colorEntry;
    final int[] jointsData;
    final VertexLayout.Entry jointsEntry;
    final float[] weightsData;
    final VertexLayout.Entry weightsEntry;
    final int[] indices;
    final PackSpec.IndexPolicy indexPolicy;
    final List<Submesh> submeshes;
    private final boolean snapshot;
    private volatile Extras cachedExtras;

    record Extras(List<PackedLodLevel> lods, ByteBuffer descriptors) {}

    RuntimePackPlan(
        VertexLayout layout,
        int vertexCount,
        int stride,
        float[] positionData,
        int posOff,
        float[] normalData,
        boolean hasNormal,
        int normalOff,
        VertexFormat normalFormat,
        float[] tangentData,
        VertexLayout.Entry tangentEntry,
        float[] uvData,
        VertexAttributeView uvView,
        VertexLayout.Entry uvEntry,
        float[] colorData,
        VertexLayout.Entry colorEntry,
        int[] jointsData,
        VertexAttributeView jointsView,
        VertexLayout.Entry jointsEntry,
        float[] weightsData,
        VertexLayout.Entry weightsEntry,
        int[] indices,
        PackSpec.IndexPolicy indexPolicy,
        List<Submesh> submeshes,
        List<LodLevel> levels,
        MeshletBufferView meshlets,
        int alignment,
        boolean snapshot
    ) {
        this.meshlets = meshlets;
        this.alignment = alignment;
        this.snapshot = snapshot;
        this.levels = List.copyOf(levels);
        this.descriptorStride = meshlets == null ? 0 : MeshletBuffers.descriptorStrideBytes(alignment);
        this.layout = layout;
        this.vertexCount = vertexCount;
        this.stride = stride;
        this.positionData = snapshot && positionData != null ? positionData.clone() : positionData;
        this.posOff = posOff;
        this.normalData = snapshot && normalData != null ? normalData.clone() : normalData;
        this.hasNormal = hasNormal;
        this.normalOff = normalOff;
        this.normalFormat = normalFormat;
        this.tangentData = snapshot && tangentData != null ? tangentData.clone() : tangentData;
        this.tangentEntry = tangentEntry;
        this.uvData = snapshot && uvData != null ? uvData.clone() : uvData;
        this.uvView = uvView;
        this.uvEntry = uvEntry;
        this.colorData = snapshot && colorData != null ? colorData.clone() : colorData;
        this.colorEntry = colorEntry;
        this.jointsView = !snapshot && jointsData == null ? jointsView : null;
        if (jointsEntry == null || this.jointsView != null) {
            this.jointsData = null;
        } else if (jointsData != null) {
            this.jointsData = snapshot ? jointsData.clone() : jointsData;
        } else {
            this.jointsData = new int[Math.multiplyExact(vertexCount, 4)];
            for (int i = 0; i < vertexCount; i++) {
                for (int c = 0; c < 4; c++) this.jointsData[4 * i + c] = jointsView.getInt(i, c);
            }
        }
        this.jointsEntry = jointsEntry;
        this.weightsData = snapshot && weightsData != null ? weightsData.clone() : weightsData;
        this.weightsEntry = weightsEntry;
        this.indices = snapshot && indices != null ? indices.clone() : indices;
        this.indexPolicy = indexPolicy;
        this.submeshes = List.copyOf(submeshes);

    }

    /** Number of bytes for vertices, base indices, LOD indices and meshlet descriptors. */
    public long packedByteSize() {
        long size = Math.multiplyExact(vertexCount, stride);
        if (indices != null) size += IndexPacker.byteSize(indices.length, IndexPacker.type(indices, indexPolicy));
        for (var level : levels) size += IndexPacker.byteSize(level.indexCount(), IndexPacker.type(level, indexPolicy));
        if (meshlets != null) size += Math.multiplyExact(meshlets.meshletCount(), descriptorStride);
        return size;
    }

    // Immutable snapshot plans retain their encoded auxiliary streams for repeated workspace packs.
    Extras ownedExtras() {
        var existing = cachedExtras;
        if (existing != null) return existing;
        var lods = levels.stream().map(level -> IndexPacker.packLevel(level, indexPolicy)).toList();
        var descriptors = meshlets == null ? null : MeshletBuffers.packDescriptors(meshlets, alignment);
        var extras = new Extras(lods, descriptors);
        if (snapshot) cachedExtras = extras;
        return extras;
    }

    /**
     * Returns the packed vertex layout for this plan.
     *
     * @return vertex layout
     */
    public VertexLayout layout() {
        return layout;
    }

    /**
     * Returns vertex count for this plan.
     *
     * @return vertex count
     */
    public int vertexCount() {
        return vertexCount;
    }
}
