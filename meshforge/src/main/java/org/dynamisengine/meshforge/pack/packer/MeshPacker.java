package org.dynamisengine.meshforge.pack.packer;

import java.lang.foreign.MemorySegment;
import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;
import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import java.util.ArrayDeque;
import java.util.LinkedHashMap;

/**
 * Offline mesh packing: builds immutable {@link PackedMesh} results with optional profiling.
 * For reusable workspace buffers, see {@link RuntimeMeshPacker}.
 */
public final class MeshPacker {
    static final AttributeKey POSITION_0 = new AttributeKey(AttributeSemantic.POSITION, 0);
    static final AttributeKey NORMAL_0 = new AttributeKey(AttributeSemantic.NORMAL, 0);
    static final AttributeKey TANGENT_0 = new AttributeKey(AttributeSemantic.TANGENT, 0);
    static final AttributeKey UV_0 = new AttributeKey(AttributeSemantic.UV, 0);
    static final AttributeKey COLOR_0 = new AttributeKey(AttributeSemantic.COLOR, 0);
    static final AttributeKey JOINTS_0 = new AttributeKey(AttributeSemantic.JOINTS, 0);
    static final AttributeKey WEIGHTS_0 = new AttributeKey(AttributeSemantic.WEIGHTS, 0);
    static final int MASK_NORMAL = 1 << 0;
    static final int MASK_TANGENT = 1 << 1;
    static final int MASK_UV = 1 << 2;
    static final int MASK_COLOR = 1 << 3;
    static final int MASK_JOINTS = 1 << 4;
    static final int MASK_WEIGHTS = 1 << 5;

    private MeshPacker() {
    }

    /**
     * Stage-level runtime packing profile for reusable/runtime paths.
     */
    public static final class RuntimePackProfile {
        long totalNs;
        long vertexPayloadNs;
        long indexPayloadNs;
        long submeshMetadataNs;

        /**
         * Creates an empty profile.
         */
        public RuntimePackProfile() {
        }

        /**
         * Clears all counters.
         */
        public void reset() {
            totalNs = 0L;
            vertexPayloadNs = 0L;
            indexPayloadNs = 0L;
            submeshMetadataNs = 0L;
        }

        /**
         * Returns totalNs.
         * @return resulting value
         */
        public long totalNs() {
            return totalNs;
        }

        /**
         * Returns vertexPayloadNs.
         * @return resulting value
         */
        public long vertexPayloadNs() {
            return vertexPayloadNs;
        }

        /**
         * Returns indexPayloadNs.
         * @return resulting value
         */
        public long indexPayloadNs() {
            return indexPayloadNs;
        }

        /**
         * Returns submeshMetadataNs.
         * @return resulting value
         */
        public long submeshMetadataNs() {
            return submeshMetadataNs;
        }
    }

    /**
     * Small reusable pool for runtime pack workspaces.
     * Callers can own one pool per worker/thread domain to amortize workspace lifetime.
     */
    public static final class RuntimePackWorkspacePool {
        private final ArrayDeque<RuntimePackWorkspace> free;
        private final int maxRetained;

        public RuntimePackWorkspacePool(int maxRetained) {
            if (maxRetained <= 0) {
                throw new IllegalArgumentException("maxRetained must be > 0");
            }
            this.maxRetained = maxRetained;
            this.free = new ArrayDeque<>(Math.min(maxRetained, 64));
        }

        public synchronized RuntimePackWorkspace acquire() {
            RuntimePackWorkspace workspace = free.pollFirst();
            return workspace == null ? new RuntimePackWorkspace() : workspace;
        }

        public synchronized void release(RuntimePackWorkspace workspace) {
            if (workspace == null) {
                return;
            }
            if (free.size() < maxRetained) {
                free.addFirst(workspace);
            }
        }

        public synchronized int retainedCount() {
            return free.size();
        }
    }

    /**
     * Executes pack.
     * @param mesh parameter value
     * @param spec parameter value
     * @return resulting value
     */
    public static PackedMesh pack(MeshData mesh, PackSpec spec) {
        return pack(mesh, spec, null);
    }

    /**
     * Executes pack.
     * @param mesh parameter value
     * @param spec parameter value
     * @param profile parameter value
     * @return resulting value
     */
    public static PackedMesh pack(MeshData mesh, PackSpec spec, PackProfile profile) {
        var workspace = new RuntimePackWorkspace();
        RuntimeMeshPacker.packOwned(mesh, spec, workspace, profile);
        return workspace.takeOwnership();
    }

    /** Size of the contiguous packed streams in bytes, including their format padding. */
    public static long packedByteSize(MeshData mesh, PackSpec spec) {
        return RuntimeMeshPacker.packedByteSize(mesh, spec);
    }

    /** Writes at segment offset zero. The caller owns the storage and its lifetime. */
    public static PackedMeshView packInto(MeshData mesh, PackSpec spec, MemorySegment destination) {
        return RuntimeMeshPacker.packInto(mesh, spec, destination);
    }

    // -- Shared utilities used by RuntimeMeshPacker and RuntimePackWorkspace --

