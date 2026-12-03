package org.dynamisengine.meshforge.core.bounds;

/** Meshoptimizer-style enclosing sphere and conservative backface cone. */
public record MeshletCullBounds(float centerX, float centerY, float centerZ, float radius,
                               float apexX, float apexY, float apexZ,
                               float axisX, float axisY, float axisZ, float cutoff) {
    public MeshletCullBounds {
        if (!Float.isFinite(centerX) || !Float.isFinite(centerY) || !Float.isFinite(centerZ)
            || !Float.isFinite(radius) || radius < 0 || !Float.isFinite(apexX) || !Float.isFinite(apexY)
            || !Float.isFinite(apexZ) || !Float.isFinite(axisX) || !Float.isFinite(axisY)
            || !Float.isFinite(axisZ) || !(cutoff >= 0 && cutoff <= 1)) {
            throw new IllegalArgumentException("Invalid meshlet sphere or cone");
        }
    }

    public static final int FLOATS = 11;

    public void write(java.nio.FloatBuffer target) {
        target.put(centerX).put(centerY).put(centerZ).put(radius);
        target.put(apexX).put(apexY).put(apexZ);
        target.put(axisX).put(axisY).put(axisZ).put(cutoff);
    }

    public static MeshletCullBounds read(java.nio.FloatBuffer source) {
        return new MeshletCullBounds(source.get(), source.get(), source.get(), source.get(),
            source.get(), source.get(), source.get(), source.get(), source.get(), source.get(), source.get());
    }

    /** Direction points from the camera toward the mesh. A cutoff of one disables cone rejection. */
    public boolean rejectsDirection(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return cutoff < 1 && length > 0 && x * axisX + y * axisY + z * axisZ >= cutoff * length;
    }

    public boolean rejectsCamera(float x, float y, float z) {
        return rejectsDirection((double) apexX - x, (double) apexY - y, (double) apexZ - z);
    }

    /** Recover a conservative apex when importing an older axis and minimum face cosine. */
    public static MeshletCullBounds fromLegacyCone(Aabbf bounds, float x, float y, float z, float cosine) {
        var sphere = fromAabb(bounds);
        double length = Math.sqrt((double)x*x + (double)y*y + (double)z*z);
        if (!(cosine > 0.1f && cosine <= 1 && length > 0 && Double.isFinite(length))) return sphere;
        x /= length; y /= length; z /= length;
        double shift = sphere.radius / (double)cosine;
        return new MeshletCullBounds(sphere.centerX, sphere.centerY, sphere.centerZ, sphere.radius,
            (float)(sphere.centerX - shift*x), (float)(sphere.centerY - shift*y), (float)(sphere.centerZ - shift*z),
            x, y, z, (float)Math.sqrt(1 - (double)cosine*cosine));
    }

    /** Enclosing sphere and disabled cone for AABB-only legacy data. */
    public static MeshletCullBounds fromAabb(Aabbf b) {
        float x = b.minX() * .5f + b.maxX() * .5f;
        float y = b.minY() * .5f + b.maxY() * .5f;
        float z = b.minZ() * .5f + b.maxZ() * .5f;
        double dx = Math.max(x - (double)b.minX(), (double)b.maxX() - x);
        double dy = Math.max(y - (double)b.minY(), (double)b.maxY() - y);
        double dz = Math.max(z - (double)b.minZ(), (double)b.maxZ() - z);
        float radius = (float)Math.sqrt(dx*dx + dy*dy + dz*dz);
        return new MeshletCullBounds(x, y, z, radius, x, y, z, 0, 0, 0, 1);
    }
}
