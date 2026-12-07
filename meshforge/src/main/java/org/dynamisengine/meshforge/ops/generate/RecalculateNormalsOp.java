package org.dynamisengine.meshforge.ops.generate;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/** Weighted normals, shared across exact position matches within the angle threshold. */
public final class RecalculateNormalsOp implements MeshOp {
    private final float angle;
    private final double cosine;

    private final NormalWeighting weighting;

    public RecalculateNormalsOp(float angleThresholdDeg) {
        this(angleThresholdDeg, NormalWeighting.AREA);
    }

    public RecalculateNormalsOp(float angleThresholdDeg, NormalWeighting weighting) {
        this.weighting = java.util.Objects.requireNonNull(weighting);
        angle = Math.clamp(angleThresholdDeg, 0, 180);
        cosine = Math.cos(Math.toRadians(angle));
    }

    @Override
    public String identity() {
        return MeshOp.super.identity() + "(degrees=" + angle + ",weighting=" + weighting + ")";
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        int n = mesh.vertexCount(), stride = position.format().components();
        MemorySegment points = position.segment();
        if (position.format().kind() != VertexFormat.ScalarKind.FLOAT) {
            stride = 3;
            points = MemorySegment.ofArray(new float[Math.multiplyExact(3, n)]);
            for (int v = 0; v < n; v++)
                for (int k = 0; k < 3; k++) points.setAtIndex(JAVA_FLOAT, 3L*v+k, position.getFloat(v,k));
        }
        int[] shadow = shadowIndices(points, n, stride);
        int[] indices = mesh.indicesOrNull();
        int count = indices == null ? n : indices.length;
        if (cosine <= -1) return smooth(mesh, points, stride, shadow, indices, count);

        return CreaseNormals.generate(mesh, points, stride, shadow, indices, count, cosine - 1e-12, weighting);
    }

    private MeshData smooth(MeshData mesh, MemorySegment points, int stride, int[] shadow, int[] indices, int count) {
        double[] sums = new double[Math.multiplyExact(3, shadow.length)];
        boolean[] used = new boolean[shadow.length];
        for (int i = 0; i + 2 < count; i += 3) {
            int va = indices == null ? i : indices[i], vb = indices == null ? i+1 : indices[i+1],
                vc = indices == null ? i+2 : indices[i+2];
            int a = va*stride, b = vb*stride, c = vc*stride;
            double ux = (double)points.getAtIndex(JAVA_FLOAT, b)-points.getAtIndex(JAVA_FLOAT, a), uy = (double)points.getAtIndex(JAVA_FLOAT, b+1)-points.getAtIndex(JAVA_FLOAT, a+1), uz = (double)points.getAtIndex(JAVA_FLOAT, b+2)-points.getAtIndex(JAVA_FLOAT, a+2);
            double vx = (double)points.getAtIndex(JAVA_FLOAT, c)-points.getAtIndex(JAVA_FLOAT, a), vy = (double)points.getAtIndex(JAVA_FLOAT, c+1)-points.getAtIndex(JAVA_FLOAT, a+1), vz = (double)points.getAtIndex(JAVA_FLOAT, c+2)-points.getAtIndex(JAVA_FLOAT, a+2);
            double x = uy*vz-uz*vy, y = uz*vx-ux*vz, z = ux*vy-uy*vx;
            if (x == 0 && y == 0 && z == 0) continue;
            used[va] = used[vb] = used[vc] = true;
            if (weighting == NormalWeighting.AREA) {
                accumulate(sums, 3*shadow[va], x,y,z);
                accumulate(sums, 3*shadow[vb], x,y,z);
                accumulate(sums, 3*shadow[vc], x,y,z);
            } else {
                double length = Math.sqrt(x*x + y*y + z*z);
                double dot = ux*vx + uy*vy + uz*vz;
                double sa = weighting.cornerScale(length, dot);
                double sb = weighting.cornerScale(length, ux*ux + uy*uy + uz*uz - dot);
                double sc = weighting.cornerScale(length, vx*vx + vy*vy + vz*vz - dot);
                accumulate(sums, 3*shadow[va], sa*x, sa*y, sa*z);
                accumulate(sums, 3*shadow[vb], sb*x, sb*y, sb*z);
                accumulate(sums, 3*shadow[vc], sc*x, sc*y, sc*z);
            }
        }
        var normals = normals(mesh);
        for (int i = 0; i < shadow.length; i++) {
            int p = 3*shadow[i];
            if (shadow[i] == i) normalize(sums, p);
            if (used[i]) normals.set3f(i, (float)sums[p], (float)sums[p+1], (float)sums[p+2]);
            else normals.set3f(i, 0, 1, 0);
        }
        return mesh;
    }

    private static void normalize(double[] sums, int p) {
        double x = sums[p], y = sums[p+1], z = sums[p+2];
        double length = Math.sqrt(x*x + y*y + z*z);
        if (length > 0) {
            sums[p] = x/length;
            sums[p+1] = y/length;
            sums[p+2] = z/length;
        } else sums[p+1] = 1;
    }

    private static void accumulate(double[] sums, int p, double x, double y, double z) {
        sums[p] += x;
        sums[p+1] += y;
        sums[p+2] += z;
    }

    static VertexAttributeView normals(MeshData mesh) {
        var normals = mesh.has(AttributeSemantic.NORMAL, 0) ? mesh.attribute(AttributeSemantic.NORMAL, 0)
            : mesh.addAttribute(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3);
        if (normals.format().components() < 3 || normals.format().kind() != VertexFormat.ScalarKind.FLOAT)
            throw new IllegalStateException("NORMAL[0] requires at least three float components");
        return normals;
    }

    private static int[] shadowIndices(MemorySegment p, int count, int stride) {
        int capacity = Math.multiplyExact(Integer.highestOneBit(Math.max(1, count - 1)), 4);
        int[] table = new int[capacity];
        int[] shadow = new int[count];
        for (int i = 0; i < count; i++) {
            int off = i*stride;
            int x = Float.floatToIntBits(0f+p.getAtIndex(JAVA_FLOAT, off)), y = Float.floatToIntBits(0f+p.getAtIndex(JAVA_FLOAT, off+1)), z = Float.floatToIntBits(0f+p.getAtIndex(JAVA_FLOAT, off+2));
            int hash = x*0x9e3779b9 ^ Integer.rotateLeft(y*0x85ebca6b,11) ^ Integer.rotateLeft(z*0xc2b2ae35,22);
            int mask = table.length-1, slot = (hash ^ hash >>> 16) & mask;
            while (table[slot] != 0) {
                int other = (table[slot]-1)*stride;
                if (Float.floatToIntBits(0f+p.getAtIndex(JAVA_FLOAT, other)) == x && Float.floatToIntBits(0f+p.getAtIndex(JAVA_FLOAT, other+1)) == y
                    && Float.floatToIntBits(0f+p.getAtIndex(JAVA_FLOAT, other+2)) == z) break;
                slot = (slot+1) & mask;
            }
            if (table[slot] == 0) table[slot] = i+1;
            shadow[i] = table[slot]-1;
        }
        return shadow;
    }
}
