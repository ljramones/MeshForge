import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.bounds.*;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.*;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.meshoptimizer.*;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.lwjgl.util.meshoptimizer.MeshOptimizer.meshopt_computeSphereBounds;

/** Independent enumeration of the input extrema for both fits. Spheres and skin streams
 * also produce TOOL-2 checksums. The native library is needed only by this comparison. */
public final class SphereCompare {
    public static void main(String[] files) throws Exception {
        boolean withPoses = files.length == 0 || !files[0].equals("--geometry");
        for (int index = withPoses ? 0 : 1; index < files.length; index++) {
            String file = files[index];
            Path path = Path.of(file);
            var mesh = MeshLoaders.defaults().load(path);
            List<Aabbf> boxes = List.of();
            if (withPoses && mesh.has(WEIGHTS, 0)) {
                // Pose matrices/envelopes use the source mesh's local axes.
                mesh = new GltfMeshLoader().loadMeshes(path, MeshLoadOptions.defaults()).getFirst();
                boxes = KhronosSkinPoseTest.check(path);
                for (var op : List.of(Ops.skinWeightsU8(), Ops.skinWeightsFloat())) {
                    var output = MeshPipeline.run(mesh, op);
                    var crc = new CRC32C();
                    for (int j : output.attribute(JOINTS,0).rawIntArrayOrNull()) word(crc, j);
                    for (float w : output.attribute(WEIGHTS,0).rawFloatArrayOrNull()) word(crc, Float.floatToRawIntBits(w));
                    System.out.printf("%s %s crc32c=%08x%n", path.getFileName(), op.identity(), crc.getValue());
                }
            }
            compare(path, mesh, boxes);
        }
    }

    private static void compare(Path path, MeshData mesh, List<Aabbf> boxes) {
        int targets = mesh.morphTargets().size();
        if (targets > 12) throw new IllegalArgumentException("Exhaustive comparison supports up to 12 targets");
        int combinations = 1 << targets;
        var xyz = mesh.attribute(POSITION,0);
        int count = Math.addExact(Math.multiplyExact(mesh.vertexCount(), combinations), 8*boxes.size());
        var points = MemoryUtil.memAllocFloat(Math.multiplyExact(3, count));
        try (var reference = MeshoptBounds.calloc()) {
            var deltas = mesh.morphTargets().stream().map(t -> t.positionView()).toList();
            for (int mask = 0; mask < combinations; mask++) for (int v = 0; v < mesh.vertexCount(); v++) {
                for (int c = 0; c < 3; c++) {
                    double value = xyz.getFloat(v,c);
                    for (int t = 0; t < targets; t++) if ((mask & (1 << t)) != 0) value += deltas.get(t).get(3*v+c);
                    points.put((float)value);
                }
            }
            for (var b : boxes) for (int mask = 0; mask < 8; mask++) {
                points.put((mask&1)==0 ? b.minX() : b.maxX());
                points.put((mask&2)==0 ? b.minY() : b.maxY());
                points.put((mask&4)==0 ? b.minZ() : b.maxZ());
            }
            points.flip();
            meshopt_computeSphereBounds(points, count, 12, null, 0, reference);
            var bounds = MeshPipeline.runOwned(mesh, Ops.deformingBounds(List.of(), boxes)).boundsOrNull();
            var s = bounds.sphere();
            var a = bounds.aabb();
            int outside = 0;
            for (int i = 0; i < points.limit(); i += 3) {
                float x = points.get(i), y = points.get(i+1), z = points.get(i+2);
                double dx = (double)x-s.centerX(), dy = (double)y-s.centerY(), dz = (double)z-s.centerZ();
                if (dx*dx+dy*dy+dz*dz > (double)s.radius()*s.radius() || x<a.minX() || y<a.minY() || z<a.minZ()
                    || x>a.maxX() || y>a.maxY() || z>a.maxZ()) outside++;
            }
            var crc = new CRC32C();
            for (float f : new float[]{a.minX(),a.minY(),a.minZ(),a.maxX(),a.maxY(),a.maxZ(),
                s.centerX(),s.centerY(),s.centerZ(),s.radius()}) word(crc, Float.floatToRawIntBits(f));
            System.out.printf(Locale.ROOT,"%s points=%d radius=%.9g meshopt=%.9g ratio=%.7f outside=%d crc32c=%08x%n",
                path.getFileName(), count, s.radius(), reference.radius(), s.radius()/reference.radius(), outside, crc.getValue());
            if (outside != 0 || !(s.radius() <= 1.01 * reference.radius())) throw new AssertionError(path);
        } finally {
            MemoryUtil.memFree(points);
        }
    }

    private static void word(CRC32C crc, int value) {
        for (int shift = 0; shift < 32; shift += 8) crc.update(value >>> shift);
    }
}
