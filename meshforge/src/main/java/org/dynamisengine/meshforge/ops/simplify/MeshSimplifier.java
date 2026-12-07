package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import org.dynamisengine.meshforge.ops.parallel.TriangleRegions;
import java.util.function.IntConsumer;

/** Deterministic index-only triangle simplification. */
public final class MeshSimplifier {
    /** Keep the flagged vertex referenced. Exact-position siblings share this restriction. */
    public static final byte LOCK = 1;
    /** Protect an authored feature position from collapse or component pruning. */
    public static final byte PROTECT = 2;

    public enum StopReason { TARGET_REACHED, TOPOLOGY, ERROR_LIMIT }
    public record Result(int indexCount, double error, StopReason reason) {}

    private MeshSimplifier() {}

    /**
     * Simplifies a triangle-aligned range. Positions are xyz triples. Optional attributes
     * are interleaved with one scalar weight per component. Flags are indexed by original
     * vertex ID. The caller supplies room for count output indices, starting at zero.
     * The output may alias the input. All indices retain their original vertex IDs.
     */
    public static Result simplify(int[] output, int[] indices, int first, int count, float[] positions,
                                  float[] attributes, float[] weights, byte[] flags, int target,
                                  SimplifyOptions.Constraints limits) {
        return simplify(output, indices, first, count, positions, attributes, weights, flags, target, limits, ForkJoinPool.commonPool());
    }

    /** Uses the supplied executor for independent regions of a large draw. */
    public static Result simplify(int[] output, int[] indices, int first, int count, float[] positions,
                                  float[] attributes, float[] weights, byte[] flags, int target,
                                  SimplifyOptions.Constraints limits, Executor executor) {
        return simplifyObserved(output, indices, first, count, positions, attributes, weights, flags, target, limits, executor, null);
    }

    static Result simplifyObserved(int[] output, int[] indices, int first, int count, float[] positions,
                                   float[] attributes, float[] weights, byte[] flags, int target,
                                   SimplifyOptions.Constraints limits, Executor executor, IntConsumer flaggedFaces) {
        Objects.requireNonNull(executor);
        if (count >= TriangleRegions.MIN_DRAW_INDICES && target < count) {
            validate(output, indices, first, count, positions, attributes, weights, flags, target, limits);
            return SimplifyRegions.reduce(output, indices, first, count, positions, attributes, weights, flags,
                target, limits, executor, flaggedFaces);
        }
        return simplify(output, indices, first, count, positions, attributes, weights, flags, target, limits, null, flaggedFaces);
    }

    // Optional observers for reference comparisons. Production calls bypass both diagnostics.
    static Result simplify(int[] output, int[] indices, int first, int count, float[] positions,
                           float[] attributes, float[] weights, byte[] flags, int target,
                           SimplifyOptions.Constraints limits, IntConsumer trace, IntConsumer flaggedFaces) {
        validate(output, indices, first, count, positions, attributes, weights, flags, target, limits);
        LocalMesh m = new LocalMesh(indices,first,count,positions,attributes,weights,flags);
        StopReason reason = StopReason.TARGET_REACHED;
        double error = 0;
        double scale = limits.absoluteError() ? m.extent : 1;
        double budget = scale == 0 ? Double.POSITIVE_INFINITY : limits.maxError()/scale;
        if (m.size > target) {
            var topology = new CollapseTopology(m, limits.lockBorder());
            var passes = new Passes(m,topology,budget*budget);
            while (m.size > target) {
                if (!passes.contract(target, flaggedFaces)) {
                    double pruned = limits.prune() ? ComponentPruner.prune(m,topology,target,budget*budget,limits.lockBorder()) : -1;
                    if (pruned < 0) {
                        reason = passes.overBudget ? StopReason.ERROR_LIMIT : StopReason.TOPOLOGY;
                        break;
                    }
                    passes.error = Math.max(passes.error,pruned);
                }
                if (trace != null) trace.accept(m.size / 3);
            }
            error = Math.sqrt(passes.error)*scale;
        }
        for (int i = 0; i < m.size; i++) output[i] = m.original[m.indices[i]];
        return new Result(m.size,error,reason);
    }

    private static void validate(int[] output, int[] indices, int first, int count, float[] positions,
                                 float[] attributes, float[] weights, byte[] flags, int target,
                                 SimplifyOptions.Constraints limits) {
        Objects.requireNonNull(limits);
        Objects.checkFromIndexSize(first,count,indices.length);
        if (first % 3 != 0 || count % 3 != 0 || target < 0 || target > count || target % 3 != 0
                || positions.length % 3 != 0 || output.length < count)
            throw new IllegalArgumentException("Invalid triangle range, target or output capacity");
        int width = weights == null ? 0 : weights.length;
        if ((attributes == null ? 0 : attributes.length) != (long)(positions.length/3)*width
                || flags != null && flags.length != positions.length/3)
            throw new IllegalArgumentException("Attribute or flag length does not match positions");
        if (weights != null) for (float w : weights) SimplifyOptions.requireWeight(w);
    }

    /** Collapse scheduling from meshoptimizer 1.0 simplifier.cpp. See META-INF/LICENSE-meshoptimizer.txt. */
    private static final class Passes {
        private final LocalMesh m;
        private final CollapseTopology topology;
        private final CollapseQuadrics quadrics;
        private final double budget;
        private final int[] remap, from, to, order;
        private final float[] errors;
        private final boolean[] locked;
        private final int[] histogram = new int[2560];
        private int length;
        private double error;
        private boolean overBudget;

