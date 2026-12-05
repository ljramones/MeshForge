package org.dynamisengine.meshforge.api;

import java.util.Objects;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.pack.packer.RuntimeMeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimePackWorkspace;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

/** Reusable operation selection for realtime-fast meshes with the representative mesh's attributes. */
public final class RealtimeFastPlan {
    private final MeshOp[] ops;
    private final PackSpec spec;

    public RealtimeFastPlan(MeshData representative, PackSpec spec) {
        this.spec = Objects.requireNonNull(spec, "spec");
        this.ops = Pipelines.realtimeFastOps(representative);
    }

    /** Takes ownership of the input and writes the packed result into the reusable workspace. */
    public void executeOwnedInto(MeshData mesh, RuntimePackWorkspace workspace) {
        RuntimeMeshPacker.packInto(MeshPipeline.runOwned(mesh, ops), spec, workspace);
    }
}
