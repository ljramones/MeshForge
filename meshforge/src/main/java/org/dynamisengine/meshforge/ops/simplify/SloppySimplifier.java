package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;
import static org.dynamisengine.meshforge.ops.simplify.MeshSimplifier.StopReason.*;

/** Position-grid clustering adapted from meshoptimizer v1.0, copyright Arseny Kapoulkine (MIT). */
public final class SloppySimplifier {
    private SloppySimplifier() {}

    /**
     * Simplifies an indexed draw into original vertex IDs. Target and output capacity are in
     * indices. The grid error parameter is relative to the longest side of the active bounds.
     * LOCK and PROTECT both pin a vertex. If clustering removes its last incident triangle,
     * the input is retained and the result reports a topology stall. Output may alias indices.
     */
    public static MeshSimplifier.Result simplify(int[] output, int[] indices, float[] positions,
                                                  byte[] flags, int target, float maxError) {
        return simplify(output, indices, positions, flags, target, maxError, false);
    }

    static MeshSimplifier.Result simplify(int[] output, int[] indices, float[] positions,
                                          byte[] flags, int target, float maxError, boolean absoluteResult) {
        int vertices = positions.length / 3;
        if (positions.length % 3 != 0 || indices.length % 3 != 0 || output.length < indices.length
                || target < 0 || target > indices.length || target % 3 != 0 || !(maxError >= 0)
                || flags != null && flags.length != vertices) {
            throw new IllegalArgumentException("Invalid triangle list, target, flags or output capacity");
        }
        boolean[] active = new boolean[vertices];
        for (int v : indices) {
            if (v < 0 || v >= vertices) throw new IllegalArgumentException("Invalid vertex index " + v);
            active[v] = true;
        }
        if (indices.length == 0) return new MeshSimplifier.Result(0, 0, TARGET_REACHED);
        float[] xyz = new float[positions.length];
        double extent = normalize(xyz, positions, active, flags);
        if (target == indices.length) {
            System.arraycopy(indices, 0, output, 0, indices.length);
            return new MeshSimplifier.Result(indices.length, 0, TARGET_REACHED);
        }

        int[] gridIds = new int[vertices];
        Grid grid = selectGrid(gridIds, xyz, flags, indices, target / 3, maxError);
        if (grid.triangles == 0 && flags == null) {
            return new MeshSimplifier.Result(0, absoluteResult ? extent : 1, TARGET_REACHED);
        }
        encode(gridIds, xyz, flags, grid.resolution);
        int[] cells = new int[vertices];
        int count = numberCells(cells, gridIds, active);
        float[] quadrics = new float[Math.multiplyExact(count, CollapseQuadrics.STRIDE)];
        accumulateQuadrics(quadrics, indices, cells, xyz);
        // Dense cell IDs now cover all later lookups, so reuse the grid key storage.
        int[] representatives = gridIds;
        Arrays.fill(representatives, 0, count, -1);
        float[] errors = new float[count];
        for (int v = 0; v < vertices; v++) {
            if (!active[v]) continue;
            int cell = cells[v], q = cell * CollapseQuadrics.STRIDE;
            float weight = quadrics[q + CollapseQuadrics.WEIGHT];
            float value = CollapseQuadrics.evaluate(quadrics, q, xyz[3*v], xyz[3*v+1], xyz[3*v+2]);
            float error = Math.abs(value) * (weight == 0 ? 0 : 1 / weight);
            if (representatives[cell] < 0 || error < errors[cell]) {
                representatives[cell] = v;
                errors[cell] = error;
            }
        }
        int[] destination = flags != null && output == indices ? new int[indices.length] : output;
        int written = filterTriangles(destination, indices, cells, representatives, grid.triangles);
        if (flags != null) {
            boolean[] retained = new boolean[vertices];
            for (int i = 0; i < written; i++) retained[destination[i]] = true;
            for (int v = 0; v < vertices; v++) {
                if (active[v] && flags[v] != 0 && !retained[v]) {
                    System.arraycopy(indices, 0, output, 0, indices.length);
                    return new MeshSimplifier.Result(indices.length, 0, TOPOLOGY);
                }
            }
        }
        if (destination != output) System.arraycopy(destination, 0, output, 0, written);
        float maximum = 0;
        for (float error : errors) maximum = Math.max(maximum, error);
        double error = written == 0 ? 1 : Math.sqrt(maximum);
        return new MeshSimplifier.Result(written, absoluteResult ? error * extent : error,
            written <= target ? TARGET_REACHED : flags != null ? TOPOLOGY : ERROR_LIMIT);
    }

    private static double normalize(float[] xyz, float[] positions, boolean[] active, byte[] flags) {
        float[] lo = {Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE};
        float[] hi = {-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE};
        for (int v = 0; v < active.length; v++) {
            if (!active[v]) continue;
            if (flags != null && (flags[v] & ~(MeshSimplifier.LOCK | MeshSimplifier.PROTECT)) != 0)
                throw new IllegalArgumentException("Unknown vertex flags at " + v);
            for (int k = 0; k < 3; k++) {
                float p = positions[v*3 + k];
                if (!Float.isFinite(p)) throw new IllegalArgumentException("Non-finite position at " + v);
                lo[k] = Math.min(lo[k], p);
                hi[k] = Math.max(hi[k], p);
            }
        }
        double extent = Math.max((double)hi[0] - lo[0], Math.max((double)hi[1] - lo[1], (double)hi[2] - lo[2]));
        float scale = extent == 0 ? 0 : 1f / (float)extent;
        boolean wide = extent > Float.MAX_VALUE || !Float.isFinite(scale);
        for (int v = 0; v < active.length; v++) {
            if (!active[v]) continue;
            for (int k = 0, i = v*3; k < 3; k++, i++) {
                xyz[i] = wide ? (float)(((double)positions[i] - lo[k]) / extent) : (positions[i] - lo[k]) * scale;
            }
        }
        return extent;
    }

