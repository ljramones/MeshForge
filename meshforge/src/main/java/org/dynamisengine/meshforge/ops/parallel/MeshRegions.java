package org.dynamisengine.meshforge.ops.parallel;

import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ForkJoinPool;
import java.util.function.IntConsumer;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** Input-defined regions. Face ranges include gaps between draws, as do the serial mesh operations. */
public final class MeshRegions {
    public static final int BLOCK = 8192;
    public static final int THRESHOLD = 2 * BLOCK;
    private final int[] limits;

    private MeshRegions(int[] limits) {
        this.limits = limits;
    }

    /** Ranges are in triangles. A draw boundary inside a triangle belongs to the next triangle. */
    public static MeshRegions faces(MeshData mesh) {
        int[] indices = mesh.indicesOrNull();
        int count = (indices == null ? mesh.vertexCount() : indices.length) / 3;
        if (count < THRESHOLD) return new MeshRegions(new int[]{0, count});
        int[] cuts = new int[2 * mesh.submeshes().size() + 1];
        int n = 0;
        for (var draw : mesh.submeshes()) {
            cuts[n++] = faceBoundary(draw.firstIndex(), count);
            cuts[n++] = faceBoundary((long) draw.firstIndex() + draw.indexCount(), count);
        }
        cuts[n] = count;
        Arrays.sort(cuts);
        int[] limits = new int[2 + cuts.length + count / BLOCK];
        int size = 1;
        for (int cut : cuts) {
            int start = limits[size - 1];
            while (cut - start > BLOCK) limits[size++] = start += BLOCK;
            if (cut > start) limits[size++] = cut;
        }
        return new MeshRegions(Arrays.copyOf(limits, size));
    }

    private static int faceBoundary(long corner, int faces) {
        return (int) Math.clamp(Math.ceilDiv(corner, 3), 0, faces);
    }

    public int count() { return limits.length - 1; }
    public int start(int region) { return limits[region]; }
    public int end(int region) { return limits[region + 1]; }

    public static int vertexBlocks(int vertices) {
        return vertices < THRESHOLD ? 1 : Math.ceilDiv(vertices, BLOCK);
    }

    public static boolean singleWorker(Executor executor) {
        return executor instanceof ForkJoinPool pool && pool.getParallelism() == 1;
    }

    /** Joins every submitted task before returning, including when a task fails. */
    public static void run(Executor executor, int count, IntConsumer job) {
        if (count <= 1) {
            for (int i = 0; i < count; i++) job.accept(i);
            return;
        }
        if (executor instanceof ForkJoinPool pool && pool.getParallelism() == 1) {
            Runnable serial = () -> {
                for (int i = 0; i < count; i++) job.accept(i);
            };
            if (pool == ForkJoinPool.commonPool() || java.util.concurrent.ForkJoinTask.getPool() == pool) serial.run();
            else pool.submit(serial).join();
            return;
        }
        Runnable[] joins = new Runnable[count];
        Throwable failure = null;
        int submitted = 0;
        try {
            for (; submitted < count; submitted++) {
                int r = submitted;
                Runnable action = () -> job.accept(r);
                if (executor instanceof ForkJoinPool pool) {
                    joins[r] = pool.submit(action)::join;
                } else {
                    var result = new CompletableFuture<Void>();
                    var task = new FutureTask<Void>(() -> {
                        try {
                            action.run();
                            result.complete(null);
                        } catch (Throwable e) {
                            result.completeExceptionally(e);
                        }
                    }, null);
                    executor.execute(task);
                    joins[r] = () -> {
                        // Also finish nested calls on a saturated single-worker executor.
                        task.run();
                        result.join();
                    };
                }
            }
        } catch (RuntimeException | Error e) {
            failure = e;
        }
        for (int i = 0; i < submitted; i++) {
            try {
                joins[i].run();
            } catch (RuntimeException | Error e) {
                if (failure == null) failure = e;
            }
        }
        if (failure instanceof RuntimeException e) throw e;
        if (failure instanceof Error e) throw e;
    }
}
