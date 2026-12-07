package org.dynamisengine.meshforge.ops.weld;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.ops.generate.RemoveDegeneratesOp;
import org.dynamisengine.meshforge.ops.optimize.CompactVerticesOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import org.dynamisengine.meshforge.ops.parallel.MeshRegions;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Welds vertices within a position tolerance when their remaining attributes and morph deltas match.
 * Neighbor-cell checks cover positions on opposite sides of a quantization boundary.
 * Only surviving representatives participate in later distance comparisons.
 */
public final class WeldVerticesOp implements MeshOp {
    // Below this size, the sorted-cell lookup is cheaper to run on the caller.
    private static final int PARALLEL_LOOKUP_VERTICES = 1 << 17;
    private final float tolerance;
    private final boolean relativeToBounds;
    private static final ThreadLocal<java.lang.ref.WeakReference<WeldWorkBuffers>> WORK_BUFFERS = new ThreadLocal<>();

    /**
     * Creates a new {@code WeldVerticesOp} instance.
     * @param epsilon parameter value
     */
    public WeldVerticesOp(float epsilon) {
        this(epsilon, false);
    }

    /** Uses the factor times max(1, the finite XYZ bounds diagonal) as the positional tolerance. */
    public static WeldVerticesOp relativeToBounds(float factor) {
        return new WeldVerticesOp(factor, true);
    }

    private WeldVerticesOp(float epsilon, boolean relativeToBounds) {
        if (!(epsilon > 0) || !Float.isFinite(epsilon)) {
            throw new IllegalArgumentException("epsilon must be > 0");
        }
        this.tolerance = epsilon;
        this.relativeToBounds = relativeToBounds;
    }

    @Override
    public String identity() {
        return MeshOp.super.identity() + "(" + (relativeToBounds ? "relative=" : "absolute=") + tolerance + ")";
    }

