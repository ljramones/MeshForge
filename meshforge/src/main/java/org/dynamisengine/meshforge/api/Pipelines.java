package org.dynamisengine.meshforge.api;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.generate.RepairTangentsOp;
import org.dynamisengine.meshforge.ops.generate.RepairGeneratedTangentsOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.ops.pipeline.ValidateOp;
import org.dynamisengine.meshforge.ops.weld.WeldVerticesOp;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** Realtime preparation presets. Each preset returns independently editable geometry. */
public final class Pipelines {
    /** Revision of the preparation and packing algorithms used in cooked asset stamps. */
    public static final int BAKE_VERSION = 16;

    private Pipelines() {}

    enum Condition {
        ALWAYS, MISSING_NORMAL, AUTHORED_TANGENT, UV_WITHOUT_TANGENT, SKINNED;

        boolean matches(MeshData mesh) {
            return switch (this) {
                case ALWAYS -> true;
                case SKINNED -> mesh.has(WEIGHTS, 0) || mesh.has(JOINTS, 0);
                case MISSING_NORMAL -> !mesh.has(NORMAL, 0);
                case AUTHORED_TANGENT -> mesh.has(TANGENT, 0);
                case UV_WITHOUT_TANGENT -> !mesh.has(TANGENT, 0) && mesh.has(UV, 0);
            };
        }
    }

    record Step(Condition when, MeshOp op) {
        Step(MeshOp op) {
            this(Condition.ALWAYS, op);
        }

        String identity() {
            return when.name() + ":" + op.identity();
        }
    }

    static final Step VALIDATE = new Step(ValidateOp.beforeTangentRepair());
    static final Step DEGENERATES = new Step(Ops.removeDegenerates());
    static final Step SMOOTH_NORMALS = new Step(Condition.MISSING_NORMAL, Ops.normals(180f));
    static final Step REPAIR = new Step(Condition.AUTHORED_TANGENT, new RepairTangentsOp());
    static final Step TANGENTS = new Step(Condition.UV_WITHOUT_TANGENT, Ops.mikkTangents());
    static final Step REPAIR_GENERATED = new Step(Condition.UV_WITHOUT_TANGENT, new RepairGeneratedTangentsOp());
    static final Step SKIN = new Step(Condition.SKINNED, Ops.skinWeightsU8());
    static final Step OVERDRAW = new Step(Ops.optimizeOverdraw(1.05f));
    static final Step BOUNDS = new Step(Ops.bounds());
    private static final List<Step> REALTIME = List.of(
        VALIDATE, SKIN, DEGENERATES, new Step(WeldVerticesOp.relativeToBounds(1e-6f)),
        new Step(Condition.MISSING_NORMAL, Ops.normals(60f)), REPAIR, TANGENTS, REPAIR_GENERATED,
        new Step(Ops.optimizeVertexCache()), OVERDRAW, BOUNDS);
    static final List<Step> FAST = List.of(VALIDATE, SKIN, DEGENERATES, SMOOTH_NORMALS, REPAIR, TANGENTS, REPAIR_GENERATED, BOUNDS);
    static final List<Step> TRUSTED = List.of(SKIN, SMOOTH_NORMALS, REPAIR, TANGENTS, REPAIR_GENERATED);

    /** Includes the ordered conditions and configured identities of the actual realtime operations. */
    public static String realtimeIdentity() {
        return REALTIME.stream().map(Step::identity).collect(Collectors.joining(";"));
    }

    /** Identity of the ordered operations in the ordinary fast preparation preset. */
    public static String realtimeFastIdentity() {
        return FAST.stream().map(Step::identity).collect(Collectors.joining(";"));
    }

    /** Import-time preparation, including weld and vertex-cache optimization. */
    public static MeshData realtime(MeshData mesh) {
        return MeshPipeline.run(mesh, realtimeOps(mesh));
    }

    /** Full preparation with optional detail levels. Trusted-asset shortcuts apply only to the fast preset. */
    public static MeshData realtime(MeshData mesh, RealtimeOptions options) {
        return MeshPipeline.run(mesh, select(mesh, options.withLods(REALTIME)));
    }

    /** Fast preparation for clean meshes. */
    public static MeshData realtimeFast(MeshData mesh) {
        return MeshPipeline.run(mesh, realtimeFastOps(mesh));
    }

    /** Fast preparation with explicit preprocessed-asset metadata. */
    public static MeshData realtimeFast(MeshData mesh, RealtimeOptions options) {
        return MeshPipeline.run(mesh, select(mesh, options.steps(mesh)));
    }

    /** Captures stage timings for the ordinary fast preset. */
    public static MeshData realtimeFastProfiled(MeshData mesh, RuntimeStageProfile profile) {
        return realtimeFastProfiled(mesh, profile, RealtimeOptions.DEFAULT);
    }

    /** Captures stage timings using the same steps selected by the fast preset. */
    public static MeshData realtimeFastProfiled(MeshData mesh, RuntimeStageProfile profile, RealtimeOptions options) {
        return profile.run(mesh, options);
    }

    /** Returns the full import sequence resolved for this mesh's authoring attributes. */
    public static MeshOp[] realtimeOps(MeshData mesh) {
        return select(mesh, REALTIME);
    }

    /** Returns the ordinary fast sequence resolved for this mesh's authoring attributes. */
    public static MeshOp[] realtimeFastOps(MeshData mesh) {
        return select(mesh, FAST);
    }

    private static MeshOp[] select(MeshData mesh, List<Step> steps) {
        var ops = new ArrayList<MeshOp>(steps.size());
        for (var step : steps) {
            if (step.when.matches(mesh)) ops.add(step.op);
        }
        return ops.toArray(MeshOp[]::new);
    }
}