        Passes(LocalMesh m, CollapseTopology topology, double budget) {
            this.m = m;
            this.topology = topology;
            this.budget = budget;
            quadrics = new CollapseQuadrics(m, topology);
            remap = new int[m.vertices];
            locked = new boolean[m.vertices];
            from = new int[m.size];
            to = new int[m.size];
            errors = new float[m.size];
            order = new int[m.size];
        }

        boolean contract(int target, IntConsumer flaggedFaces) {
            topology.adjacency(true);
            length = 0;
            overBudget = false;
            Arrays.fill(histogram, 0);
            for (int i = 0; i < m.size; i += 3) {
                int a = m.indices[i], b = m.indices[i+1], c = m.indices[i+2];
                candidate(a, b);
                candidate(b, c);
                candidate(c, a);
            }
            sort();
            for (int i = 0; i < m.vertices; i++) remap[i] = i;
            Arrays.fill(locked, false);

            int goal = (m.size-target)/3, edgeGoal = goal/2, removed = 0;
            for (int i = 0; i < length && removed < goal; i++) {
                int edge = order[i];
                float cost = errors[edge];
                if (cost > budget) {
                    overBudget = true;
                    break;
                }
                float cap = edgeGoal < length ? 1.5f*errors[order[edgeGoal]] : Float.MAX_VALUE;
                if (cost > cap && cost > error && removed > goal/6) break;
                int a = from[edge], b = to[edge];
                int ra = m.position[a], rb = m.position[b];
                if (locked[ra] || locked[rb]) continue;
                if (topology.rejects(ra, rb, remap) || isolatedTriangle(ra, rb)) {
                    edgeGoal++;
                    continue;
                }
                if (flaggedFaces != null) {
                    int flagged = topology.flaggedFaces(ra, rb, remap);
                    if (flagged != 0) flaggedFaces.accept(flagged);
                }
                remap[a] = b;
                if (topology.kind[a] == CollapseTopology.SEAM)
                    remap[m.sibling[a]] = topology.seamTarget(a, b);
                locked[ra] = locked[rb] = true;
                removed += topology.kind[a] == CollapseTopology.BORDER ? 1 : 2;
                error = Math.max(error, cost);
            }
            if (removed == 0) return false;
            quadrics.update(remap);
            topology.remapLoops(remap);
            int write = 0;
            for (int i = 0; i < m.size; i += 3) {
                int a = remap[m.indices[i]], b = remap[m.indices[i+1]], c = remap[m.indices[i+2]];
                if (m.position[a] == m.position[b] || m.position[b] == m.position[c] || m.position[c] == m.position[a]) continue;
                m.indices[write++] = a;
                m.indices[write++] = b;
                m.indices[write++] = c;
            }
            if (write == m.size) return false;
            m.size = write;
            return true;
        }

        // MeshForge removes a disconnected last triangle only through its budgeted component pruner.
        private boolean isolatedTriangle(int a, int b) {
            int[] offset = topology.offsets;
            if (offset[a+1]-offset[a] != 1 || offset[b+1]-offset[b] != 1) return false;
            int e = offset[a];
            int c = topology.nextVertex[e] == b ? topology.prevVertex[e] : topology.nextVertex[e];
            return offset[c+1]-offset[c] == 1;
        }

        private void candidate(int a, int b) {
            byte ka = topology.kind[a], kb = topology.kind[b];
            boolean ab = CollapseTopology.CAN_COLLAPSE[ka][kb], ba = CollapseTopology.CAN_COLLAPSE[kb][ka];
            if ((!ab && !ba) || m.position[a] == m.position[b]) return;
            if (CollapseTopology.HAS_OPPOSITE[ka][kb] && m.position[b] > m.position[a]) return;
            if ((ka == CollapseTopology.BORDER || ka == CollapseTopology.SEAM) && kb != CollapseTopology.MANIFOLD
                    && topology.loop[a] != b) return;
            if ((kb == CollapseTopology.BORDER || kb == CollapseTopology.SEAM) && ka != CollapseTopology.MANIFOLD
                    && topology.loopback[b] != a) return;
            if (!ab) {
                int swap = a; a = b; b = swap;
            }
            boolean both = ab && ba;
            float forward = quadrics.positionError(a, b);
            float reverse = both ? quadrics.positionError(b, a) : Float.MAX_VALUE;
            if (m.width != 0) {
                forward += quadrics.attributeError(a, b);
                if (both) reverse += quadrics.attributeError(b, a);
                if (topology.kind[a] == CollapseTopology.SEAM) {
                    int sibling = m.sibling[a], other = topology.seamTarget(a, b);
                    forward += quadrics.attributeError(sibling, other);
                    if (both) reverse += quadrics.attributeError(other, sibling);
                }
            }
            boolean flip = both && reverse < forward;
            from[length] = flip ? b : a;
            to[length] = flip ? a : b;
            float cost = flip ? reverse : forward;
            errors[length++] = cost;
            histogram[bin(cost)]++;
        }

        // Stable single radix pass over eight exponent and four mantissa bits.
        private static int bin(float error) {
            return Math.min(2559, (Float.floatToRawIntBits(error) << 1) >>> 20);
        }

        private void sort() {
            int offset = 0;
            for (int i = 0; i < histogram.length; i++) {
                int count = histogram[i];
                histogram[i] = offset;
                offset += count;
            }
            for (int i = 0; i < length; i++) order[histogram[bin(errors[i])]++] = i;
        }
    }
}