    private record Grid(int resolution, int triangles) {}

    private static Grid selectGrid(int[] cells, float[] xyz, byte[] flags, int[] indices, int goal, float error) {
        int lower = (int)(1f / Math.clamp(error, 0.001f, 1f)), upper = 1025;
        int below = 0, above = indices.length / 3;
        if (lower > 1 || flags != null) {
            encode(cells, xyz, flags, lower);
            below = survivors(cells, indices);
        }
        int next = (int)((float)Math.sqrt(goal / 2) + 0.5f);
        for (int pass = 0; pass < 15 && below < goal && upper - lower > 1; pass++) {
            int grid = Math.clamp(next, lower + 1, upper - 1);
            encode(cells, xyz, flags, grid);
            int triangles = survivors(cells, indices);
            float prediction = interpolate(goal, lower, below, grid, triangles, upper, above);
            if (triangles <= goal) {
                lower = grid;
                below = triangles;
            } else {
                upper = grid;
                above = triangles;
            }
            next = pass < 5 ? (int)(prediction + 0.5f) : (lower + upper) / 2;
        }
        return new Grid(lower, below);
    }

    private static float interpolate(float y, float x0, float y0, float x1, float y1, float x2, float y2) {
        float numerator = (y1-y) * (x1-x2) * (x1-x0) * (y2-y0);
        float denominator = (y2-y) * (x1-x2) * (y0-y1) + (y0-y) * (x1-x0) * (y1-y2);
        return x1 + (denominator == 0 ? 0 : numerator / denominator);
    }

    private static void encode(int[] cells, float[] xyz, byte[] flags, int grid) {
        float scale = grid - 1;
        for (int v = 0; v < cells.length; v++) {
            int x = (int)(xyz[3*v] * scale + .5f), y = (int)(xyz[3*v+1] * scale + .5f);
            int z = (int)(xyz[3*v+2] * scale + .5f);
            cells[v] = flags != null && flags[v] != 0 ? Integer.MIN_VALUE | v : x << 20 | y << 10 | z;
        }
    }

    private static int survivors(int[] cells, int[] indices) {
        int count = 0;
        for (int i = 0; i < indices.length; i += 3) {
            int a = cells[indices[i]], b = cells[indices[i+1]], c = cells[indices[i+2]];
            count += (a != b ? 1 : 0) & (b != c ? 1 : 0) & (a != c ? 1 : 0);
        }
        return count;
    }

    private static int tableSize(int n) {
        int size = 2;
        while (n > size * .75) size = Math.multiplyExact(size, 2);
        return size;
    }

    private static int numberCells(int[] cells, int[] keys, boolean[] active) {
        int[] table = new int[tableSize(keys.length)];
        int count = 0, mask = table.length - 1;
        for (int v = 0; v < keys.length; v++) {
            if (!active[v]) continue;
            int key = keys[v], h = (key ^ (key >>> 13)) * 0x5bd1e995;
            int slot = (h ^ (h >>> 15)) & mask;
            while (table[slot] != 0 && keys[table[slot] - 1] != key) slot = (slot + 1) & mask;
            if (table[slot] == 0) {
                table[slot] = v + 1;
                cells[v] = count++;
            } else {
                cells[v] = cells[table[slot] - 1];
            }
        }
        return count;
    }

    private static void accumulateQuadrics(float[] quadrics, int[] indices, int[] cells, float[] xyz) {
        float[] plane = new float[CollapseQuadrics.STRIDE];
        for (int i = 0; i < indices.length; i += 3) {
            int a = indices[i], b = indices[i + 1], c = indices[i + 2];
            int ca = cells[a], cb = cells[b], cc = cells[c];
            boolean single = ca == cb && cb == cc;
            CollapseQuadrics.triangle(plane, xyz, a, b, c, single ? 3 : 1);
            addPlane(quadrics, ca, plane);
            if (!single) {
                addPlane(quadrics, cb, plane);
                addPlane(quadrics, cc, plane);
            }
        }
    }

    private static void addPlane(float[] quadrics, int cell, float[] plane) {
        int base = cell * CollapseQuadrics.STRIDE;
        for (int k = 0; k < CollapseQuadrics.STRIDE; k++) quadrics[base + k] += plane[k];
    }

    private static int filterTriangles(int[] output, int[] indices, int[] cells, int[] reps, int survivingTriangles) {
        int[] table = new int[tableSize(survivingTriangles)];
        int written = 0, mask = table.length - 1;
        for (int i = 0; i < indices.length; i += 3) {
            int a = reps[cells[indices[i]]], b = reps[cells[indices[i+1]]], c = reps[cells[indices[i+2]]];
            if (a == b || b == c || c == a) continue;
            if (b < a && b < c) {
                int t = a; a = b; b = c; c = t;
            } else if (c < a && c < b) {
                int t = c; c = b; b = a; a = t;
            }
            int slot = (a * 73856093 ^ b * 19349663 ^ c * 83492791) & mask;
            while (table[slot] != 0) {
                int j = table[slot] - 1;
                if (a == output[j] && b == output[j+1] && c == output[j+2]) break;
                slot = (slot + 1) & mask;
            }
            if (table[slot] != 0) continue;
            table[slot] = written + 1;
            output[written++] = a;
            output[written++] = b;
            output[written++] = c;
        }
        return written;
    }
}
