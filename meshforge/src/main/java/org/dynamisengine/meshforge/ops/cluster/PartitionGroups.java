// Adapted from meshoptimizer v1.0, partition.cpp at 73583c3.
// Copyright (c) 2016-2025 Arseny Kapoulkine. MIT license, see META-INF/LICENSE-meshoptimizer.txt.
package org.dynamisengine.meshforge.ops.cluster;

import java.util.Arrays;

/** Mutable state of one native-order agglomerative partition. All IDs index flat arrays. */
final class PartitionGroups {
    private final int count, target, limit;
    private final boolean spatial;
    private final int[] group, next, size, vertices, heap, priority;
    private final float[] x, y, z, radius;
    private final int[] edgeStart;
    private int[] neighbors, weight;
    private int pending;

    PartitionGroups(int count, int target, boolean spatial) {
        this.count = count;
        this.target = target;
        this.limit = (int) Math.min(count, (long) target + target / 3);
        this.spatial = spatial;
        group = new int[count];
        next = new int[count];
        Arrays.fill(next, -1);
        size = new int[count];
        vertices = new int[count];
        heap = new int[count];
        priority = new int[count];
        edgeStart = new int[count + 1];
        x = new float[count];
        y = new float[count];
        z = new float[count];
        radius = new float[count];
    }

    ClusterPartition.Result build(int[] indices, int[] offsets, int vertexCount, float[] points, int stride) {
        buildAdjacency(indices, offsets, vertexCount);
        for (int i = 0; i < count; i++) {
            group[i] = i;
            size[i] = 1;
            vertices[i] = offsets[i + 1] - offsets[i];
            if (spatial) initBounds(i, indices, offsets[i], offsets[i + 1], points, stride);
            push(i);
        }
        int[] shared = new int[count];
        int[] candidates = new int[count];
        while (pending > 0) {
            int id = pop();
            if (size[id] == 0) continue;
            for (int i = id; i >= 0; i = next[i]) group[i] = -1;
            if (size[id] >= target) continue;

            // Accumulate countShared for every neighbor in one traversal, preserving
            // the native order of first encounters when two scores compare equal.
            int n = 0;
            for (int i = id; i >= 0; i = next[i]) {
                for (int e = edgeStart[i]; e < edgeStart[i + 1]; e++) {
                    int other = group[neighbors[e]];
                    if (other < 0 || size[other] > limit - size[id]) continue;
                    if (shared[other] == 0) candidates[n++] = other;
                    shared[other] += weight[e];
                }
            }
            float inv = 1f / sqrt(vertices[id]);
            int best = -1, common = 0;
            float bestScore = 0;
            for (int i = 0; i < n; i++) {
                int other = candidates[i];
                float score = shared[other] * (inv + 1f / sqrt(vertices[other]));
                if (spatial) score *= 1f + 0.4f * boundsScore(id, other);
                if (score > bestScore) {
                    best = other;
                    bestScore = score;
                    common = shared[other];
                }
                shared[other] = 0;
            }
            if (best < 0) continue;
            join(id, best);
            vertices[id] = Math.max(1, vertices[id] + vertices[best] - common);
            for (int i = id; i >= 0; i = next[i]) group[i] = id;
            push(id);
        }

        if (spatial) {
            int roots = 0;
            for (int i = 0; i < count; i++) if (size[i] != 0) heap[roots++] = i;
            mergeSpatial(0, roots, 0);
        }
        int groups = 0;
        for (int i = 0; i < count; i++) {
            if (size[i] == 0) continue;
            for (int j = i; j >= 0; j = next[j]) group[j] = groups;
            groups++;
        }
        return new ClusterPartition.Result(groups, group);
    }

    private void buildAdjacency(int[] indices, int[] offsets, int vertexCount) {
        int used = offsets[count];
        int[] refEnd = new int[vertexCount + 1];
        for (int i = 0; i < used; i++) refEnd[indices[i] + 1]++;
        for (int v = 1; v <= vertexCount; v++) refEnd[v] += refEnd[v - 1];
        int[] cursor = Arrays.copyOf(refEnd, vertexCount);
        int[] refs = new int[used];
        for (int i = 0; i < count; i++)
            for (int j = offsets[i]; j < offsets[i + 1]; j++) refs[cursor[indices[j]]++] = i;

        int[] slot = new int[count];
        Arrays.fill(slot, -1);
        int capacity = (int) Math.min(used, (long) count * 8);
        neighbors = new int[capacity];
        weight = new int[capacity];
        int edges = 0;
        for (int i = 0; i < count; i++) {
            int start = edges;
            for (int j = offsets[i]; j < offsets[i + 1]; j++) {
                int v = indices[j];
                for (int k = refEnd[v]; k < refEnd[v + 1]; k++) {
                    int other = refs[k];
                    if (other == i) continue;
                    if (slot[other] < start) {
                        if (edges == neighbors.length) {
                            int length = Math.addExact(edges, Math.max(8, edges / 2));
                            neighbors = Arrays.copyOf(neighbors, length);
                            weight = Arrays.copyOf(weight, length);
                        }
                        slot[other] = edges;
                        neighbors[edges++] = other;
                    }
                    weight[slot[other]]++;
                }
            }
            edgeStart[i + 1] = edges;
        }
    }

