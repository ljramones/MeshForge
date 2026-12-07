package org.dynamisengine.meshforge.ops.optimize;

import java.util.Arrays;

/** Half-space rasterizer adapted from meshoptimizer v1.0, copyright Arseny Kapoulkine (MIT). */
final class OverdrawRasterizer {
    private static final int SIZE = 256;
    private final float[] depth = new float[2 * SIZE * SIZE];
    private final boolean[] covered = new boolean[depth.length];
    private long coveredCount;
    private long shadedCount;

    static MeshAnalyzers.Overdraw measure(int[] indices, float[] positions) {
        if (indices.length == 0) return new MeshAnalyzers.Overdraw(0, 0, 0);
        float[] min = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] max = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int i = 0; i < positions.length; i += 3) {
            for (int c = 0; c < 3; c++) {
                float v = positions[i + c];
                if (!Float.isFinite(v)) throw new IllegalArgumentException("Non-finite position at vertex " + i / 3);
                min[c] = Math.min(min[c], v);
                max[c] = Math.max(max[c], v);
            }
        }
        double extent = Math.max((double) max[0] - min[0],
            Math.max((double) max[1] - min[1], (double) max[2] - min[2]));
        if (extent == 0) return new MeshAnalyzers.Overdraw(0, 0, 0);
        float scale = SIZE / (float) extent;
        boolean wide = scale == 0 || !Float.isFinite(scale);
        float[] p = new float[positions.length];
        for (int i = 0; i < p.length; i += 3) {
            for (int c = 0; c < 3; c++) {
                p[i + c] = wide ? (float) (((double) positions[i + c] - min[c]) * SIZE / extent)
                                : (positions[i + c] - min[c]) * scale;
            }
        }
        var raster = new OverdrawRasterizer();
        for (int z = 0; z < 3; z++) {
            int x = (z + 2) % 3, y = (z + 1) % 3;
            Arrays.fill(raster.depth, 0);
            Arrays.fill(raster.covered, false);
            for (int i = 0; i < indices.length; i += 3) {
                int a = 3 * indices[i], b = 3 * indices[i + 1], c = 3 * indices[i + 2];
                raster.triangle(p[a + x], p[a + y], p[a + z], p[b + x], p[b + y], p[b + z], p[c + x], p[c + y], p[c + z]);
            }
        }
        double overdraw = raster.coveredCount == 0 ? 0 : (double) raster.shadedCount / raster.coveredCount;
        return new MeshAnalyzers.Overdraw(raster.coveredCount, raster.shadedCount, overdraw);
    }

    private static int fixed(float value) {
        return (int) (16 * value + 0.5f);
    }

    // Pixel centres lie at half-integers. Make the top and left edges inclusive.
    private static int edgeAt(int dx, int dy, int x, int y) {
        int bias = dy < 0 || dy == 0 && dx > 0 ? 0 : -1;
        return dx * y - dy * x + bias;
    }

    private void triangle(float ax, float ay, float az, float bx, float by, float bz, float cx, float cy, float cz) {
        float det = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
        float inverse = det == 0 ? 0 : 1 / det;
        float dzdx = ((bz - az) * (cy - ay) - (by - ay) * (cz - az)) * inverse;
        float dzdy = ((bx - ax) * (cz - az) - (bz - az) * (cx - ax)) * inverse;
        int x1 = fixed(ax), y1 = fixed(ay), x2 = fixed(bx), y2 = fixed(by), x3 = fixed(cx), y3 = fixed(cy);
        int face = 0;
        if (det > 0) {
            int oldX2 = x2;
            int oldY2 = y2;
            x2 = x3;
            y2 = y3;
            x3 = oldX2;
            y3 = oldY2;
            az = SIZE - az;
            dzdx = -dzdx;
            dzdy = -dzdy;
            face = 1;
        }
        int left = Math.max(0, (Math.min(x1, Math.min(x2, x3)) + 7) >> 4);
        int top = Math.max(0, (Math.min(y1, Math.min(y2, y3)) + 7) >> 4);
        int right = Math.min(SIZE, (Math.max(x1, Math.max(x2, x3)) + 7) >> 4);
        int bottom = Math.min(SIZE, (Math.max(y1, Math.max(y2, y3)) + 7) >> 4);
        int fx = (left << 4) + 8, fy = (top << 4) + 8;
        int dx12 = x1 - x2, dx23 = x2 - x3, dx31 = x3 - x1;
        int dy12 = y1 - y2, dy23 = y2 - y3, dy31 = y3 - y1;
        int row1 = edgeAt(dx12, dy12, fx - x1, fy - y1);
        int row2 = edgeAt(dx23, dy23, fx - x2, fy - y2);
        int row3 = edgeAt(dx31, dy31, fx - x3, fy - y3);
        float rowDepth = az + (dzdx * (fx - x1) + dzdy * (fy - y1)) * (1f / 16);
        for (int y = top; y < bottom; y++) {
            int e1 = row1, e2 = row2, e3 = row3;
            float z = rowDepth;
            for (int x = left; x < right; x++) {
                int pixel = 2 * (y * SIZE + x) + face;
                if ((e1 | e2 | e3) >= 0 && z >= depth[pixel]) {
                    if (!covered[pixel]) {
                        covered[pixel] = true;
                        coveredCount++;
                    }
                    depth[pixel] = z;
                    shadedCount++;
                }
                e1 -= dy12 << 4;
                e2 -= dy23 << 4;
                e3 -= dy31 << 4;
                z += dzdx;
            }
            row1 += dx12 << 4;
            row2 += dx23 << 4;
            row3 += dx31 << 4;
            rowDepth += dzdy;
        }
    }
}
