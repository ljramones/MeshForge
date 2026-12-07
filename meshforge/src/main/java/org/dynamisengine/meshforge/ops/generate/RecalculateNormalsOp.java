package org.dynamisengine.meshforge.ops.generate;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import java.util.concurrent.Executor;
import org.dynamisengine.meshforge.ops.parallel.MeshRegions;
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
        if (cosine <= -1 || count / 3 >= MeshRegions.THRESHOLD && singleSmoothingCone(mesh, points, stride, indices, context.executor())) {
            return smooth(mesh, points, stride, shadow, indices, count, context.executor());
        }

        return CreaseNormals.generate(mesh, points, stride, shadow, indices, count, cosine - 1e-12, weighting, context.executor());
    }

    /**
     * If all face normals fit in a cone of half the crease angle, every pair passes the crease
     * test. The smooth kernel then performs the identical ordered sums without building groups.
     * Reject near-boundary cases conservatively. Curved meshes can reject on the first outlier.
     */
    private boolean singleSmoothingCone(MeshData mesh, float[] points, int stride, int[] indices, Executor executor) {
        double threshold = (1 + cosine) * 0.5 + 32 * Math.ulp(1.0);
        double[] axis = new double[3];
        // Reject folded input before dispatch. A degenerate prefix simply uses the general path.
        int prefix = 64;
        if (!insideCone(points, stride, indices, 0, prefix, axis, threshold)
            || axis[0] == 0 && axis[1] == 0 && axis[2] == 0) return false;
        // A folded surface can start with a flat patch. Sample across it before scheduling
        // the full proof. Passing these samples alone is never enough to select smooth normals.
        int faceCount = (indices == null ? mesh.vertexCount() : indices.length) / 3;
        for (int i = 1; i <= 8; i++) {
            int face = (int) ((long) i * (faceCount - 1) / 8);
            if (!insideCone(points, stride, indices, face, face + 1, axis, threshold)) return false;
        }
        var draws = MeshRegions.faces(mesh);
        var matches = new java.util.concurrent.atomic.AtomicBoolean(true);
        MeshRegions.run(executor, draws.count(), r -> {
            if (matches.get() && !insideCone(points, stride, indices, Math.max(prefix, draws.start(r)),
                                              draws.end(r), axis, threshold)) matches.set(false);
        });
        return matches.get();
    }

    private static boolean insideCone(float[] points, int stride, int[] indices, int first, int end,
                                      double[] axis, double halfCosineSquared) {
        double sx = axis[0], sy = axis[1], sz = axis[2];
        boolean seeded = sx != 0 || sy != 0 || sz != 0;
        for (int f = first; f < end; f++) {
            int k = 3 * f;
            int a = (indices == null ? k : indices[k]) * stride;
            int b = (indices == null ? k + 1 : indices[k + 1]) * stride;
            int c = (indices == null ? k + 2 : indices[k + 2]) * stride;
            double ux = (double) points[b] - points[a], uy = (double) points[b+1] - points[a+1], uz = (double) points[b+2] - points[a+2];
            double vx = (double) points[c] - points[a], vy = (double) points[c+1] - points[a+1], vz = (double) points[c+2] - points[a+2];
            double x = uy*vz - uz*vy, y = uz*vx - ux*vz, z = ux*vy - uy*vx;
            double lengthSquared = x*x + y*y + z*z;
            if (lengthSquared == 0) continue;
            if (!Double.isFinite(lengthSquared)) return false;
            if (!seeded) {
                double length = Math.sqrt(lengthSquared);
                axis[0] = sx = x / length;
                axis[1] = sy = y / length;
                axis[2] = sz = z / length;
                seeded = true;
            } else {
                double projection = x*sx + y*sy + z*sz;
                if (!(projection > 0 && projection*projection >= halfCosineSquared * lengthSquared)) return false;
            }
        }
        return true;
    }

    private MeshData smooth(MeshData mesh, float[] points, int stride, int[] shadow, int[] indices, int count, Executor executor) {
        double[] sums = new double[Math.multiplyExact(3, shadow.length)];
        boolean[] used = new boolean[shadow.length];
        // Area weights need only a cross product. Streaming the sums avoids routing whole
        // triangles to several owners; normalize their independent positions in parallel.
        var owners = weighting == NormalWeighting.AREA ? null : new VertexFaceRanges.Owners(mesh, shadow);
        var draws = MeshRegions.faces(mesh);
        if (owners == null || owners.count == 1 || MeshRegions.singleWorker(executor)) {
            for (int r = 0; r < draws.count(); r++)
                sumFaces(points, stride, shadow, indices, sums, used, null, draws.start(r), draws.end(r), -1, owners);
        } else {
            var incident = new VertexFaceRanges(shadow, indices, count, owners, draws);
            MeshRegions.run(executor, owners.count, r ->
                sumFaces(points, stride, shadow, indices, sums, used, incident.faces(r), 0, incident.sizes[r], r, owners));
        }
        var normals = normals(mesh);
        int blocks = MeshRegions.vertexBlocks(shadow.length);
        if (weighting == NormalWeighting.AREA && blocks > 1) {
            MeshRegions.run(executor, blocks, r -> {
                int start = r * MeshRegions.BLOCK;
                int end = start + Math.min(MeshRegions.BLOCK, shadow.length - start);
                for (int v = start; v < end; v++) if (shadow[v] == v) normalize(sums, 3 * v);
            });
            MeshRegions.run(executor, blocks, r -> {
                int start = r * MeshRegions.BLOCK;
                int end = start + Math.min(MeshRegions.BLOCK, shadow.length - start);
                for (int v = start; v < end; v++) writeNormal(normals, v, sums, 3 * shadow[v], used[v]);
            });
        } else {
            for (int v = 0; v < shadow.length; v++) {
                int p = 3 * shadow[v];
                if (shadow[v] == v) normalize(sums, p);
                writeNormal(normals, v, sums, p, used[v]);
            }
        }
        return mesh;
    }

    private static void writeNormal(VertexAttributeView normals, int v, double[] sums, int p, boolean used) {
        if (used) normals.set3f(v, (float) sums[p], (float) sums[p + 1], (float) sums[p + 2]);
        else normals.set3f(v, 0, 1, 0);
    }

    private void sumFaces(float[] points, int stride, int[] shadow, int[] indices, double[] sums,
                          boolean[] used, int[] faces, int first, int end, int region, VertexFaceRanges.Owners owners) {
        for (int f = first; f < end; f++) {
            int i = faces == null ? 3 * f : faces[f];
            int va = indices == null ? i : indices[i], vb = indices == null ? i+1 : indices[i+1],
                vc = indices == null ? i+2 : indices[i+2];
            int a = va*stride, b = vb*stride, c = vc*stride;
            double ux = (double)points[b]-points[a], uy = (double)points[b+1]-points[a+1], uz = (double)points[b+2]-points[a+2];
            double vx = (double)points[c]-points[a], vy = (double)points[c+1]-points[a+1], vz = (double)points[c+2]-points[a+2];
            double x = uy*vz-uz*vy, y = uz*vx-ux*vz, z = ux*vy-uy*vx;
            if (x == 0 && y == 0 && z == 0) continue;
            if (weighting == NormalWeighting.AREA) {
                used[va] = used[vb] = used[vc] = true;
                accumulate(sums, 3*shadow[va], x,y,z);
                accumulate(sums, 3*shadow[vb], x,y,z);
                accumulate(sums, 3*shadow[vc], x,y,z);
            } else {
                boolean ownA = region < 0 || owners.region(shadow[va]) == region;
                boolean ownB = region < 0 || owners.region(shadow[vb]) == region;
                boolean ownC = region < 0 || owners.region(shadow[vc]) == region;
                if (ownA) used[va] = true;
                if (ownB) used[vb] = true;
                if (ownC) used[vc] = true;
                double length = Math.sqrt(x*x + y*y + z*z);
                double dot = ux*vx + uy*vy + uz*vz;
                double sa = weighting.cornerScale(length, dot);
                double sb = weighting.cornerScale(length, ux*ux + uy*uy + uz*uz - dot);
                double sc = weighting.cornerScale(length, vx*vx + vy*vy + vz*vz - dot);
                if (ownA) accumulate(sums, 3*shadow[va], sa*x, sa*y, sa*z);
                if (ownB) accumulate(sums, 3*shadow[vb], sb*x, sb*y, sb*z);
                if (ownC) accumulate(sums, 3*shadow[vc], sc*x, sc*y, sc*z);
            }
        }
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
