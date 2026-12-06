package org.dynamisengine.meshforge.ops.pipeline;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.core.topology.Topology;

/**
 * Public class ValidateOp.
 */
public final class ValidateOp implements MeshOp {
    private static final float TANGENT_DOT_NORMAL_EPSILON = 1.0e-3f;
    private static final float HANDEDNESS_EPSILON = 1.0e-3f;

    private final boolean checkTangentOrthogonality;

    public ValidateOp() {
        this(true);
    }

    private ValidateOp(boolean checkTangentOrthogonality) {
        this.checkTangentOrthogonality = checkTangentOrthogonality;
    }

    /** Validates input to a pipeline that subsequently projects authored tangent directions. */
    public static ValidateOp beforeTangentRepair() {
        return new ValidateOp(false);
    }

    @Override
    public String identity() {
        return MeshOp.super.identity() + "(checkTangentOrthogonality=" + checkTangentOrthogonality + ")";
    }

    @Override
    /**
     * Executes apply.
     * @param mesh parameter value
     * @param context parameter value
     * @return resulting value
     */
    public MeshData apply(MeshData mesh, MeshContext context) {
        if (!mesh.has(AttributeSemantic.POSITION, 0)) {
            throw new IllegalStateException("Mesh is missing required POSITION[0] attribute");
        }

        int[] indices = mesh.indicesOrNull();
        int vertexCount = mesh.vertexCount();

        if (mesh.topology() == Topology.TRIANGLES && indices != null && (indices.length % 3) != 0) {
            throw new IllegalStateException("Triangle index buffer length must be divisible by 3");
        }

        if (indices != null) {
            for (int i = 0; i < indices.length; i++) {
                int idx = indices[i];
                if (idx < 0 || idx >= vertexCount) {
                    throw new IllegalStateException("Index out of range at " + i + ": " + idx);
                }
            }
        }

        SubmeshRanges.ordered(mesh.submeshes(), indices == null ? vertexCount : indices.length,
            mesh.topology() == Topology.TRIANGLES);
        validateFinite(mesh.attribute(AttributeSemantic.POSITION, 0));
        if (mesh.has(AttributeSemantic.NORMAL, 0)) validateFinite(mesh.attribute(AttributeSemantic.NORMAL, 0));
        validateTangents(mesh);

        return mesh;
    }

    private static void validateFinite(VertexAttributeView view) {
        for (int vertex = 0; vertex < view.vertexCount(); vertex++) {
            for (int c = 0; c < view.format().components(); c++) {
                if (!Float.isFinite(view.getFloat(vertex, c))) {
                    throw new IllegalStateException(view.key() + " contains a non-finite value at vertex " + vertex);
                }
            }
        }
    }

    /** Orthogonality criterion shared with realtime repair of generated frames. */
    public static boolean validTangentDot(float dot) {
        return Math.abs(dot) <= TANGENT_DOT_NORMAL_EPSILON;
    }

    private void validateTangents(MeshData mesh) {
        if (!mesh.has(AttributeSemantic.TANGENT, 0)) {
            return;
        }

        VertexAttributeView normal = mesh.has(AttributeSemantic.NORMAL, 0) ? mesh.attribute(AttributeSemantic.NORMAL, 0) : null;
        if (normal == null && checkTangentOrthogonality) return;
        VertexAttributeView tangent = mesh.attribute(AttributeSemantic.TANGENT, 0);

        if (normal != null && normal.format().components() < 3) {
            throw new IllegalStateException("NORMAL[0] must have at least 3 components");
        }
        if (tangent.format().components() < 4) {
            throw new IllegalStateException("TANGENT[0] must have at least 4 components (xyz + handedness)");
        }

        int[] indices = mesh.indicesOrNull();
        boolean[] referenced = indices == null ? null : new boolean[mesh.vertexCount()];
        if (indices != null) {
            for (int index : indices) referenced[index] = true;
        }
        for (int i = 0; i < mesh.vertexCount(); i++) {
            if (referenced != null && !referenced[i]) continue;
            float tx = tangent.getFloat(i, 0);
            float ty = tangent.getFloat(i, 1);
            float tz = tangent.getFloat(i, 2);
            float w = tangent.getFloat(i, 3);

            if (!Float.isFinite(tx) || !Float.isFinite(ty) || !Float.isFinite(tz) || !Float.isFinite(w)) {
                throw new IllegalStateException("TANGENT[0] contains non-finite values at vertex " + i);
            }

            if (checkTangentOrthogonality) {
                float dot = normal.getFloat(i, 0) * tx + normal.getFloat(i, 1) * ty + normal.getFloat(i, 2) * tz;
                if (!validTangentDot(dot)) {
                    throw new IllegalStateException("TANGENT[0] is not orthogonal to NORMAL[0] at vertex " + i + " (dot=" + dot + ")");
                }
            }

            if (Math.abs(Math.abs(w) - 1.0f) > HANDEDNESS_EPSILON) {
                throw new IllegalStateException("TANGENT[0] handedness must be +/-1 at vertex " + i + " (w=" + w + ")");
            }
        }
    }
}
