package org.dynamisengine.meshforge.pack.packer;

import java.lang.foreign.MemorySegment;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.dynamisengine.meshforge.pack.buffer.MeshletBufferView;
import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;

import java.util.logging.Logger;

import static org.dynamisengine.meshforge.pack.packer.MeshPacker.*;

/** Entry points for snapshot plans and borrowed packed meshes. */
public final class RuntimeMeshPacker {
    private static final Logger LOGGER = Logger.getLogger(RuntimeMeshPacker.class.getName());

    private RuntimeMeshPacker() {}

    public static PackedMeshView packInto(MeshData mesh, PackSpec spec, RuntimePackWorkspace workspace) {
        return packPlannedInto(prepare(mesh, spec, workspace, false, null), workspace);
    }

    /** Packs directly into caller storage. Returned buffers borrow the supplied segment. */
    public static PackedMeshView packInto(MeshData mesh, PackSpec spec, MemorySegment destination) {
        var workspace = new RuntimePackWorkspace(destination);
        return writeToSegment(prepare(mesh, spec, workspace, false, null), destination, workspace);
    }

    /** Packs an existing snapshot plan directly into caller storage. */
    public static PackedMeshView packPlannedInto(RuntimePackPlan plan, MemorySegment destination) {
        return writeToSegment(plan, destination, new RuntimePackWorkspace(destination));
    }

    static long packedByteSize(MeshData mesh, PackSpec spec) {
        return prepare(mesh, spec, new RuntimePackWorkspace(), false, null).packedByteSize();
    }

    private static PackedMeshView writeToSegment(RuntimePackPlan plan, MemorySegment destination, RuntimePackWorkspace workspace) {
        long required = plan.packedByteSize();
        if (destination.byteSize() < required)
            throw new IllegalArgumentException("Packing needs " + required + " bytes, destination has " + destination.byteSize());
        return packPlannedInto(plan, workspace);
    }

    public static PackedMeshView packIntoProfiled(MeshData mesh, PackSpec spec, RuntimePackWorkspace workspace,
                                                  MeshPacker.RuntimePackProfile profile) {
        long start = System.nanoTime();
        var view = packPlannedIntoProfiled(prepare(mesh, spec, workspace, false, null), workspace, profile);
        profile.totalNs = System.nanoTime() - start;
        return view;
    }

    /** Snapshots mutable source attributes and indices for repeated packing. */
    public static RuntimePackPlan buildRuntimePlan(MeshData mesh, PackSpec spec) {
        return prepare(mesh, spec, new RuntimePackWorkspace(), true, null);
    }

