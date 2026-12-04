package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** Projects authored tangent directions onto the normal plane while preserving handedness. */
public final class RepairTangentsOp implements MeshOp {
    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        if (mesh.attribute(TANGENT, 0).rawFloatArrayOrNull() == null) mesh = withFloatTangents(mesh);
        var normal = mesh.attribute(NORMAL, 0);
        var tangent = mesh.attribute(TANGENT, 0);
        float[] direction = new float[3];
        boolean useUvs = mesh.topology() == Topology.TRIANGLES && mesh.has(UV, 0)
            && mesh.attribute(UV, 0).format().components() >= 2;
        boolean[] needsUv = null;
        for (int i = 0; i < mesh.vertexCount(); i++) {
            double nx = normal.getFloat(i, 0), ny = normal.getFloat(i, 1), nz = normal.getFloat(i, 2);
            double x = tangent.getFloat(i, 0), y = tangent.getFloat(i, 1), z = tangent.getFloat(i, 2);
            if (!TangentFrame.project(direction, 0, nx, ny, nz, x, y, z)) {
                TangentFrame.perpendicular(direction, 0, nx, ny, nz);
                if (useUvs) {
                    if (needsUv == null) needsUv = new boolean[mesh.vertexCount()];
                    needsUv[i] = true;
                }
            }
            tangent.set3f(i, direction[0], direction[1], direction[2]);
        }
        if (needsUv != null) recoverFromUvs(mesh, normal, tangent, needsUv, direction);
        return mesh;
    }

    // An integer authoring channel cannot store the fractional result of projection.
    private static MeshData withFloatTangents(MeshData source) {
        var tangentKey = source.attribute(TANGENT, 0).key();
        var schema = VertexSchema.builder();
        for (var entry : source.schema().entries()) {
            var key = entry.getKey();
            schema.add(key.semantic(), key.setIndex(), key.equals(tangentKey) ? VertexFormat.F32x4 : entry.getValue());
        }
        var copy = new MeshData(source.topology(), schema.build(), source.vertexCount(), source.indicesOrNull(),
            source.submeshes(), source.morphTargets());
        for (var entry : source.schema().entries()) {
            var from = source.attribute(entry.getKey());
            var to = copy.attribute(entry.getKey());
            if (from.rawFloatArrayOrNull() != null) {
                float[] data = from.rawFloatArrayOrNull();
                System.arraycopy(data, 0, to.rawFloatArrayOrNull(), 0, data.length);
            } else {
                for (int v = 0; v < source.vertexCount(); v++) {
                    for (int c = 0; c < from.format().components(); c++) {
                        if (entry.getKey().equals(tangentKey)) to.setFloat(v, c, from.getFloat(v, c));
                        else to.setInt(v, c, from.getInt(v, c));
                    }
                }
            }
        }
        copy.setBounds(source.boundsOrNull());
        var partition = source.meshletPartitionOrNull();
        if (partition != null) copy.restoreMeshlets(partition.meshlets());
        return copy;
    }

    // Use the first incident triangle with a usable dP/du. UV-degenerate and isolated
    // vertices keep the perpendicular selected above.
    private static void recoverFromUvs(MeshData mesh, VertexAttributeView normal, VertexAttributeView tangent,
                                       boolean[] needsUv, float[] direction) {
        var pos = mesh.attribute(POSITION, 0);
        var uv = mesh.attribute(UV, 0);
        int[] indices = mesh.indicesOrNull();
        int count = indices == null ? mesh.vertexCount() : indices.length;
        for (int k = 0; k + 2 < count; k += 3) {
            int a = indices == null ? k : indices[k];
            int b = indices == null ? k + 1 : indices[k + 1];
            int c = indices == null ? k + 2 : indices[k + 2];
            if (!needsUv[a] && !needsUv[b] && !needsUv[c]) continue;
            double u = uv.getFloat(a, 0), v = uv.getFloat(a, 1);
            double t1 = uv.getFloat(b, 1) - v, t2 = uv.getFloat(c, 1) - v;
            double det = (uv.getFloat(b, 0) - u) * t2 - (uv.getFloat(c, 0) - u) * t1;
            if (Math.abs(det) < 1e-20) continue;
            double x = derivative(pos, a, b, c, 0, t1, t2) / det;
            double y = derivative(pos, a, b, c, 1, t1, t2) / det;
            double z = derivative(pos, a, b, c, 2, t1, t2) / det;
            for (int corner = k; corner < k + 3; corner++) {
                int i = indices == null ? corner : indices[corner];
                if (needsUv[i] && TangentFrame.project(direction, 0, normal.getFloat(i, 0),
                        normal.getFloat(i, 1), normal.getFloat(i, 2), x, y, z)) {
                    tangent.set3f(i, direction[0], direction[1], direction[2]);
                    needsUv[i] = false;
                }
            }
        }
    }

    private static double derivative(VertexAttributeView pos, int a, int b, int c, int axis, double t1, double t2) {
        double start = pos.getFloat(a, axis);
        return t2 * (pos.getFloat(b, axis) - start) - t1 * (pos.getFloat(c, axis) - start);
    }
}
