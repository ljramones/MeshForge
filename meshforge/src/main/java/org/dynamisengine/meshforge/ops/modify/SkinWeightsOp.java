package org.dynamisengine.meshforge.ops.modify;

import java.util.Arrays;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.*;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** Aggregate all authored sets by joint, keep the four greatest weights and renormalize.
 * Equal weights use ascending joint index. U8 results are exactly representable as
 * normalized U8 codes when written through the runtime packer. */
public final class SkinWeightsOp implements MeshOp {
    private final boolean quantize;

    public SkinWeightsOp(boolean quantize) {
        this.quantize = quantize;
    }

    @Override
    public String identity() {
        return getClass().getName() + (quantize ? "(U8)" : "(F32)");
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        var schema = VertexSchema.builder();
        var sets = new java.util.TreeSet<Integer>();
        for (var entry : mesh.schema().entries()) {
            var key = entry.getKey();
            if (key.semantic() == WEIGHTS || key.semantic() == JOINTS) sets.add(key.setIndex());
            else schema.add(key.semantic(), key.setIndex(), entry.getValue());
        }
        if (sets.isEmpty()) return mesh;
        if (sets.first() != 0) throw new IllegalArgumentException("Missing base skin set");
        var joints = new VertexAttributeView[sets.size()];
        var weights = new float[sets.size()][];
        int s = 0;
        for (int set : sets) {
            if (!mesh.has(JOINTS, set) || !mesh.has(WEIGHTS, set))
                throw new IllegalArgumentException("Unpaired skin set " + set);
            joints[s] = mesh.attribute(JOINTS, set);
            var format = joints[s].format();
            if (format != VertexFormat.I32x4 && format != VertexFormat.U16x4 && format != VertexFormat.U8x4)
                throw new IllegalArgumentException("Unsupported joint format " + format);
            if (mesh.attribute(WEIGHTS, set).format() != VertexFormat.F32x4)
                throw new IllegalArgumentException("Skin preparation requires F32x4 weights");
            weights[s++] = mesh.attribute(WEIGHTS, set).rawFloatArrayOrNull();
        }
        var result = mesh.copy(schema.add(JOINTS, VertexFormat.I32x4).add(WEIGHTS, VertexFormat.F32x4).build());
        int[] outJoints = result.attribute(JOINTS, 0).rawIntArrayOrNull();
        float[] outWeights = result.attribute(WEIGHTS, 0).rawFloatArrayOrNull();
        int[] ids = new int[4 * sets.size()];
        double[] sums = new double[ids.length];
        int[] codes = new int[4];
        double[] remainder = new double[4];
        for (int vertex = 0; vertex < mesh.vertexCount(); vertex++) {
            int offset = 4 * vertex;
            int count = 0;
            for (s = 0; s < joints.length; s++) {
                for (int lane = 0; lane < 4; lane++) {
                    float w = weights[s][offset + lane];
                    if (w == 0) continue;
                    int id = joints[s].getInt(vertex, lane);
                    if (!Float.isFinite(w) || w < 0 || id < 0)
                        throw new IllegalArgumentException("Invalid skin influence at vertex " + vertex);
                    int k = 0;
                    while (k < count && ids[k] != id) k++;
                    if (k == count) {
                        ids[count] = id;
                        sums[count++] = 0;
                    }
                    sums[k] += w;
                }
            }
            Arrays.fill(outJoints, offset, offset + 4, 0);
            Arrays.fill(outWeights, offset, offset + 4, 0);
            if (count == 0) {
                int fallback = joints[0].getInt(vertex, 0);
                if (fallback < 0) throw new IllegalArgumentException("Invalid fallback joint at vertex " + vertex);
                outJoints[offset] = fallback;
                outWeights[offset] = 1;
                continue;
            }
            int kept = Math.min(4, count);
            double total = 0;
            for (int k = 0; k < kept; k++) {
                int best = k;
                for (int j = k + 1; j < count; j++)
                    if (sums[j] > sums[best] || (sums[j] == sums[best] && ids[j] < ids[best])) best = j;
                int id = ids[best];
                double w = sums[best];
                ids[best] = ids[k]; sums[best] = sums[k];
                ids[k] = id; sums[k] = w;
                outJoints[offset + k] = id;
                total += w;
            }
            if (quantize) {
                writeU8(outWeights, outJoints, offset, kept, sums, total, codes, remainder);
            } else {
                for (int k = 0; k < kept; k++) outWeights[offset + k] = (float)(sums[k] / total);
            }
        }
        return result;
    }

    private static void writeU8(float[] weights, int[] joints, int offset, int kept,
                                double[] sums, double total, int[] codes, double[] remainder) {
        int left = 255;
        for (int k = 0; k < kept; k++) {
            double scaled = sums[k] * 255 / total;
            codes[k] = (int)scaled;
            left -= codes[k];
            remainder[k] = scaled - codes[k];
        }
        while (left-- > 0) {
            int best = 0;
            for (int k = 1; k < kept; k++)
                if (remainder[k] > remainder[best]) best = k;
            codes[best]++;
            remainder[best] = -1;
        }
        // Quantization can create new ties and zero out a joint. Canonicalize
        // those lanes so a second bake of an already-prepared mesh is identical.
        for (int k = 0; k < kept; k++) {
            if (codes[k] == 0) joints[offset+k] = 0;
            int j = k;
            while (j > 0 && codes[j] == codes[j-1] && joints[offset+j] < joints[offset+j-1]) {
                int id = joints[offset+j];
                joints[offset+j] = joints[offset+j-1];
                joints[offset+j-1] = id;
                j--;
            }
            weights[offset+k] = codes[k] / 255f;
        }
    }

}
