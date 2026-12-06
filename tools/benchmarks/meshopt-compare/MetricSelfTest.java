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
        near(0.5 / Math.sqrt(2), translated.max(), 1e-6);
        near(0.5 / Math.sqrt(2), translated.rms(), 1e-6);
        if (SurfaceMetrics.newBoundaryEdges(source, source) != 0
                || SurfaceMetrics.newBoundaryEdges(source, new SurfaceMetrics.Surface(positions, new int[]{0,1,2}, normals, uv)) != 1)
            throw new AssertionError("opened diagonal");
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
        System.out.println("Surface distance, attribute deviation, cracks and CRC32C passed.");
    }
}
