package org.dynamisengine.meshforge.ops.weld;

import static java.lang.foreign.ValueLayout.JAVA_INT;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.optimize.CompactVerticesOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/** Welds bit-identical attribute and morph rows in first-reference order. */
public final class ExactWeldOp implements MeshOp {
    /** Dense IDs of referenced vertices, with -1 for unused vertices. */
    public record Remap(int[] oldToNew, int uniqueVertices) {}

    public static Remap generateRemap(MeshData mesh) {
        return VertexIdentity.remap(mesh, false, null);
    }

    /** Secondary position-only indices into the original vertex buffer, in original corner order. */
    public static int[] shadowIndices(MeshData mesh) {
        var source = mesh.indexSegmentOrNull();
        int[] shadow = new int[source == null ? mesh.vertexCount() : Math.toIntExact(source.byteSize() / Integer.BYTES)];
        VertexIdentity.remap(mesh, true, shadow);
        return shadow;
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        Remap remap = generateRemap(mesh);
        var source = mesh.indexSegmentOrNull();
        int[] indices = new int[source == null ? mesh.vertexCount() : Math.toIntExact(source.byteSize() / Integer.BYTES)];
        for (int i = 0; i < indices.length; i++) {
            indices[i] = remap.oldToNew[source == null ? i : source.getAtIndex(JAVA_INT, i)];
        }
        context.put("weld.vertexRemap", remap.oldToNew);
        MeshData welded = CompactVerticesOp.reorderAndCompact(mesh, indices, remap.oldToNew, remap.uniqueVertices);
        welded.setBounds(null); // An unused source vertex may have defined an extremum.
        return welded;
    }
}
