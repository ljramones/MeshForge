package org.dynamisengine.meshforge.pack.packer;

import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import java.util.List;

/**
 * Precomputed runtime packing plan bound to one mesh + spec shape.
 * This removes repeated per-call attribute/layout/index/submesh resolution.
 */
public final class RuntimePackPlan {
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
    final VertexAttributeView jointsView;
    final VertexLayout.Entry jointsEntry;
    final float[] weightsData;
    final VertexLayout.Entry weightsEntry;
    final int[] indices;
    final PackSpec.IndexPolicy indexPolicy;
    final List<Submesh> submeshes;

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
        List<Submesh> submeshes
    ) {
        this.layout = layout;
        this.vertexCount = vertexCount;
        this.stride = stride;
        this.positionData = positionData;
        this.posOff = posOff;
        this.normalData = normalData;
        this.hasNormal = hasNormal;
        this.normalOff = normalOff;
        this.normalFormat = normalFormat;
        this.tangentData = tangentData;
        this.tangentEntry = tangentEntry;
        this.uvData = uvData;
        this.uvEntry = uvEntry;
        this.colorData = colorData;
        this.colorEntry = colorEntry;
        this.jointsData = jointsData;
        this.jointsView = jointsView;
        this.jointsEntry = jointsEntry;
        this.weightsData = weightsData;
        this.weightsEntry = weightsEntry;
        this.indices = indices;
        this.indexPolicy = indexPolicy;
        this.submeshes = submeshes;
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
