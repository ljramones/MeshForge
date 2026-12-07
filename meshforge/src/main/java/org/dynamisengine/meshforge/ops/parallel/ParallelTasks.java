package org.dynamisengine.meshforge.ops.parallel;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.ForkJoinTask;
import java.util.concurrent.FutureTask;
import java.util.function.IntConsumer;

/** Executes independent indexed tasks and waits for every accepted task before returning. */
public final class ParallelTasks {
    private ParallelTasks() {}

    /**
     * Submits work for indices [0, count) to the executor. The caller may help drain queued
     * tasks, including when invoked from within a saturated pool. Read results by index
     * after this method returns to preserve input order.
     */
    public static void run(Executor executor, int count, IntConsumer job) {
        if (count == 0) return;
        if (executor instanceof ForkJoinPool pool && pool.getParallelism() == 1) {
            Runnable serial = () -> {
                for (int i = 0; i < count; i++) job.accept(i);
            };
            if (pool == ForkJoinPool.commonPool() || ForkJoinTask.getPool() == pool) serial.run();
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
