import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.dynamisengine.meshforge.ops.optimize.MeshletPartition;
import org.dynamisengine.meshforge.pack.buffer.MeshletBufferView;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;

/** One warmed sample per process. Import and output verification are outside the timed call. */
public class MeshletScaling {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) throw new IllegalArgumentException("Expected regions|before|native WORKERS MESH");
        if (ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .anyMatch(s -> s.startsWith("-XX:ActiveProcessorCount="))) {
            throw new IllegalArgumentException("Use a normal JVM and select concurrency through WORKERS");
        }
        String mode = args[0];
        int workers = Integer.parseInt(args[1]);
        if (workers < 1 || (!mode.equals("regions") && workers != 1)) {
            throw new IllegalArgumentException("Reference runs require one worker");
        }
        Path path = Path.of(args[2]);
        MeshData mesh = MeshLoaders.defaults().load(path);
        int[] indices = mesh.indicesOrNull();
        System.out.printf("mode=%s workers=%d available_processors=%d mesh=%s triangles=%d%n",
            mode, workers, Runtime.getRuntime().availableProcessors(), path.getFileName(), indices.length / 3);
        try (var executor = Executors.newFixedThreadPool(workers)) {
            // The coordinating call also occupies one of these workers. The one-worker
            // denominator cannot borrow a submitting thread, even when a job helps its queue.
            if (mode.equals("native")) {
                if (mesh.submeshes().size() > 1) throw new IllegalArgumentException("Native reference expects one draw");
                float[] positions = Compare.positions(mesh);
                Callable<String> build = () -> Compare.moMeshlets(indices, positions, mesh.vertexCount());
                executor.submit(build).get();
                long start = System.nanoTime();
                String result = executor.submit(build).get();
                printTime(start);
                System.out.println(result);
            } else {
                Callable<MeshletPartition> build = switch (mode) {
                    case "regions" -> () -> MeshletClusters.partition(mesh, indices, 64, 124, executor);
                    // Run this mode with the pre-B3 production classes first on the classpath.
                    case "before" -> () -> MeshletClusters.partition(mesh, indices, 64, 124);
                    default -> throw new IllegalArgumentException("Unknown mode " + mode);
                };
                executor.submit(build).get();
                long start = System.nanoTime();
                MeshletPartition result = executor.submit(build).get();
                printTime(start);
                var view = MeshletBufferView.of(result.meshlets());
                var crc = new CRC32C();
                crc.update(MeshletBuffers.packDescriptors(view, 1));
                crc.update(MeshletBuffers.packVertices(view));
                crc.update(MeshletBuffers.packTriangles(view));
                System.out.printf("meshlets=%d crc32c=%08x%n", view.meshletCount(), crc.getValue());
            }
        }
    }

    private static void printTime(long start) {
        double milliseconds = (System.nanoTime() - start) / 1e6;
        System.out.printf(Locale.ROOT, "ms=%.3f%n", milliseconds);
    }
}
