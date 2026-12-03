package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import java.util.ArrayList;

/**
 * Removes degenerate indexed triangles where vertices repeat.
 */
public final class RemoveDegeneratesOp implements MeshOp {
    private static final float AREA_EPSILON = 1.0e-20f;

    @Override
    /**
     * Executes apply.
     * @param mesh parameter value
     * @param context parameter value
     * @return resulting value
     */
    public MeshData apply(MeshData mesh, MeshContext context) {
        return filter(mesh, false);
    }

    /** Remove repeated-index triangles after welding, including triangles outside draw ranges. */
    public static MeshData removeCollapsed(MeshData mesh) {
        return mesh.topology() == Topology.TRIANGLES ? filter(mesh, true) : mesh;
    }

    private static MeshData filter(MeshData mesh, boolean collapsedOnly) {
        int[] indices = mesh.indicesOrNull();
        if (indices == null || indices.length < 3) return mesh;
        if (indices.length % 3 != 0) throw new IllegalStateException("Incomplete triangle in index buffer");
        var ordered = SubmeshRanges.ordered(mesh.submeshes(), indices.length, true);
        var position = mesh.has(AttributeSemantic.POSITION, 0) ? mesh.attribute(AttributeSemantic.POSITION, 0) : null;
        float[] pos = position == null ? null : position.rawFloatArrayOrNull();
        int components = position == null ? 0 : position.format().components();
        // The prefix sum also maps original material boundaries into the filtered buffer.
        int[] removed = null;
        int range = 0, dropped = 0;
        for (int i = 0; i + 2 < indices.length; i += 3) {
            while (range < ordered.size() && ordered.get(range).firstIndex() + ordered.get(range).indexCount() <= i) {
                range++;
            }
            boolean covered = ordered.isEmpty() || (range < ordered.size() && ordered.get(range).firstIndex() <= i);
            int a = indices[i], b = indices[i + 1], c = indices[i + 2];
            if ((collapsedOnly || covered) && (a == b || a == c || b == c
                || (!collapsedOnly && pos != null && components >= 3 && isZeroArea(a, b, c, pos, components)))) {
                if (removed == null) removed = new int[indices.length / 3 + 1];
                dropped += 3;
            }
            if (removed != null) removed[i / 3 + 1] = dropped;
        }
        if (removed == null) return mesh;

        int[] out = new int[indices.length - dropped];
        for (int i = 0; i < indices.length / 3; i++) {
            if (removed[i] == removed[i + 1]) {
                System.arraycopy(indices, 3 * i, out, 3 * i - removed[i], 3);
            }
        }
        var ranges = new ArrayList<Submesh>();
        for (var sub : mesh.submeshes()) {
            int start = sub.firstIndex(), end = start + sub.indexCount();
            int first = start - removed[start / 3];
            int count = end - removed[end / 3] - first;
            if (count > 0) ranges.add(new Submesh(first, count, sub.materialId()));
        }
        mesh.setIndices(out);
        mesh.setSubmeshes(ranges);
        return mesh;
    }

    private static boolean isZeroArea(int ia, int ib, int ic, float[] pos, int comps) {
        int a = ia * comps;
        int b = ib * comps;
        int c = ic * comps;

        float ax = pos[a];
        float ay = pos[a + 1];
        float az = pos[a + 2];
        float bx = pos[b];
        float by = pos[b + 1];
        float bz = pos[b + 2];
        float cx = pos[c];
        float cy = pos[c + 1];
        float cz = pos[c + 2];

        float abx = bx - ax;
        float aby = by - ay;
        float abz = bz - az;
        float acx = cx - ax;
        float acy = cy - ay;
        float acz = cz - az;

        float nx = aby * acz - abz * acy;
        float ny = abz * acx - abx * acz;
        float nz = abx * acy - aby * acx;
        float area2 = nx * nx + ny * ny + nz * nz;
        return area2 <= AREA_EPSILON;
    }
}
