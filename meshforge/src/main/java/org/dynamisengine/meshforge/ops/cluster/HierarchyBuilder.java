// Port of clodBuild, lockBoundary and boundsMerge (meshoptimizer demo/clusterlod.h and
// src/clusterizer.cpp, revision 73583c3). Copyright 2016-2025 Arseny Kapoulkine, MIT.
package org.dynamisengine.meshforge.ops.cluster;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.FutureTask;
import java.util.function.Supplier;
import java.util.concurrent.Executor;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.simplify.MeshSimplifier;
import org.dynamisengine.meshforge.ops.simplify.SimplifyOptions;
import static org.dynamisengine.meshforge.ops.cluster.HierarchyGeometry.*;
import static org.dynamisengine.meshforge.ops.cluster.ClusterHierarchy.*;

final class HierarchyBuilder {
    private static final int TARGET = 16;
    private static final SimplifyOptions.Constraints LIMITS =
        new SimplifyOptions.Constraints(Float.MAX_VALUE, true, false, false);
    private final HierarchyGeometry mesh;
    private final Executor executor;
    private final List<Cluster> clusters = new ArrayList<>();
    private final List<Group> groups = new ArrayList<>();

    HierarchyBuilder(MeshData mesh, Executor executor) {
        this.mesh = new HierarchyGeometry(mesh);
        this.executor = executor;
    }

    ClusterHierarchy build() {
        for (var range : mesh.ranges) draw(range);
        return new ClusterHierarchy(groups, clusters);
    }

    private void draw(Range range) {
        var draw = Subset.of(mesh.indices, range.first(), range.end(), mesh.xyz.length/3);
        float[] xyz = draw.gather(mesh.xyz, 3);
        float[] attrs = draw.gather(mesh.attributes, mesh.weights.length);
        int[] remap = representatives(xyz);
        byte[] permanent = new byte[remap.length];
        for (int v = 0; v < remap.length; v++) permanent[v] = mesh.permanent[mesh.canonical[draw.original()[v]]];
        List<Piece> active = clusterize(draw.corners(), xyz, null, -1, null);
        int level = 0;
        while (!active.isEmpty()) {
            var partitions = partition(active, remap, xyz);
            byte[] locks = lockBoundary(partitions, remap, permanent);
            boolean last = active.size() == 1;
            var results = new ArrayList<Supplier<Step>>(partitions.size());
            for (var children : partitions) {
                int id = groups.size() + results.size();
                results.add(submit(() -> simplify(children, id, xyz, attrs, locks, last)));
            }
            var next = new ArrayList<Piece>();
            // Publish only after computing refinement IDs in partition order.
            for (int i = 0; i < partitions.size(); i++) {
                var children = partitions.get(i);
                var step = results.get(i).get();
                int group = groups.size();
                groups.add(new Group(level, range.draw(), clusters.size(), children.size(), step.parent));
                for (var c : children) {
                    int[] indices = c.indices();
                    for (int j = 0; j < indices.length; j++) indices[j] = draw.original()[indices[j]];
                    clusters.add(new Cluster(level, group, c.refined(), c.vertices(), c.bounds(), step.parent, indices));
                }
                next.addAll(step.coarse);
            }
            active = next;
            level++;
        }
    }

    private Supplier<Step> submit(Callable<Step> job) {
        if (executor instanceof ForkJoinPool pool) return pool.submit(job)::join;
        var task = new FutureTask<>(job);
        executor.execute(task);
        return () -> {
            // Also make progress if build itself was invoked on the only worker of this executor.
            task.run();
            try {
                return task.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CompletionException(e);
            } catch (ExecutionException e) {
                throw new CompletionException(e.getCause());
            }
        };
    }

    private static List<List<Piece>> partition(List<Piece> active, int[] remap, float[] xyz) {
        if (active.size() <= TARGET) return List.of(active);
        int[] counts = new int[active.size()];
        int total = 0;
        for (int i = 0; i < counts.length; i++) {
            counts[i] = active.get(i).indices().length;
            total = Math.addExact(total, counts[i]);
        }
        int[] indices = new int[total];
        int w = 0;
        for (var c : active) for (int v : c.indices()) indices[w++] = remap[v];
        var labels = ClusterPartition.partition(indices, counts, xyz, remap.length, 3, TARGET);
        var groups = new ArrayList<List<Piece>>(labels.groupCount());
        for (int i = 0; i < labels.groupCount(); i++) groups.add(new ArrayList<>());
        for (int i = 0; i < counts.length; i++) groups.get(labels.groups()[i]).add(active.get(i));
        return groups;
    }

