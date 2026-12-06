package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;
import java.util.Objects;

import static org.dynamisengine.meshforge.ops.simplify.CollapseTopology.next;

/** Deterministic, single-threaded index-only triangle simplification. */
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
        LocalMesh m = new LocalMesh(indices,first,count,positions,attributes,weights,flags);
        StopReason reason = StopReason.TARGET_REACHED;
        double error = 0;
        double scale = limits.absoluteError() ? m.extent : 1;
        double budget = scale == 0 ? Double.POSITIVE_INFINITY : limits.maxError()/scale;
        if (m.size > target) {
            var topology = new CollapseTopology(m);
            topology.rebuild();
            var passes = new Passes(m,topology,limits,budget*budget);
            while (m.size > target) {
                if (!passes.contract(target)) {
                    double pruned = limits.prune() ? ComponentPruner.prune(m,topology,target,budget*budget,limits.lockBorder()) : -1;
                    if (pruned < 0) {
                        reason = passes.overBudget ? StopReason.ERROR_LIMIT : StopReason.TOPOLOGY;
                        break;
                    }
                    passes.error = Math.max(passes.error,pruned);
                }
                if (m.size > target) topology.rebuild();
            }
            error = Math.sqrt(passes.error)*scale;
        }
        for (int i = 0; i < m.size; i++) output[i] = m.original[m.indices[i]];
        return new Result(m.size,error,reason);
    }

    private static final class Passes {
        final LocalMesh m;
        final CollapseTopology topology;
        final CollapseQuadrics quadrics;
        final SimplifyOptions.Constraints limits;
        final double budget;
        final int[] remap;
        long[] candidates;
        int length;
        double error;
        boolean overBudget;

        Passes(LocalMesh m, CollapseTopology topo, SimplifyOptions.Constraints limits, double budget) {
            this.m = m;
            this.topology = topo;
            this.limits = limits;
            this.budget = budget;
            quadrics = new CollapseQuadrics(m,topo);
            remap = new int[m.vertices];
            candidates = new long[m.size];
        }

        boolean contract(int target) {
            length = 0;
            overBudget = false;
            for (int c = 0; c < m.size; c++) {
                if (topology.opposite[c] >= 0 && topology.opposite[c] < c) continue;
                candidate(c,false);
                candidate(c,true);
            }
            Arrays.sort(candidates,0,length);
            int remove = 0;
            Arrays.fill(remap,-1);
            for (int i = 0; i < length && m.size-remove > target; i++) {
                int code = (int)candidates[i], c = code >>> 1;
                boolean reverse = (code & 1) != 0;
                int from = topology.point(reverse ? next(c) : c), to = topology.point(reverse ? c : next(c));
                if (!topology.available(from,to)) continue;
                int faces = topology.removableFaces(from,to);
                if (faces == 0 || m.size-remove-faces*3 < target) continue;
                double cost = cost(c,reverse);
                if (cost > budget) { overBudget = true; continue; }
                quadrics.absorbPosition(from,to);
                int wedge = from;
                do {
                    int dst = topology.targetWedge(wedge);
                    remap[wedge] = dst;
                    quadrics.absorbAttributes(wedge,dst);
                    wedge = m.sibling[wedge];
                } while (wedge != from);
                topology.reserveRing(from);
                topology.reserveRing(to);
                error = Math.max(error,cost);
                remove += faces*3;
            }
            if (remove == 0) return false;
            int write = 0;
            for (int c = 0; c < m.size; c += 3) {
                int a = mapped(m.indices[c]), b = mapped(m.indices[c+1]), d = mapped(m.indices[c+2]);
                if (m.position[a] == m.position[b] || m.position[a] == m.position[d] || m.position[b] == m.position[d]) {
                    // Pre-existing degenerate faces can touch complex vertices. Preserve them.
                    if (a != m.indices[c] || b != m.indices[c+1] || d != m.indices[c+2]) continue;
                }
                assert auditFace(c,a,b,d) : "collapse inverted a surviving triangle";
                m.indices[write++] = a; m.indices[write++] = b; m.indices[write++] = d;
            }
            if (write != m.size-remove) throw new IllegalStateException("Collapse count disagrees with incidence");
            m.size = write;
            return true;
        }

        private int mapped(int v) { return remap[v] < 0 ? v : remap[v]; }

        // The assertion audits the final batch mapping, independently of each candidate's flip test.
        private boolean auditFace(int c, int a, int b, int d) {
            if (a == m.indices[c] && b == m.indices[c+1] && d == m.indices[c+2]) return true;
            double[] p = m.xyz;
            int old = 3*m.indices[c], ob = 3*m.indices[c+1], od = 3*m.indices[c+2];
            double ux = p[ob]-p[old], uy = p[ob+1]-p[old+1], uz = p[ob+2]-p[old+2];
            double vx = p[od]-p[old], vy = p[od+1]-p[old+1], vz = p[od+2]-p[old+2];
            double nx = uy*vz-uz*vy, ny = uz*vx-ux*vz, nz = ux*vy-uy*vx;
            a *= 3; b *= 3; d *= 3;
            ux = p[b]-p[a]; uy = p[b+1]-p[a+1]; uz = p[b+2]-p[a+2];
            vx = p[d]-p[a]; vy = p[d+1]-p[a+1]; vz = p[d+2]-p[a+2];
            return nx*(uy*vz-uz*vy)+ny*(uz*vx-ux*vz)+nz*(ux*vy-uy*vx) > 0;
        }

        private void candidate(int c, boolean reverse) {
            int from = topology.point(reverse ? next(c) : c), to = topology.point(reverse ? c : next(c));
            if (!topology.allows(from,to,c,limits)) return;
            double cost = cost(c,reverse);
            if (cost > budget) { overBudget = true; return; }
            if (length == candidates.length) candidates = Arrays.copyOf(candidates,Math.addExact(length, Math.max(1,length/2)));
            // Exact ties use triangle/corner order, then direction. The sorting key is primitive.
            long order = ((long)Float.floatToRawIntBits((float)cost)) << 32;
            candidates[length++] = order | (2L*c + (reverse ? 1 : 0));
        }

        private double cost(int c, boolean reverse) {
            int a = m.indices[reverse ? next(c) : c], b = m.indices[reverse ? c : next(c)];
            double cost = quadrics.positionError(m.position[a],m.position[b]);
            if (m.width == 0) return cost;
            cost += quadrics.attributeError(a,b);
            int other = topology.opposite[c];
            if (other >= 0 && topology.kind[m.position[a]] == CollapseTopology.SEAM) {
                int s = m.indices[reverse ? other : next(other)], t = m.indices[reverse ? next(other) : other];
                if (s != a) cost += quadrics.attributeError(s,t);
            }
            return cost;
        }
    }
}
