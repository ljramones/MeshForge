package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** Vertex streams prepared once for simplifying several draws or successive detail levels.
 * The source mesh must remain unchanged while this object is in use. */
public final class SimplificationInput {
    private final float[] xyz, weights, values;
    private final SimplifyOptions.Constraints constraints;

    public SimplificationInput(MeshData mesh, SimplifyOptions options) {
        constraints = options.constraints();
        var position = mesh.attribute(AttributeSemantic.POSITION,0);
        if (position.format().components() < 3) throw new IllegalArgumentException("POSITION needs three components");
        float[] raw = position.format() == VertexFormat.F32x3 ? position.rawFloatArrayOrNull() : null;
        if (raw == null) {
            raw = new float[Math.multiplyExact(mesh.vertexCount(),3)];
            for (int v = 0; v < mesh.vertexCount(); v++)
                for (int k = 0; k < 3; k++) raw[v*3+k] = position.getFloat(v,k);
        }
        xyz = raw;
        var streams = new VertexAttributeView[] {view(mesh,AttributeSemantic.NORMAL,options.normalWeight()),
            view(mesh,AttributeSemantic.UV,options.uvWeight()), view(mesh,AttributeSemantic.COLOR,options.colorWeight())};
        float[] streamWeights = {options.normalWeight(), options.uvWeight(), options.colorWeight()};
        int width = 0;
        for (var stream : streams) if (stream != null) width += stream.format().components();
        weights = new float[width];
        values = new float[Math.multiplyExact(mesh.vertexCount(),width)];
        int offset = 0;
        for (int i = 0; i < streams.length; i++) {
            var stream = streams[i];
            if (stream == null) continue;
            int components = stream.format().components();
            Arrays.fill(weights,offset,offset+components,streamWeights[i]);
            for (int v = 0; v < mesh.vertexCount(); v++)
                for (int k = 0; k < components; k++) values[v*width+offset+k] = stream.getFloat(v,k);
            offset += components;
        }
    }

    public MeshSimplifier.Result simplify(int[] output, int[] indices, int first, int count, int target) {
        return simplify(output, indices, first, count, target, ForkJoinPool.commonPool());
    }

    public MeshSimplifier.Result simplify(int[] output, int[] indices, int first, int count, int target, Executor executor) {
        return MeshSimplifier.simplify(output, indices, first, count, xyz, values, weights, null, target, constraints, executor);
    }

    /** Unconstrained position-only fallback for a single draw, reporting error in model units. */
    public MeshSimplifier.Result sloppy(int[] output, int[] indices, int target) {
        return SloppySimplifier.simplify(output, indices, xyz, null, target, Float.MAX_VALUE, true);
    }

    private static VertexAttributeView view(MeshData mesh, AttributeSemantic semantic, float weight) {
        return weight == 0 ? null : mesh.attributeOrNull(new AttributeKey(semantic,0));
    }
}