    static int add(
        LinkedHashMap<AttributeKey, VertexLayout.Entry> entries,
        int offset,
        AttributeKey key,
        VertexFormat format
    ) {
        if (format == null) {
            return offset;
        }
        boolean supported = switch (key.semantic()) {
            case POSITION -> format == VertexFormat.F32x3;
            case NORMAL -> format == VertexFormat.F32x3 || format == VertexFormat.SNORM8x4
                || format == VertexFormat.OCTA_SNORM16x2;
            case TANGENT -> format == VertexFormat.F32x4 || format == VertexFormat.SNORM8x4;
            case UV -> format == VertexFormat.F32x2 || format == VertexFormat.F16x2 || format == VertexFormat.UNORM16x2;
            case COLOR, WEIGHTS -> format == VertexFormat.F32x4 || format == VertexFormat.UNORM8x4;
            case JOINTS -> format == VertexFormat.I32x4 || format == VertexFormat.U16x4 || format == VertexFormat.U8x4;
            default -> false;
        };
        if (!supported) {
            throw new IllegalArgumentException("Unsupported packed format for " + key + ": " + format);
        }
        entries.put(key, new VertexLayout.Entry(key, format, offset));
        return offset + format.bytesPerVertex();
    }

    static VertexLayout buildLayout(
        PackSpec spec,
        int layoutMask,
        VertexFormat positionFormat,
        VertexFormat normalFormat,
        VertexFormat tangentFormat,
        VertexFormat uvFormat,
        VertexFormat colorFormat,
        VertexFormat jointsFormat,
        VertexFormat weightsFormat
    ) {
        int offset = 0;
        LinkedHashMap<AttributeKey, VertexLayout.Entry> entries = new LinkedHashMap<>();
        offset = add(entries, offset, POSITION_0, positionFormat);
        if ((layoutMask & MASK_NORMAL) != 0) {
            offset = add(entries, offset, NORMAL_0, normalFormat);
        }
        if ((layoutMask & MASK_TANGENT) != 0) {
            offset = add(entries, offset, TANGENT_0, tangentFormat);
        }
        if ((layoutMask & MASK_UV) != 0) {
            offset = add(entries, offset, UV_0, uvFormat);
        }
        if ((layoutMask & MASK_COLOR) != 0) {
            offset = add(entries, offset, COLOR_0, colorFormat);
        }
        if ((layoutMask & MASK_JOINTS) != 0) {
            offset = add(entries, offset, JOINTS_0, jointsFormat);
        }
        if ((layoutMask & MASK_WEIGHTS) != 0) {
            offset = add(entries, offset, WEIGHTS_0, weightsFormat);
        }
        int stride = align(offset, spec.alignmentBytes());
        return new VertexLayout(stride, entries);
    }

    static int align(int value, int alignment) {
        if (alignment <= 1) {
            return value;
        }
        int mask = alignment - 1;
        return (value + mask) & ~mask;
    }

    static VertexAttributeView require(MeshData mesh, AttributeKey key) {
        VertexAttributeView view = mesh.attributeOrNull(key);
        if (view == null) {
            throw new IllegalStateException("Missing required attribute: " + key.semantic() + "[" + key.setIndex() + "]");
        }
        return view;
    }

    static VertexAttributeView optional(MeshData mesh, AttributeKey key) {
        return mesh.attributeOrNull(key);
    }

    static VertexFormat uvFormat(PackSpec spec, VertexAttributeView uv) {
        VertexFormat target = spec.targetFormat(UV_0);
        if (target == VertexFormat.UNORM16x2 && uv != null) {
            for (int i = 0; i < uv.vertexCount(); i++) {
                for (int c = 0; c < 2; c++) {
                    float value = uv.getFloat(i, c);
                    if (!(value >= 0 && value <= 1)) return VertexFormat.F32x2;
                }
            }
        }
        return target;
    }

    static VertexFormat jointsFormat(PackSpec spec, VertexAttributeView joints) {
        VertexFormat target = spec.targetFormat(JOINTS_0);
        if (target == VertexFormat.U8x4 && joints != null && joints.format() != VertexFormat.U8x4) {
            for (int i = 0; i < joints.vertexCount(); i++) {
                for (int c = 0; c < 4; c++) {
                    if (joints.getInt(i, c) > 255) return VertexFormat.U16x4;
                }
            }
        }
        return target;
    }

    static float[] floatSource(VertexAttributeView view, VertexFormat target, int components) {
        if (view == null || target == null) {
            return null;
        }
        float[] values = view.rawFloatArrayOrNull();
        if (view.format() == VertexFormat.F16x2 || view.format() == VertexFormat.UNORM16x2) {
            values = new float[Math.multiplyExact(view.vertexCount(), 2)];
            for (int i = 0; i < view.vertexCount(); i++) {
                values[2 * i] = view.getFloat(i, 0);
                values[2 * i + 1] = view.getFloat(i, 1);
            }
        }
        if (values == null || view.format().components() != components) {
            throw new IllegalStateException(view.key() + " requires " + components + " float components for packing");
        }
        return values;
    }

}
