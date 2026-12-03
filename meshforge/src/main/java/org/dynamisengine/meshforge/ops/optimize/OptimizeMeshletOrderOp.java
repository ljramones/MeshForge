package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/**
 * Reorders triangle index ranges by meshlet Morton order to improve spatial locality.
 */
public final class OptimizeMeshletOrderOp implements MeshOp {
    private final int maxVertices;
    private final int maxTriangles;

    /**
     * Creates a new {@code OptimizeMeshletOrderOp} instance.
     * @param maxVertices parameter value
     * @param maxTriangles parameter value
     */
    public OptimizeMeshletOrderOp(int maxVertices, int maxTriangles) {
        if (maxVertices < 3 || maxVertices > 256) {
            throw new IllegalArgumentException("maxVertices must be in [3, 256]");
        }
        if (maxTriangles < 1 || maxTriangles > 256) {
            throw new IllegalArgumentException("maxTriangles must be in [1, 256]");
        }
        this.maxVertices = maxVertices;
        this.maxTriangles = maxTriangles;
    }

    @Override
    /**
     * Executes apply.
     * @param mesh parameter value
     * @param context parameter value
     * @return resulting value
     */
    public MeshData apply(MeshData mesh, MeshContext context) {
        if (mesh.topology() != Topology.TRIANGLES) {
            throw new UnsupportedOperationException("OptimizeMeshletOrderOp requires TRIANGLES topology");
        }
        int[] indices = mesh.indicesOrNull();
        if (indices == null || indices.length == 0) {
            return mesh;
        }
        if ((indices.length % 3) != 0) {
            throw new IllegalStateException("Triangle index buffer length must be divisible by 3");
        }
        mesh.setIndices(SubmeshRanges.reorder(indices, mesh.submeshes(),
            slice -> MeshletClusters.reorderIndicesByMeshletMorton(mesh, slice, maxVertices, maxTriangles)));
        return mesh;
    }
}
