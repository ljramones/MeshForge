/** Standalone tests for the comparison harness. Run through run.sh self-test. */
public class MetricSelfTest {
    private static void near(double expected, double actual, double tolerance) {
        if (!(Math.abs(expected - actual) <= tolerance))
            throw new AssertionError("expected " + expected + ", got " + actual);
    }

    public static void main(String[] args) {
        float[] positions = {0,0,0, 1,0,0, 1,1,0, 0,1,0};
        int[] indices = {0,1,2, 0,2,3};
        float[] normals = {0,0,1, 0,0,1, 0,0,1, 0,0,1};
        float[] uv = {0,0, 1,0, 1,1, 0,1};
        var source = new SurfaceMetrics.Surface(positions, indices, normals, uv);
        var same = SurfaceMetrics.measure(source, source);
        near(0, same.max(), 1e-15);
        near(0, same.rms(), 1e-15);
        near(0, same.uvRms(), 1e-12);
        near(0, same.normalDegreesRms(), 1e-8);
        float[] moved = positions.clone();
        for (int i = 2; i < moved.length; i += 3) moved[i] += 0.5f;
        var translated = SurfaceMetrics.measure(source, new SurfaceMetrics.Surface(moved, indices, normals, uv));
        double expectedDistance = 0.5 / Math.sqrt(2);
        near(expectedDistance, translated.max(), expectedDistance * 1e-6);
        near(expectedDistance, translated.rms(), expectedDistance * 1e-6);
        if (SurfaceMetrics.newBoundaryEdges(source, source) != 0
                || SurfaceMetrics.newBoundaryEdges(source, new SurfaceMetrics.Surface(positions, new int[]{0,1,2}, normals, uv)) != 1)
            throw new AssertionError("opened diagonal");
        var threeFacesOnDiagonal = new SurfaceMetrics.Surface(positions, new int[]{0,1,2, 0,2,3, 0,1,2}, normals, uv);
        if (SurfaceMetrics.edgeChanges(source, threeFacesOnDiagonal).newNonManifold() != 1
                || SurfaceMetrics.edgeChanges(threeFacesOnDiagonal, threeFacesOnDiagonal).newNonManifold() != 0)
            throw new AssertionError("incidence three on the diagonal");
        int[] changed = indices.clone();
        changed[0] ^= 1;
        if (SurfaceMetrics.crc(source) == SurfaceMetrics.crc(new SurfaceMetrics.Surface(positions, changed, normals, uv)))
            throw new AssertionError("changed index byte");
        float[] shifted = uv.clone();
        for (int i = 0; i < shifted.length; i += 2) shifted[i] += 0.25f;
        var attrs = new SurfaceMetrics.Surface(positions, indices, new float[]{0,1,0,0,1,0,0,1,0,0,1,0}, shifted);
        var difference = SurfaceMetrics.measure(source, attrs);
        near(90, difference.normalDegreesRms(), 1e-6);
        near(0.25, difference.uvRms(), 1e-6);
        if (SurfaceMetrics.crc(source) == SurfaceMetrics.crc(attrs)) throw new AssertionError("changed vertex bytes");
        checkBvh();
        // Duplicate UV-seam vertices and a different vertex ordering describe the same surface.
        var split = new SurfaceMetrics.Surface(new float[]{1,1,0, 0,1,0, 0,0,0, 1,1,0, 1,0,0, 0,0,0},
            new int[]{5,4,3, 2,0,1},null,null);
        if (SurfaceMetrics.newBoundaryEdges(source,split) != 0)
            throw new AssertionError("a vertex renumbering or UV split created a crack");
        System.out.printf(java.util.Locale.ROOT,
            "Self max=%.12g RMS=%.12g; translated max=%.12g RMS=%.12g (expected %.12g)%n",
            same.max(), same.rms(), translated.max(), translated.rms(), expectedDistance);
        System.out.printf(java.util.Locale.ROOT, "Normal RMS=%.6f degrees; UV RMS=%.6f%n",
            difference.normalDegreesRms(), difference.uvRms());
        System.out.printf("CRC32C original=%08x, changed index=%08x, changed attributes=%08x%n",
            SurfaceMetrics.crc(source), SurfaceMetrics.crc(new SurfaceMetrics.Surface(positions, changed, normals, uv)),
            SurfaceMetrics.crc(attrs));
        System.out.println("Boundary checks passed: one opened diagonal, zero new edges on a renumbered UV seam.");
        System.out.println("BVH face, edge and degenerate-triangle queries passed.");
    }

    private static void checkBvh() {
        // More than one leaf, with the triangles deliberately out of spatial order.
        int triangles = 32;
        float[] positions = new float[9*triangles];
        int[] indices = new int[3*triangles];
        for (int t=0; t<triangles; ++t) {
            int x=3*((t*13)%triangles);
            int p=9*t;
            positions[p]=x;
            positions[p+3]=x+1;
            positions[p+6]=x;
            positions[p+7]=1;
            for (int c=0; c<3; ++c) indices[3*t+c]=3*t+c;
        }
        var tree = new TriangleBvh(new SurfaceMetrics.Surface(positions,indices,null,null));
        var hit = new TriangleBvh.Hit();
        for (int t=0; t<triangles; ++t) {
            double x=positions[9*t];
            tree.nearest(x+0.25,0.5,2,hit);
            if (hit.triangle!=t) throw new AssertionError("wrong BVH leaf for triangle " + t);
            near(4,hit.squared,1e-12);
            near(0.25,hit.u,1e-12);
            near(0.5,hit.v,1e-12);
            tree.nearest(x+0.75,0.75,0,hit);
            near(0.125,hit.squared,1e-12);
        }
        var flat = new SurfaceMetrics.Surface(new float[]{0,0,0, 0,0,0, 2,0,0},
            new int[]{0,1,2},null,null);
        new TriangleBvh(flat).nearest(1,1,0,hit);
        near(1,hit.squared,1e-12);
    }
}