    private static byte[] lockBoundary(List<List<Piece>> partitions, int[] remap, byte[] permanent) {
        int[] owner = new int[remap.length];
        byte[] shared = new byte[remap.length];
        for (int i = 0; i < partitions.size(); i++) {
            for (var c : partitions.get(i)) for (int v : c.indices()) {
                int r = remap[v];
                if (owner[r] != 0 && owner[r] != i+1) shared[r] = MeshSimplifier.LOCK;
                owner[r] = i+1;
            }
        }
        byte[] locks = new byte[remap.length];
        for (int v = 0; v < locks.length; v++) locks[v] = (byte)(permanent[v] | shared[remap[v]]);
        return locks;
    }

    private record Step(Bounds parent, List<Piece> coarse) {}

    private Step simplify(List<Piece> children, int group, float[] xyz, float[] attrs, byte[] locks, boolean last) {
        Bounds bound = mergeBounds(children);
        if (!last) {
            int count = 0;
            for (var c : children) count += c.indices().length;
            int[] merged = new int[count];
            int offset = 0;
            for (var c : children) {
                System.arraycopy(c.indices(), 0, merged, offset, c.indices().length);
                offset += c.indices().length;
            }
            var reduced = MeshSimplifier.simplify(merged, merged, 0, count, xyz, attrs, mesh.weights,
                locks, (count / 6) * 3, LIMITS);
            if (reduced.indexCount() <= count * .85f) {
                var parent = new Bounds(bound.x(), bound.y(), bound.z(), bound.radius(),
                    Math.max(bound.error(), (float)reduced.error()));
                var sub = Subset.of(merged, 0, reduced.indexCount(), xyz.length/3);
                return new Step(parent, clusterize(sub.corners(), sub.gather(xyz, 3), sub.original(), group, parent));
            }
        }
        return new Step(new Bounds(bound.x(), bound.y(), bound.z(), bound.radius(), Float.MAX_VALUE), List.of());
    }

    private static final float D = .57735026f;
    private static final float[][] AXES = {{1,0,0},{0,1,0},{0,0,1},{D,D,D},{-D,D,D},{D,-D,D},{D,D,-D}};

    private static double distance(double x, double y, double z) { return Math.sqrt(x*x + y*y + z*z); }

    private static Bounds mergeBounds(List<Piece> children) {
        if (children.size() == 1) return children.getFirst().bounds();
        Bounds start = children.getFirst().bounds(), end = start;
        double diameter = -1;
        for (float[] axis : AXES) {
            Bounds lo = start, hi = start;
            double min = Double.POSITIVE_INFINITY, max = Double.NEGATIVE_INFINITY;
            for (var c : children) {
                Bounds b = c.bounds();
                double t = b.x()*axis[0] + b.y()*axis[1] + b.z()*axis[2];
                if (t-b.radius() < min) { lo = b; min = t-b.radius(); }
                if (t+b.radius() > max) { hi = b; max = t+b.radius(); }
            }
            double d = distance((double)hi.x()-lo.x(), (double)hi.y()-lo.y(), (double)hi.z()-lo.z()) + hi.radius()+lo.radius();
            if (d > diameter) { diameter = d; start = lo; end = hi; }
        }
        double dx = (double)end.x()-start.x(), dy = (double)end.y()-start.y(), dz = (double)end.z()-start.z();
        double d = distance(dx,dy,dz);
        double k = d > 0 ? (d + end.radius()-start.radius()) / (2*d) : 0;
        double x = start.x()+k*dx, y = start.y()+k*dy, z = start.z()+k*dz, radius = diameter/2;
        float error = 0;
        for (var c : children) {
            var b = c.bounds();
            dx = b.x()-x; dy = b.y()-y; dz = b.z()-z;
            d = distance(dx,dy,dz);
            if (d + b.radius() > radius) {
                k = d > 0 ? (d + b.radius()-radius)/(2*d) : 0;
                x += dx*k; y += dy*k; z += dz*k;
                radius = (radius+d+b.radius())/2;
            }
            error = Math.max(error, b.error());
        }
        // Refit the radius at the stored (rounded) center so every child sphere is enclosed.
        float cx = (float)x, cy = (float)y, cz = (float)z;
        for (var c : children) {
            var b = c.bounds();
            radius = Math.max(radius, distance((double)cx-b.x(), (double)cy-b.y(), (double)cz-b.z()) + b.radius());
        }
        float r = (float)radius;
        return new Bounds(cx,cy,cz, r < radius ? Math.nextUp(r) : r, error);
    }
}
