package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.pipeline.ValidateOp;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.NORMAL;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.TANGENT;

/** Repairs invalid generated directions on referenced vertices after MikkTSpace has split the corners. */
public final class RepairGeneratedTangentsOp implements MeshOp {
    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        var normals = mesh.attribute(NORMAL, 0);
        var generated = mesh.attribute(TANGENT, 0);
        if (generated.format() != VertexFormat.F32x4) throw new IllegalStateException("Generated TANGENT[0] must be F32x4");
        float[] tangent = generated.rawFloatArrayOrNull();
        int[] indices = mesh.indicesOrNull();
        int corners = indices == null ? mesh.vertexCount() : indices.length;
        for (int c = 0; c < corners; c++) {
            int vertex = indices == null ? c : indices[c];
            int offset = vertex * 4;
            float nx = normals.getFloat(vertex, 0), ny = normals.getFloat(vertex, 1), nz = normals.getFloat(vertex, 2);
            float tx = tangent[offset], ty = tangent[offset+1], tz = tangent[offset+2];
            if (!ValidateOp.validTangentDot(nx*tx + ny*ty + nz*tz)) {
                TangentFrame.write(tangent, offset, nx, ny, nz, tx, ty, tz);
            }
        }
        return mesh;
    }
}
