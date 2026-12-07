import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.generate.NormalWeighting;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** One JVM per operation. Load, prepare attributes, copy the input and fingerprint outside the timer. */
public class ParallelOpsCompare {
    public static void main(String[] args) throws Exception {
        boolean timed = switch (args[0]) {
            case "time" -> true;
            case "check" -> false;
            default -> throw new IllegalArgumentException("Expected check or time");
        };
        String name = args[1];
        MeshData source = MeshLoaders.defaults().load(Path.of(args[2]));
        MeshOp op = switch (name) {
            case "weld" -> Ops.weld(1e-6f);
            case "exact" -> Ops.weldExact();
            case "crease" -> Ops.normals(60);
            case "smooth" -> Ops.normals(180, NormalWeighting.AREA_ANGLE);
            case "mikk" -> Ops.mikkTangents();
            case "lengyel" -> Ops.tangents();
            default -> throw new IllegalArgumentException(name);
        };
        if (name.equals("mikk") || name.equals("lengyel")) {
            if (!source.has(NORMAL, 0)) source = Ops.normals(180).apply(source, new MeshContext());
            if (!source.has(UV, 0)) {
                var pos = source.attribute(POSITION, 0);
                var uv = source.addAttribute(UV, 0, VertexFormat.F32x2);
                for (int v = 0; v < source.vertexCount(); v++) uv.set2f(v, pos.getFloat(v, 0), pos.getFloat(v, 1));
            }
        }
        long[] times = new long[7];
        MeshData result = null;
        MeshContext context = null;
        for (int i = timed ? -3 : 6; i < times.length; i++) {
            var mesh = source.copy();
            context = new MeshContext();
            long before = System.nanoTime();
            result = op.apply(mesh, context);
            long elapsed = System.nanoTime() - before;
            if (i >= 0) times[i] = elapsed;
        }
        var crc = new CRC32C();
        word(crc, (int) CacheOutputCrc.crc(result));
        for (var draw : result.submeshes()) {
            word(crc, draw.firstIndex());
            word(crc, draw.indexCount());
        }
        if (context.get("weld.vertexRemap") instanceof int[] remap)
            for (int v : remap) word(crc, v);
        Arrays.sort(times);
        System.out.printf(Locale.ROOT, "%s\t%d\tcrc32c=%08x\t%s%n", name,
            result.vertexCount(), crc.getValue(), timed ? String.format(Locale.ROOT,"%.4f",times[3] * 1e-6) : "-");
    }

    private static void word(CRC32C crc, int value) {
        for (int i = 0; i < 32; i += 8) crc.update(value >>> i);
    }
}