    // Priority belongs to each heap entry. A root absorbed by another group can still
    // have an old entry in the heap. Match upstream's strict comparisons for equal keys.
    private void push(int id) {
        int key = vertices[id];
        int i = pending++;
        while (i > 0) {
            int parent = (i - 1) / 2;
            if (key >= priority[parent]) break;
            heap[i] = heap[parent];
            priority[i] = priority[parent];
            i = parent;
        }
        heap[i] = id;
        priority[i] = key;
    }

    private int pop() {
        int result = heap[0];
        int last = heap[--pending], key = priority[pending];
        int i = 0;
        while (i < pending / 2) {
            int child = i * 2 + 1;
            if (child + 1 < pending && priority[child + 1] < priority[child]) child++;
            if (priority[child] >= key) break;
            heap[i] = heap[child];
            priority[i] = priority[child];
            i = child;
        }
        heap[i] = last;
        priority[i] = key;
        return result;
    }

    private static float sqrt(float n) { return (float) Math.sqrt(n); }

    private void initBounds(int id, int[] indices, int start, int end, float[] points, int stride) {
        float cx = 0, cy = 0, cz = 0;
        for (int j = start; j < end; j++) {
            int p = indices[j] * stride;
            cx += points[p];
            cy += points[p + 1];
            cz += points[p + 2];
        }
        cx /= end - start;
        cy /= end - start;
        cz /= end - start;
        x[id] = cx;
        y[id] = cy;
        z[id] = cz;
        float r2 = 0;
        for (int j = start; j < end; j++) {
            int p = indices[j] * stride;
            float dx = points[p] - cx, dy = points[p + 1] - cy, dz = points[p + 2] - cz;
            r2 = Math.max(r2, dx * dx + dy * dy + dz * dz);
        }
        radius[id] = sqrt(r2);
    }

    private float boundsScore(int id, int other) {
        float dx = x[other] - x[id], dy = y[other] - y[id], dz = z[other] - z[id];
        float d = sqrt(dx * dx + dy * dy + dz * dz);
        float a = radius[id], b = radius[other];
        float merged = d + a < b ? b : d + b < a ? a : (d + b + a) / 2;
        return merged > 0 ? a / merged : 0;
    }

    private void join(int into, int from) {
        int tail = into;
        while (next[tail] >= 0) tail = next[tail];
        next[tail] = from;
        size[into] += size[from];
        size[from] = 0;
        if (!spatial) return;
        float dx = x[from] - x[into], dy = y[from] - y[into], dz = z[from] - z[into];
        float d = sqrt(dx * dx + dy * dy + dz * dz);
        float a = radius[into], b = radius[from];
        if (d + a < b) {
            x[into] = x[from];
            y[into] = y[from];
            z[into] = z[from];
            radius[into] = b;
        } else if (d + b > a) {
            float k = d > 0 ? (d + b - a) / (2 * d) : 0;
            x[into] += dx * k;
            y[into] += dy * k;
            z[into] += dz * k;
            radius[into] = (d + b + a) / 2;
        }
    }

    private void mergeSpatial(int first, int end, int depth) {
        int total = 0;
        for (int i = first; i < end; i++) total += size[heap[i]];
        if (total <= limit || end - first <= 8) {
            for (int i = first; i < end; i++) {
                int id = heap[i];
                if (size[id] == 0 || size[id] >= target) continue;
                int best = -1;
                float bestScore = -1;
                for (int j = first; j < end; j++) {
                    int other = heap[j];
                    if (other == id || size[other] == 0 || size[other] > limit - size[id]) continue;
                    float score = boundsScore(id, other);
                    if (score > bestScore) {
                        best = other;
                        bestScore = score;
                    }
                }
                if (best >= 0) join(best, id);
            }
            return;
        }

        // Welford variances choose the split axis. The unconditional swap is part of
        // upstream's ordering even when the element does not advance the split point.
        float mx = 0, my = 0, mz = 0, vx = 0, vy = 0, vz = 0;
        for (int i = first; i < end; i++) {
            int id = heap[i];
            float inv = 1f / (i - first + 1);
            float dx = x[id] - mx, dy = y[id] - my, dz = z[id] - mz;
            mx += dx * inv;
            my += dy * inv;
            mz += dz * inv;
            vx += dx * (x[id] - mx);
            vy += dy * (y[id] - my);
            vz += dz * (z[id] - mz);
        }
        float[] axis = vx >= vy && vx >= vz ? x : vy >= vz ? y : z;
        float split = axis == x ? mx : axis == y ? my : mz;
        int middle = first;
        for (int i = first; i < end; i++) {
            int id = heap[i];
            heap[i] = heap[middle];
            heap[middle] = id;
            if (axis[id] < split) middle++;
        }
        if (middle - first <= 4 || end - middle <= 4 || depth >= 40) middle = first + (end - first) / 2;
        mergeSpatial(first, middle, depth + 1);
        mergeSpatial(middle, end, depth + 1);
    }
}
