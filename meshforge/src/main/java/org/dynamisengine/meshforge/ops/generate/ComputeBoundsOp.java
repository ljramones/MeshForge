package org.dynamisengine.meshforge.ops.generate;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.core.bounds.Boundsf;
import org.dynamisengine.meshforge.core.bounds.Spheref;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/**
 * Public class ComputeBoundsOp.
 */
public final class ComputeBoundsOp implements MeshOp {
    private static final DeformingBoundsOp DEFORMING =
        new DeformingBoundsOp(java.util.List.of(), java.util.List.of());

    /**
     * Creates a bounds-generation operation.
     */
    public ComputeBoundsOp() {
    }

    @Override
    /**
     * Executes apply.
     * @param mesh parameter value
     * @param context parameter value
     * @return resulting value
     */
    public MeshData apply(MeshData mesh, MeshContext context) {
        if (!mesh.morphTargets().isEmpty() || mesh.has(AttributeSemantic.WEIGHTS, 0))
            return DEFORMING.apply(mesh, context);
        VertexAttributeView position = require(mesh, AttributeSemantic.POSITION, 0);
        MemorySegment positions = requireFloat(position, "POSITION");
        int components = position.format().components();
        if (components < 3) {
            throw new IllegalStateException("POSITION[0] must have at least 3 components");
        }

        int vertexCount = mesh.vertexCount();
        if (vertexCount == 0) {
            mesh.setBounds(null);
            return mesh;
        }

        float minX = Float.POSITIVE_INFINITY;
        float minY = Float.POSITIVE_INFINITY;
        float minZ = Float.POSITIVE_INFINITY;
        float maxX = Float.NEGATIVE_INFINITY;
        float maxY = Float.NEGATIVE_INFINITY;
        float maxZ = Float.NEGATIVE_INFINITY;

        for (int i = 0; i < vertexCount; i++) {
            int p = i * components;
            float x = positions.getAtIndex(JAVA_FLOAT, p);
            float y = positions.getAtIndex(JAVA_FLOAT, p + 1);
            float z = positions.getAtIndex(JAVA_FLOAT, p + 2);
            if (x < minX) {
                minX = x;
            }
            if (y < minY) {
                minY = y;
            }
            if (z < minZ) {
                minZ = z;
            }
            if (x > maxX) {
                maxX = x;
            }
            if (y > maxY) {
                maxY = y;
            }
            if (z > maxZ) {
                maxZ = z;
            }
        }

        float centerX = (minX + maxX) * 0.5f;
        float centerY = (minY + maxY) * 0.5f;
        float centerZ = (minZ + maxZ) * 0.5f;

        float radiusSq = 0.0f;
        for (int i = 0; i < vertexCount; i++) {
            int p = i * components;
            float dx = positions.getAtIndex(JAVA_FLOAT, p) - centerX;
            float dy = positions.getAtIndex(JAVA_FLOAT, p + 1) - centerY;
            float dz = positions.getAtIndex(JAVA_FLOAT, p + 2) - centerZ;
            float distSq = dx * dx + dy * dy + dz * dz;
            if (distSq > radiusSq) {
                radiusSq = distSq;
            }
        }

        Boundsf bounds = new Boundsf(
            new Aabbf(minX, minY, minZ, maxX, maxY, maxZ),
            new Spheref(centerX, centerY, centerZ, (float) Math.sqrt(radiusSq))
        );
        mesh.setBounds(bounds);
        return mesh;
    }

    private static VertexAttributeView require(MeshData mesh, AttributeSemantic semantic, int setIndex) {
        if (!mesh.has(semantic, setIndex)) {
            throw new IllegalStateException("Missing required attribute: " + semantic + "[" + setIndex + "]");
        }
        return mesh.attribute(semantic, setIndex);
    }

    private static MemorySegment requireFloat(VertexAttributeView view, String label) {
        var values = view.segment();
        if (view.format().kind() != org.dynamisengine.meshforge.core.attr.VertexFormat.ScalarKind.FLOAT) {
            throw new IllegalStateException(label + " must be float-backed");
        }
        return values;
    }
}
