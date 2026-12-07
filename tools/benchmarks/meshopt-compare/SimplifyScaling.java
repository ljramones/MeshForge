import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.simplify.MeshSimplifier;
import org.dynamisengine.meshforge.ops.simplify.SimplifyOptions;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.util.meshoptimizer.MeshOptimizer.*;

/** Times one warmed position-only reduction of a full, single-draw mesh. */
public final class SimplifyScaling {
    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("Expected regions|native WORKERS RATIO MESH");
        if (ManagementFactory.getRuntimeMXBean().getInputArguments().stream()
                .anyMatch(s -> s.startsWith("-XX:ActiveProcessorCount=")))
            throw new IllegalArgumentException("Select timing concurrency through WORKERS");
        boolean reference = switch (args[0]) {
            case "native" -> true;
            case "regions" -> false;
            default -> throw new IllegalArgumentException("Unknown builder " + args[0]);
        };
        int workers = Integer.parseInt(args[1]);
        if (reference && workers != 1) throw new IllegalArgumentException("Native reference uses one worker");
        double ratio = Double.parseDouble(args[2]);
        var mesh = MeshLoaders.defaults().load(Path.of(args[3]));
        int[] indices = mesh.indicesOrNull();
        if (mesh.submeshes().size() > 1 || indices == null) throw new IllegalArgumentException("Expected one indexed draw");
        float[] xyz = Compare.positions(mesh);
        int target = 3 * (int)Math.round(indices.length / 3 * ratio);
        int[] output = new int[indices.length];
        var limits = new SimplifyOptions.Constraints(Float.MAX_VALUE, false, false, false);
        System.out.printf(Locale.ROOT, "mode=%s workers=%d processors=%d triangles=%d target=%.3f%n",
            args[0], workers, Runtime.getRuntime().availableProcessors(), indices.length / 3, ratio);
        try (var executor = Executors.newFixedThreadPool(workers)) {
            if (reference) {
                var from = Compare.ib(indices);
                var pos = Compare.fb(xyz);
                var dst = MemoryUtil.memAllocInt(from.remaining());
                var error = MemoryUtil.memAllocFloat(1);
                try {
                    Callable<Integer> run = () -> (int)meshopt_simplify(dst, from, pos, mesh.vertexCount(), 12,
                        target, Float.MAX_VALUE, meshopt_SimplifySparse, error);
                    executor.submit(run).get();
                    long start = System.nanoTime();
                    int count = executor.submit(run).get();
                    double ms = (System.nanoTime() - start) / 1e6;
                    dst.get(0, output, 0, count);
                    report(ms, output, count, error.get(0));
                } finally {
                    MemoryUtil.memFree(from);
                    MemoryUtil.memFree(pos);
                    MemoryUtil.memFree(dst);
                    MemoryUtil.memFree(error);
                }
            } else {
                Callable<MeshSimplifier.Result> run = () -> MeshSimplifier.simplify(output, indices, 0,
                    indices.length, xyz, null, null, null, target, limits, executor);
                executor.submit(run).get();
                long start = System.nanoTime();
                var result = executor.submit(run).get();
                report((System.nanoTime() - start) / 1e6, output, result.indexCount(), result.error());
            }
        }
    }

    private static void report(double ms, int[] output, int count, double error) {
        CRC32C crc = new CRC32C();
        for (int i = 0; i < count; i++) {
            int v = output[i];
            for (int j = 0; j < 32; j += 8) crc.update(v >>> j);
        }
        System.out.printf(Locale.ROOT, "ms=%.3f triangles=%d error=%.9g crc32c=%08x%n", ms, count/3, error, crc.getValue());
    }
}
