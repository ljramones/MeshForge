package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.concurrent.FutureTask;

/** Input-order regions write disjoint index ranges and publish descriptors in draw order. */
final class MeshletRegions {
    static final int MIN_DRAW_INDICES = 3 * 262_144;
    private static final int REGION_INDICES = 3 * 65_536;

    private MeshletRegions() {}

    static void build(int[] indices, Submesh draw, int owner, float[] positions, int stride,
                      int maxVerts, int maxTris, Executor executor, List<Meshlet> meshlets, int[] ordered) {
        var jobs = new ArrayList<Job>();
        int end = draw.firstIndex() + draw.indexCount();
        try {
            for (int cursor = draw.firstIndex(); cursor < end; ) {
                int first = cursor;
                int count = Math.min(REGION_INDICES, end - first);
                var job = new Job(() -> buildRegion(indices, first, count, owner, positions, stride,
                    maxVerts, maxTris, ordered));
                executor.execute(job);
                jobs.add(job);
                cursor += count;
            }
        } finally {
            // A pipeline can itself run on the only worker of the supplied executor. Claim
            // queued jobs there as necessary and drain every accepted job before returning.
            for (Job job : jobs) {
                job.run();
                job.finished.join();
            }
        }
        for (Job job : jobs) {
            if (job.state() == java.util.concurrent.Future.State.FAILED) {
                Throwable cause = job.exceptionNow();
                if (cause instanceof RuntimeException e) throw e;
                if (cause instanceof Error e) throw e;
                throw new CompletionException(cause);
            }
            meshlets.addAll(job.resultNow());
        }
    }

    private static List<Meshlet> buildRegion(int[] indices, int first, int count, int owner,
                                             float[] positions, int stride, int maxVerts, int maxTris, int[] ordered) {
        // Assign dense IDs in first-use order. Scratch size depends on the region, including
        // when adjacent source triangles address widely separated parts of the vertex stream.
        int capacity = 1;
        while (capacity < count * 2) capacity <<= 1;
        int[] slots = new int[capacity];
        int[] original = new int[Math.min(count, positions.length / stride)];
        int[] local = new int[count];
        int vertices = 0;
        for (int i = 0; i < count; i++) {
            int vertex = indices[first + i];
            if (vertex < 0 || vertex >= positions.length / stride) {
                throw new IllegalArgumentException("Invalid meshlet vertex " + vertex);
            }
            int hash = vertex * 0x9e3779b9;
            int slot = (hash ^ (hash >>> 16)) & (capacity - 1);
            while (slots[slot] != 0 && original[slots[slot] - 1] != vertex) slot = (slot + 1) & (capacity - 1);
            if (slots[slot] == 0) {
                original[vertices] = vertex;
                slots[slot] = ++vertices;
            }
            local[i] = slots[slot] - 1;
        }
        var result = new ArrayList<Meshlet>();
        new MeshletBuilder(local, 0, count, positions, stride, maxVerts, maxTris,
            new MeshletBuilder.Workspace(vertices), original).build(owner, result, ordered, first);
        return result;
    }

    private static final class Job extends FutureTask<List<Meshlet>> {
        final CompletableFuture<Void> finished = new CompletableFuture<>();
        Job(Callable<List<Meshlet>> work) { super(work); }
        @Override protected void done() { finished.complete(null); }
    }
}
