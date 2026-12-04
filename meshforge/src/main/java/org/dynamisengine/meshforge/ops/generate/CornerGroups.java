package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;

import java.util.ArrayList;
import java.nio.FloatBuffer;

/** Copy geometry and morph channels for vertices split at normal or tangent discontinuities. */
final class CornerGroups {
    private CornerGroups() {}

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
