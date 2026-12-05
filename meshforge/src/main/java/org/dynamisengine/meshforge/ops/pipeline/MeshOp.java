package org.dynamisengine.meshforge.ops.pipeline;

import org.dynamisengine.meshforge.core.mesh.MeshData;

/**
 * A processing step may modify its input or produce a new mesh. Always use the returned mesh.
 */
@FunctionalInterface
public interface MeshOp {
    /** Stable name and parameter values used to identify a pipeline for persistent caching.
     * Configurable operations must include every setting that affects their output. */
    default String identity() {
        return getClass().getName();
    }

    /**
     * Applies this operation to a mesh.
     *
     * @param mesh input mesh
     * @param context shared pipeline context
     * @return transformed mesh
     */
    MeshData apply(MeshData mesh, MeshContext context);
}
