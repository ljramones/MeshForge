package org.dynamisengine.meshforge.ops.generate;

import java.nio.FloatBuffer;
import java.util.List;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.bounds.*;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.*;
import org.dynamisengine.vectrix.core.Vector4f;
import org.dynamisengine.vectrix.geometry.BoundingVolumesf;

/** Encloses the bind mesh, all permitted morph combinations, and mesh-local pose envelopes. */
public final class DeformingBoundsOp implements MeshOp {
    private static final MorphWeightRange UNIT = new MorphWeightRange(0, 1);
    private final List<MorphWeightRange> ranges;
    private final List<Aabbf> envelopes;

    public DeformingBoundsOp(List<MorphWeightRange> ranges, List<Aabbf> poseEnvelopes) {
        this.ranges = List.copyOf(ranges);
        this.envelopes = List.copyOf(poseEnvelopes);
        for (var b : envelopes) {
            if (!ordered(b.minX(), b.maxX()) || !ordered(b.minY(), b.maxY()) || !ordered(b.minZ(), b.maxZ()))
                throw new IllegalArgumentException("Invalid pose envelope " + b);
        }
    }

    private static boolean ordered(float lo, float hi) {
        return Float.isFinite(lo) && Float.isFinite(hi) && lo <= hi;
    }

    @Override
    public String identity() {
        return getClass().getName() + "(ranges=" + ranges + ",poses=" + envelopes + ")";
    }

    @Override
    public MeshData apply(MeshData mesh, MeshContext context) {
        int count = mesh.morphTargets().size();
        if (!ranges.isEmpty() && ranges.size() != count)
            throw new IllegalArgumentException("Supply one weight range per morph target");
        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        float[] xyz = position.rawFloatArrayOrNull();
        int stride = position.format().components();
        if (xyz == null || stride < 3) throw new IllegalArgumentException("Expected float XYZ positions");
        FloatBuffer[] deltas = new FloatBuffer[count];
        MorphWeightRange[] limits = new MorphWeightRange[count];
        for (int t = 0; t < count; t++) {
            deltas[t] = mesh.morphTargets().get(t).positionView();
            limits[t] = ranges.isEmpty() ? UNIT : ranges.get(t);
        }
        int n = mesh.vertexCount();
        if (n == 0 && envelopes.isEmpty()) {
            mesh.setBounds(null);
            return mesh;
        }
        Fit fit = new Fit();
        // Use exact corners for small shapes. Bound the temporary point cloud independently
        // of target count before falling back to the directional certificate.
        boolean sampled = n > 0 && count > 3 && (count >= 12 || ((long)n << count) > 1_000_000);
        if (sampled) {
            fit.sampleDirections(xyz, stride, n, deltas, limits, envelopes.size());
        } else {
            int poses = count == 0 ? 0 : 1 << count;
            fit.points = new float[Math.multiplyExact(3, Math.addExact(Math.multiplyExact(n, 1 + poses),
                Math.multiplyExact(8, envelopes.size())))];
            for (int v = 0; v < n; v++) {
                int p = v * stride;
                fit.point(xyz[p], xyz[p+1], xyz[p+2]);
                for (int mask = 0; mask < poses; mask++) {
                    double x = xyz[p], y = xyz[p+1], z = xyz[p+2];
                    for (int t = 0; t < count; t++) {
                        double w = (mask & (1 << t)) == 0 ? limits[t].min() : limits[t].max();
                        x += w * deltas[t].get(3*v);
                        y += w * deltas[t].get(3*v+1);
                        z += w * deltas[t].get(3*v+2);
                    }
                    fit.point(x, y, z);
                }
            }
        }
        for (var box : envelopes) {
            for (int mask = 0; mask < 8; mask++)
                fit.point((mask&1) == 0 ? box.minX() : box.maxX(), (mask&2) == 0 ? box.minY() : box.maxY(),
                    (mask&4) == 0 ? box.minZ() : box.maxZ());
        }
        mesh.setBounds(fit.bounds(sampled));
        return mesh;
    }

    private static final class Fit {
        // A unit direction scaled to a cube face has two coordinates in [-1,1].
        // Rounding both to this grid moves it by at most sqrt(2)/12. Normalizing
        // along that segment has speed <= 1, so the same bound holds in radians.
        static final int GRID = 12;
        float[] points;
        int used;
        double rounding;
        double minX = Double.POSITIVE_INFINITY, minY = minX, minZ = minX;
        double maxX = Double.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;

