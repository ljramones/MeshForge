package org.dynamisengine.meshforge.pack.packer;

import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.vectrix.gpu.Half;
import org.dynamisengine.vectrix.gpu.OctaNormal;
import org.dynamisengine.vectrix.gpu.PackedNorm;

import java.nio.ByteBuffer;

/**
 * Low-level vertex attribute write passes extracted from {@link MeshPacker}.
 * All methods are static, stateless, and designed for hot-path usage.
 */
final class VertexWriteOps {

    private static final ThreadLocal<int[]> NORMAL_PACK_SCRATCH = ThreadLocal.withInitial(() -> new int[0]);

    private VertexWriteOps() {
    }

    static void writeUv(ByteBuffer out, int base, VertexLayout.Entry entry, float[] data, int vertex) {
        int offset = base + entry.offsetBytes();
        int src = vertex * 2;
        if (entry.format() == VertexFormat.F32x2) {
            out.putFloat(offset, data[src]);
            out.putFloat(offset + 4, data[src + 1]);
        } else {
            out.putShort(offset, Half.pack(data[src]));
            out.putShort(offset + 2, Half.pack(data[src + 1]));
        }
    }

    static void writeVector4(ByteBuffer out, int base, VertexLayout.Entry entry, float[] data, int vertex) {
        int offset = base + entry.offsetBytes();
        int src = vertex * 4;
        float x = data[src];
        float y = data[src + 1];
        float z = data[src + 2];
        float w = data[src + 3];
        switch (entry.format()) {
            case F32x4 -> {
                out.putFloat(offset, x);
                out.putFloat(offset + 4, y);
                out.putFloat(offset + 8, z);
                out.putFloat(offset + 12, w);
            }
            case SNORM8x4 -> out.putInt(offset, packSnorm8x4Inline(x, y, z, w));
            case UNORM8x4 -> out.putInt(offset, PackedNorm.packUnorm8x4(x, y, z, w));
            default -> throw new IllegalStateException("Unsupported format for " + entry.key() + ": " + entry.format());
        }
    }

    static void writeJoints(ByteBuffer out, int base, VertexLayout.Entry entry, int[] data,
                            VertexAttributeView view, int vertex) {
        int offset = base + entry.offsetBytes();
        for (int c = 0; c < 4; c++) {
            int joint = data == null ? view.getInt(vertex, c) : data[vertex * 4 + c];
            if (view.format() == VertexFormat.U16x4) {
                joint &= 0xffff;
            } else if (view.format() == VertexFormat.U8x4) {
                joint &= 0xff;
            }
            switch (entry.format()) {
                case I32x4 -> out.putInt(offset + 4 * c, joint);
                case U16x4 -> {
                    if ((joint & ~0xffff) != 0) {
                        throw new IllegalArgumentException("Joint index does not fit U16: " + joint);
                    }
                    out.putShort(offset + 2 * c, (short) joint);
                }
                case U8x4 -> {
                    if ((joint & ~0xff) != 0) {
                        throw new IllegalArgumentException("Joint index does not fit U8: " + joint);
                    }
                    out.put(offset + c, (byte) joint);
                }
                default -> throw new IllegalStateException("Unsupported joint format: " + entry.format());
            }
        }
    }

    static void writeFusedPass(
        ByteBuffer out,
        int vertexCount,
        int stride,
        float[] positionData,
        int posOff,
        float[] normalData,
        boolean hasNormal,
        int normalOff,
        VertexFormat normalFormat,
        float[] tangentData,
        VertexLayout.Entry tangentEntry,
        float[] uvData,
        VertexLayout.Entry uvEntry,
        float[] colorData,
        VertexLayout.Entry colorEntry,
        int[] jointsData,
        VertexAttributeView jointsView,
        VertexLayout.Entry jointsEntry,
        float[] weightsData,
        VertexLayout.Entry weightsEntry
    ) {
        for (int i = 0; i < vertexCount; i++) {
            int base = i * stride;
            if (posOff >= 0) {
                int src = i * 3;
                out.putFloat(base + posOff, positionData[src]);
                out.putFloat(base + posOff + 4, positionData[src + 1]);
                out.putFloat(base + posOff + 8, positionData[src + 2]);
            }
            if (hasNormal) {
                int src = i * 3;
                writeNormal(out, base + normalOff, normalFormat, normalData[src], normalData[src + 1], normalData[src + 2]);
            }
            if (tangentEntry != null) {
                writeVector4(out, base, tangentEntry, tangentData, i);
            }
            if (uvEntry != null) {
                writeUv(out, base, uvEntry, uvData, i);
            }
            if (colorEntry != null) {
                writeVector4(out, base, colorEntry, colorData, i);
            }
            if (jointsEntry != null) {
                writeJoints(out, base, jointsEntry, jointsData, jointsView, i);
            }
            if (weightsEntry != null) {
                writeVector4(out, base, weightsEntry, weightsData, i);
            }
        }
    }

    static int packSnorm8x4Inline(float x, float y, float z, float w) {
        int xi = snorm8(x);
        int yi = snorm8(y);
        int zi = snorm8(z);
        int wi = snorm8(w);
        return (xi & 0xFF)
            | ((yi & 0xFF) << 8)
            | ((zi & 0xFF) << 16)
            | ((wi & 0xFF) << 24);
    }

    static int packNormalToInt(VertexFormat format, float x, float y, float z) {
        if (format == VertexFormat.OCTA_SNORM16x2) {
            return OctaNormal.encodeSnorm16(x, y, z);
        }
        if (format == VertexFormat.SNORM8x4) {
            return packSnorm8x4Inline(x, y, z, 0.0f);
        }
        throw new IllegalStateException("Unsupported packed normal format: " + format);
    }

    static void writeNormal(ByteBuffer out, int offset, VertexFormat format, float x, float y, float z) {
        if (format == VertexFormat.F32x3) {
            out.putFloat(offset, x);
            out.putFloat(offset + 4, y);
            out.putFloat(offset + 8, z);
            return;
        }
        out.putInt(offset, packNormalToInt(format, x, y, z));
    }

    static int snorm8(float v) {
        float c = Math.max(-1.0f, Math.min(1.0f, v));
        int q = Math.round(c * 127.0f);
        return q & 0xFF;
    }

    static long scaleSampledNs(long sampledNs, long samples, int totalVertices) {
        if (sampledNs <= 0L || samples <= 0L || totalVertices <= 0) {
            return 0L;
        }
        double scale = (double) totalVertices / (double) samples;
        return (long) (sampledNs * scale);
    }

    static int[] ensureNormalPackScratch(int minLength) {
        int[] scratch = NORMAL_PACK_SCRATCH.get();
        if (scratch.length >= minLength) {
            return scratch;
        }
        int[] grown = new int[minLength];
        NORMAL_PACK_SCRATCH.set(grown);
        return grown;
    }
}