    private static RuntimePackPlan prepare(MeshData mesh, PackSpec spec, RuntimePackWorkspace workspace,
                                           boolean snapshot, PackProfile profile) {
        if (mesh == null) {
            throw new NullPointerException("mesh");
        }
        if (spec == null) {
            throw new NullPointerException("spec");
        }
        if (spec.layoutMode() != PackSpec.LayoutMode.INTERLEAVED) {
            throw new UnsupportedOperationException("v1 supports INTERLEAVED only");
        }
        if (!mesh.morphTargets().isEmpty()) {
            LOGGER.warning("Packing the base mesh; morph targets are not part of the packed vertex stream.");
        }
        long start = profile == null ? 0 : System.nanoTime();

        VertexAttributeView position = require(mesh, POSITION_0);
        VertexAttributeView normal = optional(mesh, NORMAL_0);
        VertexAttributeView tangent = optional(mesh, TANGENT_0);
        VertexAttributeView uv0 = optional(mesh, UV_0);
        VertexAttributeView color0 = optional(mesh, COLOR_0);
        VertexAttributeView joints0 = optional(mesh, JOINTS_0);
        VertexAttributeView weights0 = optional(mesh, WEIGHTS_0);

        if (spec.failIfMissingNormals() && normal == null) {
            throw new IllegalStateException("Missing NORMAL[0] but PackSpec requires it");
        }
        if (spec.failIfMissingTangents() && tangent == null) {
            throw new IllegalStateException("Missing TANGENT[0] but PackSpec requires it");
        }

        if (profile != null) {
            profile.setResolveAttributesNs(System.nanoTime() - start);
            start = System.nanoTime();
        }
        int layoutMask = 0;
        if (normal != null) {
            layoutMask |= MASK_NORMAL;
        }
        if (tangent != null) {
            layoutMask |= MASK_TANGENT;
        }
        if (uv0 != null) {
            layoutMask |= MASK_UV;
        }
        if (color0 != null) {
            layoutMask |= MASK_COLOR;
        }
        if (joints0 != null) {
            layoutMask |= MASK_JOINTS;
        }
        if (weights0 != null) {
            layoutMask |= MASK_WEIGHTS;
        }

        VertexFormat positionFormat = spec.targetFormat(POSITION_0);
        if (positionFormat == null) {
            throw new IllegalStateException("PackSpec must include target format for POSITION[0]");
        }
        VertexLayout layout = workspace.resolveLayout(
            spec,
            layoutMask,
            positionFormat,
            spec.targetFormat(NORMAL_0),
            spec.targetFormat(TANGENT_0),
            uvFormat(spec, uv0),
            spec.targetFormat(COLOR_0),
            jointsFormat(spec, joints0),
            spec.targetFormat(WEIGHTS_0)
        );

        int vertexCount = mesh.vertexCount();
        int stride = layout.strideBytes();

        float[] positionData = floatSource(position, spec.targetFormat(POSITION_0), 3);
        float[] normalData = floatSource(normal, spec.targetFormat(NORMAL_0), 3);
        float[] tangentData = floatSource(tangent, spec.targetFormat(TANGENT_0), 4);
        boolean readPackedUv = !snapshot && uv0 != null &&
            (uv0.format() == VertexFormat.F16x2 || uv0.format() == VertexFormat.UNORM16x2);
        float[] uvData = readPackedUv ? null : floatSource(uv0, spec.targetFormat(UV_0), 2);
        float[] colorData = floatSource(color0, spec.targetFormat(COLOR_0), 4);
        int[] jointsData = joints0 == null ? null : joints0.rawIntArrayOrNull();
        float[] weightsData = floatSource(weights0, spec.targetFormat(WEIGHTS_0), 4);

        VertexLayout.Entry posEntry = layout.entry(POSITION_0);
        VertexLayout.Entry normalEntry = layout.entry(NORMAL_0);
        VertexLayout.Entry tangentEntry = layout.entry(TANGENT_0);
        VertexLayout.Entry uvEntry = layout.entry(UV_0);
        VertexLayout.Entry colorEntry = layout.entry(COLOR_0);
        VertexLayout.Entry jointsEntry = layout.entry(JOINTS_0);
        VertexLayout.Entry weightsEntry = layout.entry(WEIGHTS_0);

        int posOff = posEntry == null ? -1 : posEntry.offsetBytes();
        int normalOff = normalEntry == null ? -1 : normalEntry.offsetBytes();

        boolean hasNormal = normalData != null && normalOff >= 0;
        VertexFormat normalFormat = normalEntry == null ? null : normalEntry.format();

        if (profile != null) {
            profile.setLayoutNs(System.nanoTime() - start);
            profile.setVertexCount(vertexCount);
            profile.setStrideBytes(stride);
        }
        int[] indices = mesh.indicesOrNull();
        MeshletBufferView meshlets = null;
        if (spec.meshletsEnabled() && indices != null && indices.length > 0) {
            var partition = mesh.meshletPartitionOrNull();
            if (partition == null || !partition.fits(spec.maxMeshletVertices(), spec.maxMeshletTriangles())) {
                partition = MeshletClusters.partition(mesh, indices, spec.maxMeshletVertices(), spec.maxMeshletTriangles());
                indices = partition.indices();
            }
            meshlets = MeshletBufferView.of(partition.meshlets());
        }
        return new RuntimePackPlan(
            layout,
            vertexCount,
            stride,
            positionData,
            posOff,
            normalData,
            hasNormal,
            normalOff,
            normalFormat,
            tangentData,
            tangentEntry,
            uvData,
            readPackedUv ? uv0 : null,
            uvEntry,
            colorData,
            colorEntry,
            jointsData,
            joints0,
            jointsEntry,
            weightsData,
            weightsEntry,
            indices,
            spec.indexPolicy(),
            mesh.submeshes(), mesh.lodLevels(), meshlets, spec.alignmentBytes(), snapshot
        );
    }