    @Override
    /**
     * Executes apply.
     * @param mesh parameter value
     * @param context parameter value
     * @return resulting value
     */
    public MeshData apply(MeshData mesh, MeshContext context) {
        int[] indices = mesh.indicesOrNull();
        if (indices == null || indices.length == 0) {
            publishIdentity(context, new int[mesh.vertexCount()]);
            return mesh;
        }

        VertexAttributeView position = require(mesh, AttributeSemantic.POSITION, 0);
        float[] pos = requireFloat(position, "POSITION");
        int posComps = position.format().components();
        if (posComps < 3) {
            throw new IllegalStateException("POSITION[0] must have at least 3 components");
        }

        int vertexCount = mesh.vertexCount();
        double epsilon = relativeToBounds ? tolerance * Math.max(1.0, diagonal(pos, posComps)) : tolerance;
        double epsilonSquared = epsilon * epsilon;
        double maxCoordinate = 0;
        for (int i = 0; i < pos.length; i += posComps) {
            if (!Float.isFinite(pos[i]) || !Float.isFinite(pos[i + 1]) || !Float.isFinite(pos[i + 2])) continue;
            for (int axis = 0; axis < 3; axis++) {
                maxCoordinate = Math.max(maxCoordinate, Math.abs(pos[i + axis]));
            }
        }
        // Center grid-aligned positions and keep the signed coordinates inside 21 bits,
        // including both ends of each epsilon search interval.
        double width = Math.max(16 * epsilon, Math.scalb(maxCoordinate, -19));
        int capacity = tableCapacityFor(Math.multiplyExact(vertexCount, 2));
        int mask = capacity - 1;
        WeldWorkBuffers work = buffers();
        work.ensure(vertexCount, capacity);
        Arrays.fill(work.head, 0, capacity, 0);
        int[] representative = new int[vertexCount];
        VertexSeams seams = posComps == 3 && mesh.schema().attributeCount() == 1 && mesh.morphTargets().isEmpty()
            ? null : new VertexSeams(mesh, position);
        var grid = new Grid(pos, posComps, width, epsilon, epsilonSquared, work, mask, seams);
        int blocks = MeshRegions.vertexBlocks(vertexCount);
        if (blocks == 1) {
            for (int v = 0; v < vertexCount; v++) {
                representative[v] = grid.firstMatch(v, null, false);
                if (representative[v] == v) grid.insert(v, false);
            }
        } else {
            // Immutable cell lists, ascending by source ID. Find the first possible representative
            // independently, then resolve only non-transitive chains in source order.
            for (int v = vertexCount - 1; v >= 0; v--) grid.insert(v, true);
            if (vertexCount >= PARALLEL_LOOKUP_VERTICES && !MeshRegions.singleWorker(context.executor())) {
                MeshRegions.run(context.executor(), blocks, r -> {
                    int start = r * MeshRegions.BLOCK;
                    int end = start + Math.min(MeshRegions.BLOCK, vertexCount - start);
                    grid.findRepresentatives(representative, start, end);
                });
            } else {
                grid.findRepresentatives(representative, 0, vertexCount);
            }
            for (int v = 0; v < vertexCount; v++) {
                int first = representative[v];
                if (representative[first] != first) representative[v] = grid.firstMatch(v, representative, true);
            }
        }

        boolean changed = false;
        for (int index : indices) {
            if (representative[index] != index) {
                changed = true;
                break;
            }
        }
        if (!changed) {
            publishIdentity(context, representative);
            return mesh;
        }

        // Keep only referenced representatives, in their original vertex order.
        int[] oldToNew = new int[vertexCount];
        Arrays.fill(oldToNew, -1);
        for (int index : indices) {
            oldToNew[representative[index]] = 0;
        }
        int kept = 0;
        for (int v = 0; v < vertexCount; v++) {
            if (oldToNew[v] >= 0) {
                oldToNew[v] = kept++;
            }
        }
        int[] remapped = new int[indices.length];
        for (int i = 0; i < indices.length; i++) remapped[i] = oldToNew[representative[indices[i]]];
        MeshData compacted = CompactVerticesOp.reorderAndCompact(mesh, remapped, oldToNew, kept);
        compacted.setBounds(null);
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            representative[vertex] = oldToNew[representative[vertex]];
        }
        context.put("weld.vertexRemap", representative);
        return RemoveDegeneratesOp.removeCollapsed(compacted);
    }

    private static WeldWorkBuffers buffers() {
        var cached = WORK_BUFFERS.get();
        WeldWorkBuffers work = cached == null ? null : cached.get();
        if (work == null) {
            work = new WeldWorkBuffers();
            WORK_BUFFERS.set(new java.lang.ref.WeakReference<>(work));
        }
        return work;
    }

    private static final class Grid {
        final float[] pos;
        final int posComps, mask;
        final double scale, epsilon, epsilonSquared;
        final WeldWorkBuffers work;
        final VertexSeams seams;

        Grid(float[] pos, int posComps, double width, double epsilon, double epsilonSquared,
             WeldWorkBuffers work, int mask, VertexSeams seams) {
            this.pos = pos;
            this.posComps = posComps;
            this.scale = 1.0 / width;
            this.epsilon = epsilon;
            this.epsilonSquared = epsilonSquared;
            this.work = work;
            this.mask = mask;
            this.seams = seams;
        }

        void findRepresentatives(int[] representative, int start, int end) {
            for (int v = start; v < end; v++) representative[v] = firstMatch(v, null, true);
        }

        int firstMatch(int vertex, int[] survivors, boolean sorted) {
            int p = vertex * posComps;
            double x = pos[p], y = pos[p + 1], z = pos[p + 2];
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                return vertex;
            }
            if (sorted && work.interiorSlot[vertex] >= 0)
                return scan(vertex, work.interiorSlot[vertex], x, y, z, vertex, survivors, true);
            int best = vertex;
            int endX = cell(x + epsilon), endY = cell(y + epsilon), endZ = cell(z + epsilon);
            int startY = cell(y - epsilon), startZ = cell(z - epsilon);
            for (int ix = cell(x - epsilon); ix <= endX; ix++) {
                for (int iy = startY; iy <= endY; iy++) {
                    for (int iz = startZ; iz <= endZ; iz++) {
                        int slot = slot(key(ix, iy, iz));
                        best = scan(vertex, slot, x, y, z, best, survivors, sorted);
                    }
                }
            }
            return best;
        }

        private int scan(int vertex, int slot, double x, double y, double z, int best,
                         int[] survivors, boolean sorted) {
            for (int link = work.head[slot]; link != 0; link = work.next[link - 1]) {
                int other = link - 1;
                if (sorted && other >= best) break;
                if (other >= best || survivors != null && survivors[other] != other) continue;
                int q = other * posComps;
                double dx = x - pos[q], dy = y - pos[q + 1], dz = z - pos[q + 2];
                if (dx * dx + dy * dy + dz * dz <= epsilonSquared && (seams == null || seams.match(vertex, other))) {
                    best = other;
                }
            }
            return best;
        }

        void insert(int vertex, boolean trackInterior) {
            int p = vertex * posComps;
            double x = pos[p], y = pos[p + 1], z = pos[p + 2];
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return;
            double gx = x * scale, gy = y * scale, gz = z * scale;
            int ix = (int) Math.floor(gx + 0.5), iy = (int) Math.floor(gy + 0.5), iz = (int) Math.floor(gz + 0.5);
            long key = key(ix, iy, iz);
            int slot = slot(key);
            if (trackInterior) {
                // Normalized coordinates are bounded by 2^19. Allow two ulps at 2^20
                // for the position and epsilon multiplications before skipping adjacent cells.
                double margin = 0.5 - epsilon * scale - 2 * Math.ulp(0x1p20);
                work.interiorSlot[vertex] = Math.abs(gx - ix) < margin && Math.abs(gy - iy) < margin
                    && Math.abs(gz - iz) < margin ? slot : -1;
            }
            work.keys[slot] = key;
            work.next[vertex] = work.head[slot];
            work.head[slot] = vertex + 1;
        }

        private int cell(double coordinate) {
            return (int) Math.floor(coordinate * scale + 0.5);
        }

        private static long key(int x, int y, int z) {
            return ((long) x << 42) | ((y & 0x1fffffL) << 21) | (z & 0x1fffffL);
        }

        private int slot(long key) {
            int slot = mixToIndex(key, mask);
            while (work.head[slot] != 0 && work.keys[slot] != key) slot = (slot + 1) & mask;
            return slot;
        }
    }

    private static void publishIdentity(MeshContext context, int[] remap) {
        java.util.Arrays.setAll(remap, i -> i);
        context.put("weld.vertexRemap", remap);
    }

    private static double diagonal(float[] positions, int stride) {
        float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
        float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int i = 0; i < positions.length; i += stride) {
            float x = positions[i], y = positions[i + 1], z = positions[i + 2];
            if (!Float.isFinite(x) || !Float.isFinite(y) || !Float.isFinite(z)) continue;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        if (minX > maxX) return 0;
        double dx = (double) maxX - minX, dy = (double) maxY - minY, dz = (double) maxZ - minZ;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private static int tableCapacityFor(int minEntries) {
        int cap = 16;
        while (cap < minEntries && cap > 0) {
            cap <<= 1;
        }
        if (cap <= 0) {
            throw new IllegalStateException("Weld table capacity overflow");
        }
        return cap;
    }

    private static int mixToIndex(long hash, int mask) {
        hash ^= (hash >>> 33);
        hash *= 0xff51afd7ed558ccdL;
        hash ^= (hash >>> 33);
        hash *= 0xc4ceb9fe1a85ec53L;
        hash ^= (hash >>> 33);
        return ((int) hash) & mask;
    }

    private static VertexAttributeView require(MeshData mesh, AttributeSemantic semantic, int setIndex) {
        if (!mesh.has(semantic, setIndex)) {
            throw new IllegalStateException("Missing required attribute: " + semantic + "[" + setIndex + "]");
        }
        return mesh.attribute(semantic, setIndex);
    }

    private static float[] requireFloat(VertexAttributeView view, String label) {
        float[] values = view.rawFloatArrayOrNull();
        if (values == null) {
            throw new IllegalStateException(label + " must be float-backed");
        }
        return values;
    }

    /** Position XYZ uses the weld tolerance. Every other authored component must agree. */
    private static final class VertexSeams {
        private final VertexAttributeView[] attributes;
        private final VertexAttributeView position;
        private final java.nio.FloatBuffer[] morphStreams;

        VertexSeams(MeshData mesh, VertexAttributeView position) {
            this.position = position;
            attributes = mesh.schema().entries().stream()
                .filter(entry -> !entry.getKey().equals(position.key()))
                .map(entry -> mesh.attribute(entry.getKey()))
                .toArray(VertexAttributeView[]::new);
            List<java.nio.FloatBuffer> streams = new ArrayList<>();
            for (MorphTarget target : mesh.morphTargets()) {
                streams.add(target.positionView());
                var normals = target.normalView();
                var tangents = target.tangentView();
                if (normals != null) {
                    streams.add(normals);
                }
                if (tangents != null) {
                    streams.add(tangents);
                }
            }
            morphStreams = streams.toArray(java.nio.FloatBuffer[]::new);
        }

        boolean match(int a, int b) {
            for (int c = 3; c < position.format().components(); c++) {
                if (Float.compare(position.getFloat(a, c), position.getFloat(b, c)) != 0) {
                    return false;
                }
            }
            for (VertexAttributeView attr : attributes) {
                int components = attr.format().components();
                float[] values = attr.rawFloatArrayOrNull();
                if (values != null) {
                    if (!Arrays.equals(values, a * components, (a + 1) * components,
                                       values, b * components, (b + 1) * components)) {
                        return false;
                    }
                } else {
                    for (int c = 0; c < components; c++) {
                        if (attr.getInt(a, c) != attr.getInt(b, c)) {
                            return false;
                        }
                    }
                }
            }
            for (var values : morphStreams) {
                for (int k = 0; k < 3; k++) if (Float.compare(values.get(a*3+k), values.get(b*3+k)) != 0) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class WeldWorkBuffers {
        long[] keys;
        int[] head;
        int[] next, interiorSlot;

        void ensure(int vertices, int slots) {
            if (keys == null || keys.length < slots) {
                keys = new long[slots];
                head = new int[slots];
            }
            if (next == null || next.length < vertices) {
                next = new int[vertices];
                interiorSlot = new int[vertices];
            }
        }
    }
}
