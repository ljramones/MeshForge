package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;

import java.util.ArrayList;
import java.util.Arrays;
import java.nio.FloatBuffer;

/** Split only vertices referenced by corners in different nonzero groups. */
final class CornerGroups {
    private CornerGroups() {}

    static MeshData split(MeshData mesh, int[] groups) {
        int[] indices = mesh.indicesOrNull();
        if (indices == null) return mesh;
        int[] firstGroup = new int[mesh.vertexCount()];
        int[] remapped = null;
        int[] heads = null, next = null, labels = null, originals = null;
        int splits = 0;
        for (int corner = 0; corner < indices.length; corner++) {
            int vertex = indices[corner], group = groups[corner];
            if (group == 0) continue;
            if (firstGroup[vertex] == 0) firstGroup[vertex] = group;
            if (group == firstGroup[vertex]) continue;
            if (remapped == null) {
                remapped = indices.clone();
                heads = new int[mesh.vertexCount()];
                next = new int[16];
                labels = new int[16];
                originals = new int[16];
            }
            int split = heads[vertex] - 1;
            while (split >= 0 && labels[split] != group) split = next[split];
            if (split < 0) {
                split = splits++;
                if (split == originals.length) {
                    originals = Arrays.copyOf(originals, split * 2);
                    labels = Arrays.copyOf(labels, split * 2);
                    next = Arrays.copyOf(next, split * 2);
                }
                originals[split] = vertex;
                labels[split] = group;
                next[split] = heads[vertex] - 1;
                heads[vertex] = split + 1;
            }
            remapped[corner] = mesh.vertexCount() + split;
        }
        if (remapped == null) return mesh;
        return duplicateVertices(mesh, remapped, Arrays.copyOf(originals, splits));
    }

    static MeshData duplicateVertices(MeshData mesh, int[] remapped, int[] added) {
        var result = new MeshData(mesh.topology(), mesh.schema(), mesh.vertexCount() + added.length,
            remapped, mesh.submeshes());
        for (var entry : mesh.schema().entries()) {
            var from = mesh.attribute(entry.getKey());
            var to = result.attribute(entry.getKey());
            int width = from.format().components();
            if (from.rawFloatArrayOrNull() != null) {
                float[] src = from.rawFloatArrayOrNull(), dst = to.rawFloatArrayOrNull();
                System.arraycopy(src, 0, dst, 0, src.length);
                for (int i = 0; i < added.length; i++) {
                    System.arraycopy(src, added[i] * width, dst, src.length + i * width, width);
                }
            } else {
                for (int i = 0; i < result.vertexCount(); i++) {
                    int source = i < mesh.vertexCount() ? i : added[i - mesh.vertexCount()];
                    for (int c = 0; c < width; c++) to.setInt(i, c, from.getInt(source, c));
                }
            }
        }
        var targets = new ArrayList<MorphTarget>();
        for (var target : mesh.morphTargets()) {
            targets.add(new MorphTarget(target.name(), expand(target.positionView(), added),
                expand(target.normalView(), added), expand(target.tangentView(), added)));
        }
        result.setMorphTargets(targets);
        result.setBounds(mesh.boundsOrNull());
        return result;
    }

    private static float[] expand(FloatBuffer stream, int[] added) {
        if (stream == null) return null;
        int length = stream.remaining();
        float[] result = new float[length + 3 * added.length];
        stream.get(0, result, 0, length);
        for (int i = 0; i < added.length; i++) {
            stream.get(3 * added[i], result, length + 3 * i, 3);
        }
        return result;
    }
}