    static void packOwned(MeshData mesh, PackSpec spec, RuntimePackWorkspace workspace, PackProfile profile) {
        if (profile != null) profile.reset();
        long start = profile == null ? 0 : System.nanoTime();
        var plan = prepare(mesh, spec, workspace, false, profile);
        write(plan, workspace, profile, null);
        if (profile != null) profile.setTotalNs(System.nanoTime() - start);
    }

    public static PackedMeshView packPlannedInto(RuntimePackPlan plan, RuntimePackWorkspace workspace) {
        return write(plan, workspace, null, null);
    }

    public static PackedMeshView packPlannedIntoProfiled(RuntimePackPlan plan, RuntimePackWorkspace workspace,
                                                         MeshPacker.RuntimePackProfile profile) {
        profile.reset();
        return write(plan, workspace, null, profile);
    }

    private static PackedMeshView write(RuntimePackPlan plan, RuntimePackWorkspace workspace, PackProfile profile,
                                        MeshPacker.RuntimePackProfile stages) {
        boolean timed = profile != null || stages != null;
        long start = timed ? System.nanoTime() : 0;
        writeVertices(plan, workspace, profile);
        long verticesDone = timed ? System.nanoTime() : 0;
        packIndexPayloadInto(plan, workspace);
        long indexDone = timed ? System.nanoTime() : 0;
        captureSubmeshMetadata(plan, workspace);
        if (stages != null) {
            long end = System.nanoTime();
            stages.vertexPayloadNs = verticesDone - start;
            stages.indexPayloadNs = indexDone - verticesDone;
            stages.submeshMetadataNs = end - indexDone;
            stages.totalNs = end - start;
        }
        if (profile != null) {
            profile.setVertexWriteNs(verticesDone - start);
            profile.setIndexPackNs(indexDone - verticesDone);
            profile.setIndexCount(workspace.indexCount());
            profile.setSubmeshCopyNs(System.nanoTime() - indexDone);
        }
        return workspace.view();
    }

    private static void writeVertices(RuntimePackPlan plan, RuntimePackWorkspace workspace, PackProfile profile) {
        int bytes;
        try {
            bytes = Math.multiplyExact(plan.vertexCount, plan.stride);
        } catch (ArithmeticException ex) {
            throw new IllegalStateException("Vertex buffer size overflow: vertexCount=" + plan.vertexCount
                + ", stride=" + plan.stride, ex);
        }
        VertexWriteOps.writeFusedPass(workspace.ensureVertexBufferCapacity(bytes), plan, profile);
        workspace.setLayout(plan.layout);
    }

    public static void packVertexPayloadInto(RuntimePackPlan plan, RuntimePackWorkspace workspace) {
        writeVertices(plan, workspace, null);
    }

    public static void packVertexPayloadInto(MeshData mesh, PackSpec spec, RuntimePackWorkspace workspace) {
        packVertexPayloadInto(prepare(mesh, spec, workspace, false, null), workspace);
    }

    public static void packIndexPayloadInto(RuntimePackPlan plan, RuntimePackWorkspace workspace) {
        writeIndices(plan.indices, plan.indexPolicy, workspace);
        workspace.setExtras(plan);
    }

    public static void packIndexPayloadInto(MeshData mesh, PackSpec spec, RuntimePackWorkspace workspace) {
        if (spec.meshletsEnabled() || !mesh.lodLevels().isEmpty()) {
            packIndexPayloadInto(prepare(mesh, spec, workspace, false, null), workspace);
        } else {
            writeIndices(mesh.indicesOrNull(), spec.indexPolicy(), workspace);
            workspace.clearMeshlets();
            workspace.setLodLevels(java.util.List.of());
        }
    }

    private static void writeIndices(int[] indices, PackSpec.IndexPolicy policy, RuntimePackWorkspace workspace) {
        if (indices == null) workspace.clearIndexPayload();
        else IndexPacker.packIndicesInto(indices, policy, workspace);
    }

    public static void captureSubmeshMetadata(RuntimePackPlan plan, RuntimePackWorkspace workspace) {
        workspace.setSubmeshes(plan.submeshes);
    }

    public static void captureSubmeshMetadata(MeshData mesh, RuntimePackWorkspace workspace) {
        workspace.setSubmeshes(mesh.submeshes());
    }
}
