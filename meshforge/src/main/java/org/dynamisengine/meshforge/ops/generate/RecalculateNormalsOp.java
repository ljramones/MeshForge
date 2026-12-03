package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import java.util.ArrayList;
import java.util.HashMap;

/** Area-weighted face normals, shared across exact position matches within the angle threshold. */
public final class RecalculateNormalsOp implements MeshOp {
    private final double cosine;

    public RecalculateNormalsOp(float angleThresholdDeg) {
        cosine = Math.cos(Math.toRadians(Math.clamp(angleThresholdDeg, 0, 180)));
    }

    private record Position(float x, float y, float z) {}

    private static final class Group {
        final int id;
        final double nx, ny, nz;
        final Group next;
        double x, y, z;

        Group(int id, double nx, double ny, double nz, Group next) {
            this.id = id;
            this.nx = nx;
            this.ny = ny;
            this.nz = nz;
            this.next = next;
        }
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        var points = new Position[mesh.vertexCount()];
        for (int i = 0; i < points.length; i++) {
            // Canonicalize signed zero so geometrically identical positions share a key.
            points[i] = new Position(0f + position.getFloat(i, 0), 0f + position.getFloat(i, 1),
                0f + position.getFloat(i, 2));
        }
        var byPosition = new HashMap<Position, Group>();
        var groups = new ArrayList<Group>();
        int[] indices = mesh.indicesOrNull();
        int[] corners = new int[indices == null ? mesh.vertexCount() : indices.length];
        for (int i = 0; i + 2 < corners.length; i += 3) {
            Position a = points[indices == null ? i : indices[i]];
            Position b = points[indices == null ? i + 1 : indices[i + 1]];
            Position c = points[indices == null ? i + 2 : indices[i + 2]];
            double ux = (double) b.x - a.x, uy = (double) b.y - a.y, uz = (double) b.z - a.z;
            double vx = (double) c.x - a.x, vy = (double) c.y - a.y, vz = (double) c.z - a.z;
            double x = uy * vz - uz * vy, y = uz * vx - ux * vz, z = ux * vy - uy * vx;
            double length = Math.sqrt(x * x + y * y + z * z);
            if (length == 0) continue;
            double nx = x / length, ny = y / length, nz = z / length;
            for (int k = i; k < i + 3; k++) {
                Position point = points[indices == null ? k : indices[k]];
                Group head = byPosition.get(point);
                Group group = head;
                while (group != null && group.nx * nx + group.ny * ny + group.nz * nz < cosine - 1e-12) {
                    group = group.next;
                }
                if (group == null) {
                    group = new Group(groups.size() + 1, nx, ny, nz, head);
                    groups.add(group);
                    byPosition.put(point, group);
                }
                group.x += x;
                group.y += y;
                group.z += z;
                corners[k] = group.id;
            }
        }
        for (Group group : groups) {
            double length = Math.sqrt(group.x * group.x + group.y * group.y + group.z * group.z);
            if (length > 0) {
                group.x /= length;
                group.y /= length;
                group.z /= length;
            } else {
                group.y = 1;
            }
        }
        MeshData result = CornerGroups.split(mesh, corners);
        var normals = result.has(AttributeSemantic.NORMAL, 0) ? result.attribute(AttributeSemantic.NORMAL, 0)
            : result.addAttribute(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3);
        if (normals.format().components() < 3 || normals.rawFloatArrayOrNull() == null) {
            throw new IllegalStateException("NORMAL[0] requires at least three float components");
        }
        for (int i = 0; i < result.vertexCount(); i++) normals.set3f(i, 0, 1, 0);
        int[] outputIndices = result.indicesOrNull();
        for (int k = 0; k < corners.length; k++) {
            if (corners[k] == 0) continue;
            Group group = groups.get(corners[k] - 1);
            normals.set3f(outputIndices == null ? k : outputIndices[k], (float) group.x, (float) group.y, (float) group.z);
        }
        return result;
    }
}
