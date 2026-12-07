package org.dynamisengine.meshforge.ops.weld;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.optimize.CompactVerticesOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.parallel.MeshRegions;

/** Welds bit-identical attribute and morph rows in first-reference order. */
public final class ExactWeldOp implements MeshOp {
    /** Dense IDs of referenced vertices, with -1 for unused vertices. */
    public record Remap(int[] oldToNew, int uniqueVertices) {}

    public static Remap generateRemap(MeshData mesh) {
        return VertexIdentity.remap(mesh, false, null);
    }

    /** Secondary position-only indices into the original vertex buffer, in original corner order. */
    public static int[] shadowIndices(MeshData mesh) {
        int[] source = mesh.indicesOrNull();
        int[] shadow = new int[source == null ? mesh.vertexCount() : source.length];
        VertexIdentity.remap(mesh, true, shadow);
        return shadow;
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        Remap remap = VertexIdentity.remap(mesh, false, null, context.executor());
        int[] source = mesh.indicesOrNull();
        int[] indices = new int[source == null ? mesh.vertexCount() : source.length];
        var regions = MeshRegions.faces(mesh);
        MeshRegions.run(context.executor(), regions.count(), r -> {
            int end = r + 1 == regions.count() ? indices.length : 3 * regions.end(r);
            for (int i = 3 * regions.start(r); i < end; i++) {
                indices[i] = remap.oldToNew[source == null ? i : source[i]];
            }
        });
        context.put("weld.vertexRemap", remap.oldToNew);
        MeshData welded = CompactVerticesOp.reorderAndCompact(mesh, indices, remap.oldToNew, remap.uniqueVertices);
        welded.setBounds(null); // An unused source vertex may have defined an extremum.
        return welded;
    }
}
