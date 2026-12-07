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

/** Spatial regions write disjoint index ranges and publish descriptors in draw order. */
final class MeshletRegions {
    static final int MIN_DRAW_INDICES = 3 * 262_144;
    private static final int REGION_INDICES = 3 * 65_536;

    private static final int CELL_BITS = 5;
    private static final int CELLS = 1 << CELL_BITS;
    private static final int[] INTERLEAVED = new int[CELLS];
    static {
        for (int coordinate = 0; coordinate < CELLS; coordinate++) {
            for (int bit = 0; bit < CELL_BITS; bit++) {
                INTERLEAVED[coordinate] |= ((coordinate >>> bit) & 1) << (3 * bit);
            }
        }
    }

    private MeshletRegions() {}

    static void build(int[] indices, Submesh draw, int owner, float[] positions, int stride,
                      int maxVerts, int maxTris, Executor executor, List<Meshlet> meshlets, int[] ordered) {
        var jobs = new ArrayList<Job>();
        int[] spatial = spatialOrder(indices, draw, positions, stride);
        try {
            for (int cursor = 0; cursor < spatial.length; ) {
                int first = cursor;
                int count = Math.min(REGION_INDICES, spatial.length - first);
                var job = new Job(() -> buildRegion(spatial, first, count, owner, positions, stride,
                    maxVerts, maxTris, ordered, draw.firstIndex() + first));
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

    /** Stable counting sort by the 3D grid cell containing each triangle's centroid. */
    private static int[] spatialOrder(int[] indices, Submesh draw, float[] positions, int stride) {
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        int first = draw.firstIndex();
        int end = first + draw.indexCount();
        for (int i = first; i < end; i++) {
            int vertex = indices[i];
            if (vertex < 0 || vertex >= positions.length / stride)
                throw new IllegalArgumentException("Invalid meshlet vertex " + vertex);
            int start = vertex * stride;
            for (int axis = 0; axis < 3; axis++) {
                float value = positions[start + axis];
                if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite meshlet position");
                min[axis] = Math.min(min[axis], value);
                max[axis] = Math.max(max[axis], value);
            }
        }
        double[] scale = new double[3];
        for (int axis = 0; axis < 3; axis++) {
            if (max[axis] > min[axis]) scale[axis] = CELLS / (3 * (max[axis] - min[axis]));
            min[axis] *= 3;
        }
        int[] cursors = new int[CELLS * CELLS * CELLS];
        short[] cells = new short[draw.indexCount() / 3];
        for (int t = 0, i = first; i < end; t++, i += 3) {
            int a = indices[i] * stride, b = indices[i + 1] * stride, c = indices[i + 2] * stride;
            int cell = 0;
            for (int axis = 0; axis < 3; axis++) {
                double sum = (double) positions[a + axis] + positions[b + axis] + positions[c + axis];
                int coordinate = Math.clamp((int) ((sum - min[axis]) * scale[axis]), 0, CELLS - 1);
                cell |= INTERLEAVED[coordinate] << axis;
            }
            cells[t] = (short) cell;
            cursors[cell] += 3;
        }
        int next = 0;
        for (int i = 0; i < cursors.length; i++) {
            int size = cursors[i];
            cursors[i] = next;
            next += size;
        }
        int[] spatial = new int[draw.indexCount()];
        for (int t = 0; t < cells.length; t++) {
            int cell = cells[t];
            System.arraycopy(indices, first + 3 * t, spatial, cursors[cell], 3);
            cursors[cell] += 3;
        }
        return spatial;
    }

    private static List<Meshlet> buildRegion(int[] indices, int first, int count, int owner,
                                             float[] positions, int stride, int maxVerts, int maxTris,
                                             int[] ordered, int outputStart) {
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
            new MeshletBuilder.Workspace(vertices), original).build(owner, result, ordered, outputStart);
        return result;
    }

    private static final class Job extends FutureTask<List<Meshlet>> {
        final CompletableFuture<Void> finished = new CompletableFuture<>();
        Job(Callable<List<Meshlet>> work) { super(work); }
        @Override protected void done() { finished.complete(null); }
    }
}
