package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/**
 * Reorders triangle indices in deterministic meshlet-cluster order.
 * <p>
 * v1 implementation uses a pure CPU greedy clustering pass and writes only
 * reordered triangle indices back to the mesh.
 */
public final class ClusterizeMeshletsOp implements MeshOp {
    private final int maxVertices;
    private final int maxTriangles;

    /**
     * Creates a new {@code ClusterizeMeshletsOp} instance.
     * @param maxVertices parameter value
     * @param maxTriangles parameter value
     */
    public ClusterizeMeshletsOp(int maxVertices, int maxTriangles) {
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
            throw new UnsupportedOperationException("ClusterizeMeshletsOp requires TRIANGLES topology");
        }
        int[] indices = mesh.indicesOrNull();
        if (indices == null || indices.length == 0) {
            return mesh;
        }
        if ((indices.length % 3) != 0) {
            throw new IllegalStateException("Triangle index buffer length must be divisible by 3");
        }
        mesh.setIndices(SubmeshRanges.reorder(indices, mesh.submeshes(),
            slice -> MeshletClusters.reorderIndicesByMeshlets(slice, maxVertices, maxTriangles)));
        return mesh;
    }
}
