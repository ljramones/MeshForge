package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/** Area-weighted normals, shared across exact position matches within the angle threshold. */
public final class RecalculateNormalsOp implements MeshOp {
    private final double cosine;

    public RecalculateNormalsOp(float angleThresholdDeg) {
        cosine = Math.cos(Math.toRadians(Math.clamp(angleThresholdDeg, 0, 180)));
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        int n = mesh.vertexCount(), stride = position.format().components();
        float[] points = position.rawFloatArrayOrNull();
        if (points == null) {
            stride = 3;
            points = new float[Math.multiplyExact(3, n)];
            for (int v = 0; v < n; v++)
                for (int k = 0; k < 3; k++) points[3*v+k] = position.getFloat(v,k);
        }
        int[] shadow = shadowIndices(points, n, stride);
        int[] indices = mesh.indicesOrNull();
        int count = indices == null ? n : indices.length;
        if (cosine <= -1) return smooth(mesh, points, stride, shadow, indices, count);

        int[] corners = new int[count], heads = new int[n];
        int[] next = new int[count + 1];
        double[] directions = new double[Math.multiplyExact(count + 1, 3)];
        double[] sums = new double[directions.length];
        int groups = 0;
        for (int i = 0; i + 2 < count; i += 3) {
            int a = stride * (indices == null ? i : indices[i]);
            int b = stride * (indices == null ? i+1 : indices[i+1]);
            int c = stride * (indices == null ? i+2 : indices[i+2]);
            double ux = (double)points[b]-points[a], uy = (double)points[b+1]-points[a+1], uz = (double)points[b+2]-points[a+2];
            double vx = (double)points[c]-points[a], vy = (double)points[c+1]-points[a+1], vz = (double)points[c+2]-points[a+2];
            double x = uy*vz-uz*vy, y = uz*vx-ux*vz, z = ux*vy-uy*vx;
            double length = Math.sqrt(x*x + y*y + z*z);
            if (length == 0) continue;
            double nx = x/length, ny = y/length, nz = z/length;
            for (int k = i; k < i+3; k++) {
                int v = shadow[indices == null ? k : indices[k]], g = heads[v];
                while (g != 0 && directions[3*g]*nx + directions[3*g+1]*ny + directions[3*g+2]*nz < cosine - 1e-12)
                    g = next[g];
                if (g == 0) {
                    g = ++groups;
                    next[g] = heads[v];
                    heads[v] = g;
                    directions[3*g] = nx;
                    directions[3*g+1] = ny;
                    directions[3*g+2] = nz;
                }
                sums[3*g] += x;
                sums[3*g+1] += y;
                sums[3*g+2] += z;
                corners[k] = g;
            }
        }
        for (int g = 1; g <= groups; g++) normalize(sums, 3*g);
        var result = CornerGroups.split(mesh, corners);
        var normals = normals(result);
        for (int v = 0; v < result.vertexCount(); v++) normals.set3f(v, 0, 1, 0);
        int[] output = result.indicesOrNull();
        for (int i = 0; i < count; i++) {
            int g = corners[i]*3;
            if (g != 0) normals.set3f(output == null ? i : output[i], (float)sums[g], (float)sums[g+1], (float)sums[g+2]);
        }
        return result;
    }

    private static MeshData smooth(MeshData mesh, float[] points, int stride, int[] shadow, int[] indices, int count) {
        double[] sums = new double[Math.multiplyExact(3, shadow.length)];
        boolean[] used = new boolean[shadow.length];
        for (int i = 0; i + 2 < count; i += 3) {
            int va = indices == null ? i : indices[i], vb = indices == null ? i+1 : indices[i+1],
                vc = indices == null ? i+2 : indices[i+2];
            int a = va*stride, b = vb*stride, c = vc*stride;
            double ux = (double)points[b]-points[a], uy = (double)points[b+1]-points[a+1], uz = (double)points[b+2]-points[a+2];
            double vx = (double)points[c]-points[a], vy = (double)points[c+1]-points[a+1], vz = (double)points[c+2]-points[a+2];
            double x = uy*vz-uz*vy, y = uz*vx-ux*vz, z = ux*vy-uy*vx;
            if (x == 0 && y == 0 && z == 0) continue;
            used[va] = used[vb] = used[vc] = true;
            accumulate(sums, 3*shadow[va], x,y,z);
            accumulate(sums, 3*shadow[vb], x,y,z);
            accumulate(sums, 3*shadow[vc], x,y,z);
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

    private static VertexAttributeView normals(MeshData mesh) {
        var normals = mesh.has(AttributeSemantic.NORMAL, 0) ? mesh.attribute(AttributeSemantic.NORMAL, 0)
            : mesh.addAttribute(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3);
        if (normals.format().components() < 3 || normals.rawFloatArrayOrNull() == null)
            throw new IllegalStateException("NORMAL[0] requires at least three float components");
        return normals;
    }

    private static int[] shadowIndices(float[] p, int count, int stride) {
        int capacity = Math.multiplyExact(Integer.highestOneBit(Math.max(1, count - 1)), 4);
        int[] table = new int[capacity];
        int[] shadow = new int[count];
        for (int i = 0; i < count; i++) {
            int off = i*stride;
            int x = Float.floatToIntBits(0f+p[off]), y = Float.floatToIntBits(0f+p[off+1]), z = Float.floatToIntBits(0f+p[off+2]);
            int hash = x*0x9e3779b9 ^ Integer.rotateLeft(y*0x85ebca6b,11) ^ Integer.rotateLeft(z*0xc2b2ae35,22);
            int mask = table.length-1, slot = (hash ^ hash >>> 16) & mask;
            while (table[slot] != 0) {
                int other = (table[slot]-1)*stride;
                if (Float.floatToIntBits(0f+p[other]) == x && Float.floatToIntBits(0f+p[other+1]) == y
                    && Float.floatToIntBits(0f+p[other+2]) == z) break;
                slot = (slot+1) & mask;
            }
            if (table[slot] == 0) table[slot] = i+1;
            shadow[i] = table[slot]-1;
        }
        return shadow;
    }
}
