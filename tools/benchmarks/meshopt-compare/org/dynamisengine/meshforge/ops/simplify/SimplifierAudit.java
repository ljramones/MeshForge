package org.dynamisengine.meshforge.ops.simplify;

import java.util.concurrent.ForkJoinPool;
import java.util.function.IntConsumer;

/** Benchmark-only access to the source-space winding observer on production collapses. */
public final class SimplifierAudit {
    private SimplifierAudit() {}

    public static MeshSimplifier.Result run(int[] output, int[] input, int first, int count, float[] xyz,
                                           float[] values, float[] weights, int target,
                                           SimplifyOptions.Constraints limits, IntConsumer flaggedFaces) {
        return MeshSimplifier.simplifyObserved(output, input, first, count, xyz, values, weights, null, target,
            limits, ForkJoinPool.commonPool(), flaggedFaces);
    }
}
