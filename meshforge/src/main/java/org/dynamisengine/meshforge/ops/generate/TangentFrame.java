package org.dynamisengine.meshforge.ops.generate;

/** Operations on the direction of a tangent. The fourth component stores handedness separately. */
final class TangentFrame {
    private TangentFrame() {}

    static void write(float[] out, int offset, double nx, double ny, double nz, double x, double y, double z) {
        if (!project(out, offset, nx, ny, nz, x, y, z)) perpendicular(out, offset, nx, ny, nz);
    }

    static boolean project(float[] out, int offset, double nx, double ny, double nz, double x, double y, double z) {
        double normalSq = nx * nx + ny * ny + nz * nz;
        double inputSq = x * x + y * y + z * z;
        double along = normalSq == 0 ? 0 : (nx * x + ny * y + nz * z) / normalSq;
        x -= nx * along;
        y -= ny * along;
        z -= nz * along;
        double lengthSq = x * x + y * y + z * z;
        // A parallel pair can leave roundoff after projection, especially for non-unit normals.
        if (!(lengthSq > 1e-24 * inputSq)) return false;
        storeUnit(out, offset, x, y, z, lengthSq);
        return true;
    }

    static void perpendicular(float[] out, int offset, double nx, double ny, double nz) {
        double x, y, z;
        if (nx == 0 && ny == 0 && nz == 0) {
            x = 1; y = 0; z = 0;
        } else if (Math.abs(nx) <= Math.min(Math.abs(ny), Math.abs(nz))) {
            x = 0; y = nz; z = -ny;
        } else if (Math.abs(ny) <= Math.abs(nz)) {
            x = -nz; y = 0; z = nx;
        } else {
            x = ny; y = -nx; z = 0;
        }
        storeUnit(out, offset, x, y, z, x*x + y*y + z*z);
    }

    private static void storeUnit(float[] out, int offset, double x, double y, double z, double lengthSq) {
        double inverse = 1 / Math.sqrt(lengthSq);
        out[offset] = (float) (x * inverse);
        out[offset + 1] = (float) (y * inverse);
        out[offset + 2] = (float) (z * inverse);
    }
}
