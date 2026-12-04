import java.nio.file.Path;
import java.util.Arrays;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/** Report per-stage median time and output size, with a fresh mesh outside each timed region. */
public class StageProfile {
    static MeshData copy(MeshData source) {
        var result = new MeshData(source.topology(), source.schema(), source.vertexCount(),
            source.indicesOrNull(), source.submeshes());
        for (var entry : source.schema().entries()) {
            var from = source.attribute(entry.getKey());
            var to = result.attribute(entry.getKey());
            var floats = from.rawFloatArrayOrNull();
            if (floats != null) {
                System.arraycopy(floats, 0, to.rawFloatArrayOrNull(), 0, floats.length);
            } else {
                for (int v = 0; v < source.vertexCount(); v++) {
                    for (int k = 0; k < from.format().components(); k++) to.setInt(v, k, from.getInt(v, k));
                }
            }
        }
        result.setMorphTargets(source.morphTargets());
        result.setBounds(source.boundsOrNull());
        return result;
    }

    static void profile(String name, MeshData source, MeshOp... stages) {
        double[][] samples = new double[stages.length + 1][9];
        int[] counts = new int[stages.length];
        for (int run = -6; run < 9; run++) {
            var mesh = copy(source);
            var context = new MeshContext();
            long start = System.nanoTime();
            for (int i = 0; i < stages.length; i++) {
                long stageStart = System.nanoTime();
                mesh = stages[i].apply(mesh, context);
                if (run >= 0) samples[i][run] = (System.nanoTime() - stageStart) / 1e6;
                counts[i] = mesh.vertexCount();
            }
            if (run >= 0) samples[stages.length][run] = (System.nanoTime() - start) / 1e6;
        }
        System.out.printf("%s, input %,d vertices%n", name, source.vertexCount());
        for (int i = 0; i < samples.length; i++) {
            Arrays.sort(samples[i]);
            String label = i == stages.length ? "Total" : stages[i].getClass().getSimpleName();
            System.out.printf("  %-24s %8.3f ms  %,d vertices%n", label, samples[i][4], counts[Math.min(i, counts.length-1)]);
        }
    }

    public static void main(String[] args) throws Exception {
        for (String file : args) {
            var source = MeshLoaders.defaultsFast().load(Path.of(file));
            System.out.println(file);
            profile("normals(180)", source, Ops.normals(180));
            profile("realtimeFast", source, Pipelines.realtimeFastOps(source));
            profile("realtime", source, Pipelines.realtimeOps(source));
        }
    }
}
