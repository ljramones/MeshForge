package org.dynamisengine.meshforge.pack.packer;

import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import java.util.List;

/**
 * Independent snapshot of the geometry and layout at plan creation.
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
        this.positionData = positionData == null ? null : positionData.clone();
        this.posOff = posOff;
        this.normalData = normalData == null ? null : normalData.clone();
        this.hasNormal = hasNormal;
        this.normalOff = normalOff;
        this.normalFormat = normalFormat;
        this.tangentData = tangentData == null ? null : tangentData.clone();
        this.tangentEntry = tangentEntry;
        this.uvData = uvData == null ? null : uvData.clone();
        this.uvEntry = uvEntry;
        this.colorData = colorData == null ? null : colorData.clone();
        this.colorEntry = colorEntry;
        if (jointsEntry == null) {
            this.jointsData = null;
        } else if (jointsData != null) {
            this.jointsData = jointsData.clone();
        } else {
            this.jointsData = new int[Math.multiplyExact(vertexCount, 4)];
            for (int i = 0; i < vertexCount; i++) {
                for (int c = 0; c < 4; c++) this.jointsData[4 * i + c] = jointsView.getInt(i, c);
            }
        }
        this.jointsEntry = jointsEntry;
        this.weightsData = weightsData == null ? null : weightsData.clone();
        this.weightsEntry = weightsEntry;
        this.indices = indices == null ? null : indices.clone();
        this.indexPolicy = indexPolicy;
        this.submeshes = List.copyOf(submeshes);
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
