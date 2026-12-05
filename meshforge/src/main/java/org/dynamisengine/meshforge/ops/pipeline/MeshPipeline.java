package org.dynamisengine.meshforge.ops.pipeline;

import org.dynamisengine.meshforge.core.mesh.MeshData;

/**
 * Deterministic composition utility for executing {@link MeshOp} sequences.
 */
public final class MeshPipeline {
    private MeshPipeline() {
    }

    /** Runs the operations on an independent copy of the caller's geometry. */
    public static MeshData run(MeshData mesh, MeshOp... ops) {
        return run(mesh, new MeshContext(), ops);
    }

    /** Runs the operations on a copy and publishes their results in the supplied context. */
    public static MeshData run(MeshData mesh, MeshContext context, MeshOp... ops) {
        return runOwned(mesh.copy(), context, ops);
    }

    /** Transfers ownership of the mesh to the pipeline and returns the last operation's result. */
    public static MeshData runOwned(MeshData mesh, MeshOp... ops) {
        return runOwned(mesh, new MeshContext(), ops);
    }

    /** Transfers ownership of the mesh and records operation results in the supplied context. */
    public static MeshData runOwned(MeshData mesh, MeshContext context, MeshOp... ops) {
        java.util.Objects.requireNonNull(mesh, "mesh");
        java.util.Objects.requireNonNull(context, "context");
        MeshData current = mesh;
        if (ops != null) {
            for (MeshOp op : ops) {
                if (op != null) current = op.apply(current, context);
            }
        }
        return current;
    }
}
