package org.dynamisengine.meshforge.runtime;

import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;


/**
 * Exposes packed MeshForge geometry and its backend-neutral upload metadata.
 */
public final class MeshForgeGpuBridge {
    private MeshForgeGpuBridge() {
    }

    /**
     * Describes buffer sizes, bindings and draw ranges for inspection or budgeting.
     * The optional DynamisGPU connector accepts the payload itself for device uploads.
     *
     * @param payload runtime geometry payload
     * @return upload plan
     */
    public static GpuGeometryUploadPlan buildUploadPlan(PackedMeshView payload) {
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        GpuGeometryUploadPlan.VertexBinding vertex = new GpuGeometryUploadPlan.VertexBinding(
            payload.layout(),
            payload.vertexCount(),
            payload.layout().strideBytes(),
            payload.vertexBuffer().remaining()
        );

        GpuGeometryUploadPlan.IndexBinding index = null;
        if (payload.indexType() != null) {
            index = new GpuGeometryUploadPlan.IndexBinding(
                payload.indexType(),
                payload.indexCount(),
                payload.indexBytes().remaining()
            );
        }

        return new GpuGeometryUploadPlan(vertex, index, payload.submeshes());
    }

}
