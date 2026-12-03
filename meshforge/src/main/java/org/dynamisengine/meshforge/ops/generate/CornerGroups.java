package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;

/** Split only vertices referenced by corners in different nonzero groups. */
final class CornerGroups {
    private CornerGroups() {}

    static MeshData split(MeshData mesh, int[] groups) {
        int[] indices = mesh.indicesOrNull();
        if (indices == null) return mesh;
        int[] firstGroup = new int[mesh.vertexCount()];
        int[] remapped = null;
        var splitIndices = new HashMap<Long, Integer>();
        var originals = new ArrayList<Integer>();
        for (int corner = 0; corner < indices.length; corner++) {
            int vertex = indices[corner], group = groups[corner];
            if (group == 0) continue;
            if (firstGroup[vertex] == 0) firstGroup[vertex] = group;
            if (group == firstGroup[vertex]) continue;
            if (remapped == null) remapped = indices.clone();
            long key = ((long) vertex << 32) | Integer.toUnsignedLong(group);
            Integer split = splitIndices.get(key);
            if (split == null) {
                split = mesh.vertexCount() + originals.size();
                originals.add(vertex);
                splitIndices.put(key, split);
            }
            remapped[corner] = split;
        }
        if (remapped == null) return mesh;
        int[] added = originals.stream().mapToInt(Integer::intValue).toArray();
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
            targets.add(new MorphTarget(target.name(), expand(target.positionDeltas(), added),
                expand(target.normalDeltas(), added), expand(target.tangentDeltas(), added)));
        }
        result.setMorphTargets(targets);
        result.setBounds(mesh.boundsOrNull());
        return result;
    }

    private static float[] expand(float[] stream, int[] added) {
        if (stream == null) return null;
        float[] result = Arrays.copyOf(stream, stream.length + 3 * added.length);
        for (int i = 0; i < added.length; i++) {
            System.arraycopy(stream, 3 * added[i], result, stream.length + 3 * i, 3);
        }
        return result;
    }
}
