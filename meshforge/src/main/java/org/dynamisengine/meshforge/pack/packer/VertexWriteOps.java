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


    private VertexWriteOps() {
    }

    static void writeUv(ByteBuffer out, int base, VertexLayout.Entry entry, float[] data, int vertex) {
        int offset = base + entry.offsetBytes();
        int src = vertex * 2;
        if (entry.format() == VertexFormat.F32x2) {
            out.putFloat(offset, data[src]);
            out.putFloat(offset + 4, data[src + 1]);
        } else if (entry.format() == VertexFormat.UNORM16x2) {
            out.putShort(offset, (short) Math.round(data[src] * 65535f));
            out.putShort(offset + 2, (short) Math.round(data[src + 1] * 65535f));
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
            case UNORM8x4 -> out.putInt(offset, entry.key().equals(MeshPacker.WEIGHTS_0)
                ? packWeights(x, y, z, w) : PackedNorm.packUnorm8x4(x, y, z, w));
            default -> throw new IllegalStateException("Unsupported format for " + entry.key() + ": " + entry.format());
        }
    }

    // Round cumulative boundaries so differences are nonnegative and sum to 255 exactly.
    private static int packWeights(float x, float y, float z, float w) {
        double a = Math.clamp(x, 0f, 1f), b = Math.clamp(y, 0f, 1f);
        double c = Math.clamp(z, 0f, 1f), d = Math.clamp(w, 0f, 1f);
        double sum = a + b + c + d;
        if (!(sum > 0)) return 255;
        double scale = 255 / sum;
        int first = (int) Math.round(a * scale);
        int second = (int) Math.round((a + b) * scale);
        int third = (int) Math.round((a + b + c) * scale);
        return first | ((second - first) << 8) | ((third - second) << 16) | ((255 - third) << 24);
    }

    static void writeJoints(ByteBuffer out, int base, VertexLayout.Entry entry, int[] data,
                            VertexAttributeView view, int vertex) {
        int offset = base + entry.offsetBytes();
        for (int c = 0; c < 4; c++) {
            int joint = data == null ? view.getInt(vertex, c) : data[vertex * 4 + c];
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

    static void writeFusedPass(ByteBuffer out, RuntimePackPlan p, PackProfile profile) {
        int used = p.posOff < 0 ? 0 : p.posOff + 12;
        if (p.hasNormal) used = p.normalOff + p.normalFormat.bytesPerVertex();
        if (p.tangentEntry != null) used = end(p.tangentEntry);
        if (p.uvEntry != null) used = end(p.uvEntry);
        if (p.colorEntry != null) used = end(p.colorEntry);
        if (p.jointsEntry != null) used = end(p.jointsEntry);
        if (p.weightsEntry != null) used = end(p.weightsEntry);
        // Contiguous position streams and the common 16-byte position/normal layout avoid
        // per-attribute dispatch. All entry points use the same specializations.
        if (profile == null && used == 12 && p.stride == 12 && p.posOff == 0) {
            out.asFloatBuffer().put(p.positionData, 0, p.vertexCount * 3);
            return;
        }
        if (profile == null && p.hasNormal && p.normalOff == 12 && p.posOff == 0 && p.stride == 16) {
            for (int i = 0, v = 0; i < p.vertexCount; i++, v += 3) {
                int base = i * 16;
                out.putFloat(base, p.positionData[v]);
                out.putFloat(base + 4, p.positionData[v + 1]);
                out.putFloat(base + 8, p.positionData[v + 2]);
                out.putInt(base + 12, packNormalToInt(p.normalFormat, p.normalData[v], p.normalData[v + 1], p.normalData[v + 2]));
            }
            return;
        }
        for (int i = 0; i < p.vertexCount; i++) {
            int base = i * p.stride;
            for (int offset = used; offset < p.stride; offset++) out.put(base + offset, (byte) 0);
            boolean sample = profile != null && (i & 1023) == 0;
            long mark = sample ? System.nanoTime() : 0;
            if (p.posOff >= 0) {
                int src = i * 3;
                out.putFloat(base + p.posOff, p.positionData[src]);
                out.putFloat(base + p.posOff + 4, p.positionData[src + 1]);
                out.putFloat(base + p.posOff + 8, p.positionData[src + 2]);
                if (sample) {
                    long end = System.nanoTime();
                    profile.setPositionWriteNs(profile.positionWriteNs() + end - mark);
                    mark = end;
                }
            }
            if (p.hasNormal) {
                int src = i * 3;
                writeNormal(out, base + p.normalOff, p.normalFormat, p.normalData[src], p.normalData[src + 1], p.normalData[src + 2]);
                if (sample) {
                    long end = System.nanoTime();
                    profile.setNormalPackNs(profile.normalPackNs() + end - mark);
                    mark = end;
                }
            }
            if (p.tangentEntry != null) {
                writeVector4(out, base, p.tangentEntry, p.tangentData, i);
                if (sample) {
                    long end = System.nanoTime();
                    profile.setTangentPackNs(profile.tangentPackNs() + end - mark);
                    mark = end;
                }
            }
            if (p.uvEntry != null) {
                writeUv(out, base, p.uvEntry, p.uvData, i);
                if (sample) {
                    long end = System.nanoTime();
                    profile.setUvPackNs(profile.uvPackNs() + end - mark);
                    mark = end;
                }
            }
            if (p.colorEntry != null) {
                writeVector4(out, base, p.colorEntry, p.colorData, i);
                if (sample) {
                    long end = System.nanoTime();
                    profile.setColorPackNs(profile.colorPackNs() + end - mark);
                    mark = end;
                }
            }
            if (p.jointsEntry != null) {
                writeJoints(out, base, p.jointsEntry, p.jointsData, null, i);
                if (sample) {
                    long end = System.nanoTime();
                    profile.setSkinPackNs(profile.skinPackNs() + end - mark);
                    mark = end;
                }
            }
            if (p.weightsEntry != null) {
                writeVector4(out, base, p.weightsEntry, p.weightsData, i);
                if (sample) {
                    long end = System.nanoTime();
                    profile.setSkinPackNs(profile.skinPackNs() + end - mark);
                    mark = end;
                }
            }
        }
        if (profile != null && p.vertexCount > 0) {
            long samples = (p.vertexCount + 1023L) / 1024;
            profile.setPositionWriteNs(scaleSampledNs(profile.positionWriteNs(), samples, p.vertexCount));
            profile.setNormalPackNs(scaleSampledNs(profile.normalPackNs(), samples, p.vertexCount));
            profile.setTangentPackNs(scaleSampledNs(profile.tangentPackNs(), samples, p.vertexCount));
            profile.setUvPackNs(scaleSampledNs(profile.uvPackNs(), samples, p.vertexCount));
            profile.setColorPackNs(scaleSampledNs(profile.colorPackNs(), samples, p.vertexCount));
            profile.setSkinPackNs(scaleSampledNs(profile.skinPackNs(), samples, p.vertexCount));
        }
    }

    private static int end(VertexLayout.Entry entry) {
        return entry.offsetBytes() + entry.format().bytesPerVertex();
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
}