        void point(double x, double y, double z) {
            float fx = (float)x, fy = (float)y, fz = (float)z;
            if (!Float.isFinite(fx) || !Float.isFinite(fy) || !Float.isFinite(fz))
                throw new IllegalArgumentException("Bounds require finite representable points");
            points[used++] = fx; points[used++] = fy; points[used++] = fz;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
            double dx = fx-x, dy = fy-y, dz = fz-z;
            rounding = Math.max(rounding, dx*dx + dy*dy + dz*dz);
        }

        // For many independent targets, avoid enumerating 2^targets poses. For
        // each direction, linearity gives the furthest reachable point by choosing
        // each weight endpoint from the sign of its delta projection.
        void sampleDirections(float[] xyz, int stride, int n, FloatBuffer[] deltas, MorphWeightRange[] limits,
                              int envelopeCount) {
            int directions = 24*GRID*GRID + 2;
            points = new float[Math.multiplyExact(3, Math.addExact(directions, Math.multiplyExact(8, envelopeCount)))];
            for (int i = -GRID; i <= GRID; i++) for (int j = -GRID; j <= GRID; j++)
                for (int k = -GRID; k <= GRID; k++) {
                    if (Math.max(Math.abs(i), Math.max(Math.abs(j), Math.abs(k))) != GRID) continue;
                    double best = Double.NEGATIVE_INFINITY, bx = 0, by = 0, bz = 0;
                    for (int v = 0; v < n; v++) {
                        int p = stride*v;
                        double x = xyz[p], y = xyz[p+1], z = xyz[p+2];
                        double base = i*x + j*y + k*z;
                        if (base > best) { best = base; bx = x; by = y; bz = z; }
                        for (int t = 0; t < limits.length; t++) {
                            double dx = deltas[t].get(3*v), dy = deltas[t].get(3*v+1), dz = deltas[t].get(3*v+2);
                            double w = i*dx + j*dy + k*dz > 0 ? limits[t].max() : limits[t].min();
                            x += w*dx; y += w*dy; z += w*dz;
                        }
                        double projection = i*x + j*y + k*z;
                        if (!Double.isFinite(projection)) throw new IllegalArgumentException("Nonfinite morph point");
                        if (projection > best) { best = projection; bx = x; by = y; bz = z; }
                    }
                    point(bx, by, bz);
                }
        }

        Boundsf bounds(boolean sampled) {
            var center = welzlCenter();
            double maxDistanceSquared = 0;
            for (int p = 0; p < used; p += 3) {
                double x = (double)points[p] - center.x, y = (double)points[p+1] - center.y, z = (double)points[p+2] - center.z;
                maxDistanceSquared = Math.max(maxDistanceSquared, x*x + y*y + z*z);
            }
            double radius = Math.sqrt(maxDistanceSquared) + Math.sqrt(rounding);
            // Every true extremum projects onto a sampled direction by >= cos(angle)*distance.
            if (sampled) radius /= StrictMath.cos(StrictMath.sqrt(2) / GRID);
            return new Boundsf(new Aabbf(-up(-minX), -up(-minY), -up(-minZ), up(maxX), up(maxY), up(maxZ)),
                new Spheref(center.x, center.y, center.z, up(radius)));
        }

        private Vector4f welzlCenter() {
            double span = Math.max(maxX-minX, Math.max(maxY-minY, maxZ-minZ));
            if (span == 0) return new Vector4f(points[0], points[1], points[2], 0);
            if (span >= 1) return BoundingVolumesf.minimalSphere(points, used/3, new Vector4f());
            // Unit-scale coordinates keep tiny meshes above Vectrix's absolute distance tolerance.
            double scale = Math.scalb(1.0, -Math.getExponent(span));
            float[] local = new float[used];
            for (int p = 0; p < used; p += 3) {
                local[p] = (float)((points[p]-minX)*scale);
                local[p+1] = (float)((points[p+1]-minY)*scale);
                local[p+2] = (float)((points[p+2]-minZ)*scale);
            }
            var s = BoundingVolumesf.minimalSphere(local, used/3, new Vector4f());
            return s.set((float)(minX+s.x/scale), (float)(minY+s.y/scale), (float)(minZ+s.z/scale), 0);
        }

        private static float up(double value) {
            float f = (float)value;
            return f < value ? Math.nextUp(f) : f;
        }
    }
}
