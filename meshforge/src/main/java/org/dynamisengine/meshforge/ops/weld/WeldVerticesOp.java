package org.dynamisengine.meshforge.ops.weld;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.ops.generate.RemoveDegeneratesOp;
import org.dynamisengine.meshforge.ops.optimize.CompactVerticesOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Welds vertices within a position tolerance when their remaining attributes and morph deltas match.
 * Neighbor-cell checks cover positions on opposite sides of a quantization boundary.
 * Only surviving representatives participate in later distance comparisons.
 */
public final class WeldVerticesOp implements MeshOp {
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
        MemorySegment pos = requireFloat(position, "POSITION");
        int posComps = position.format().components();
        if (posComps < 3) {
            throw new IllegalStateException("POSITION[0] must have at least 3 components");
        }

        int vertexCount = mesh.vertexCount();
        double epsilon = relativeToBounds ? tolerance * Math.max(1.0, diagonal(pos, posComps)) : tolerance;
        double epsilonSquared = epsilon * epsilon;
        double maxCoordinate = 0;
        for (int i = 0; i < pos.byteSize() / Float.BYTES; i += posComps) {
            if (!Float.isFinite(pos.getAtIndex(JAVA_FLOAT, i)) || !Float.isFinite(pos.getAtIndex(JAVA_FLOAT, i + 1)) || !Float.isFinite(pos.getAtIndex(JAVA_FLOAT, i + 2))) continue;
            for (int axis = 0; axis < 3; axis++) {
                maxCoordinate = Math.max(maxCoordinate, Math.abs(pos.getAtIndex(JAVA_FLOAT, i + axis)));
            }
        }
        // A bounds-relative epsilon is one millionth of the mesh extent. Wider cells
        // keep isolated vertices away from cell borders, reducing empty neighbor probes.
        double width = Math.max(relativeToBounds ? 16 * epsilon : epsilon, Math.scalb(maxCoordinate, -20));
        int capacity = tableCapacityFor(Math.multiplyExact(vertexCount, 2));
        int mask = capacity - 1;
        var cached = WORK_BUFFERS.get();
        WeldWorkBuffers work = cached == null ? null : cached.get();
        if (work == null) {
            work = new WeldWorkBuffers();
            WORK_BUFFERS.set(new java.lang.ref.WeakReference<>(work));
        }
        work.ensure(vertexCount, capacity);
        Arrays.fill(work.tableCellIndex, 0, capacity, -1);
        int cellCount = 0;
        int[] representative = new int[vertexCount];
        VertexSeams seams = posComps == 3 && mesh.schema().attributeCount() == 1 && mesh.morphTargets().isEmpty()
            ? null : new VertexSeams(mesh, position);

        for (int vertex = 0; vertex < vertexCount; vertex++) {
            int p = vertex * posComps;
            double x = pos.getAtIndex(JAVA_FLOAT, p), y = pos.getAtIndex(JAVA_FLOAT, p + 1), z = pos.getAtIndex(JAVA_FLOAT, p + 2);
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
                representative[vertex] = vertex;
                continue;
            }
            int best = vertex;
            long endX = cell(x + epsilon, width), endY = cell(y + epsilon, width), endZ = cell(z + epsilon, width);
            for (long ix = cell(x - epsilon, width); ix <= endX; ix++) {
                for (long iy = cell(y - epsilon, width); iy <= endY; iy++) {
                    for (long iz = cell(z - epsilon, width); iz <= endZ; iz++) {
                        int bucket = findCell(ix, iy, iz, work.tableHashes, work.tableCellIndex, mask,
                            work.cellQx, work.cellQy, work.cellQz);
                        if (bucket < 0) continue;
                        for (int other = work.cellHead[bucket]; other >= 0; other = work.vertexNext[other]) {
                            if (other >= best) continue;
                            int q = other * posComps;
                            double dx = x - pos.getAtIndex(JAVA_FLOAT, q), dy = y - pos.getAtIndex(JAVA_FLOAT, q + 1), dz = z - pos.getAtIndex(JAVA_FLOAT, q + 2);
                            if (dx * dx + dy * dy + dz * dz <= epsilonSquared && (seams == null || seams.match(vertex, other))) {
                                best = other;
                            }
                        }
                    }
                }
            }
            representative[vertex] = best;
            if (best == vertex) {
                long ix = cell(x, width), iy = cell(y, width), iz = cell(z, width);
                int bucket = getOrInsertCell(ix, iy, iz, hashCell(ix, iy, iz), work.tableHashes, work.tableCellIndex,
                    mask, work.cellQx, work.cellQy, work.cellQz, cellCount);
                if (bucket == cellCount) {
                    work.cellHead[cellCount++] = -1;
                }
                work.vertexNext[vertex] = work.cellHead[bucket];
                work.cellHead[bucket] = vertex;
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
        for (int i = 0; i < indices.length; i++) {
            remapped[i] = oldToNew[representative[indices[i]]];
        }
        MeshData compacted = CompactVerticesOp.reorderAndCompact(mesh, remapped, oldToNew, kept);
        compacted.setBounds(null);
        for (int vertex = 0; vertex < vertexCount; vertex++) {
            representative[vertex] = oldToNew[representative[vertex]];
        }
        context.put("weld.vertexRemap", representative);
        return RemoveDegeneratesOp.removeCollapsed(compacted);
    }

    private static void publishIdentity(MeshContext context, int[] remap) {
        java.util.Arrays.setAll(remap, i -> i);
        context.put("weld.vertexRemap", remap);
    }

    private static double diagonal(MemorySegment positions, int stride) {
        float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
        float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int i = 0; i < positions.byteSize() / Float.BYTES; i += stride) {
            float x = positions.getAtIndex(JAVA_FLOAT, i), y = positions.getAtIndex(JAVA_FLOAT, i + 1), z = positions.getAtIndex(JAVA_FLOAT, i + 2);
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

    private static int getOrInsertCell(
        long qx,
        long qy,
        long qz,
        long hash,
        long[] tableHashes,
        int[] tableCellIndex,
        int mask,
        long[] cellQx,
        long[] cellQy,
        long[] cellQz,
        int nextCell
    ) {
        int slot = mixToIndex(hash, mask);
        while (true) {
            int cell = tableCellIndex[slot];
            if (cell == -1) {
                tableCellIndex[slot] = nextCell;
                tableHashes[slot] = hash;
                cellQx[nextCell] = qx;
                cellQy[nextCell] = qy;
                cellQz[nextCell] = qz;
                return nextCell;
            }
            if (tableHashes[slot] == hash &&
                cellQx[cell] == qx &&
                cellQy[cell] == qy &&
                cellQz[cell] == qz) {
                return cell;
            }
            slot = (slot + 1) & mask;
        }
    }

    private static int findCell(
        long qx,
        long qy,
        long qz,
        long[] tableHashes,
        int[] tableCellIndex,
        int mask,
        long[] cellQx,
        long[] cellQy,
        long[] cellQz
    ) {
        long hash = hashCell(qx, qy, qz);
        int slot = mixToIndex(hash, mask);
        while (true) {
            int cell = tableCellIndex[slot];
            if (cell == -1) {
                return -1;
            }
            if (tableHashes[slot] == hash &&
                cellQx[cell] == qx &&
                cellQy[cell] == qy &&
                cellQz[cell] == qz) {
                return cell;
            }
            slot = (slot + 1) & mask;
        }
    }

    private static long cell(double coordinate, double width) {
        return (long) Math.floor(coordinate / width);
    }

    private static long hashCell(long x, long y, long z) {
        long h = 0x9e3779b97f4a7c15L;
        h ^= x;
        h *= 0x100000001b3L;
        h ^= y;
        h *= 0x100000001b3L;
        h ^= z;
        h *= 0x100000001b3L;
        return h;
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

    private static MemorySegment requireFloat(VertexAttributeView view, String label) {
        var values = view.segment();
        if (view.format().kind() != org.dynamisengine.meshforge.core.attr.VertexFormat.ScalarKind.FLOAT) {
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
        long[] tableHashes;
        int[] tableCellIndex;
        long[] cellQx;
        long[] cellQy;
        long[] cellQz;
        int[] cellHead;
        int[] vertexNext;

        void ensure(int vertexCount, int tableCapacity) {
            if (tableHashes == null || tableHashes.length < tableCapacity) {
                tableHashes = new long[tableCapacity];
                tableCellIndex = new int[tableCapacity];
            }
            if (cellHead == null || cellHead.length < vertexCount) {
                cellQx = new long[vertexCount];
                cellQy = new long[vertexCount];
                cellQz = new long[vertexCount];
                cellHead = new int[vertexCount];
                vertexNext = new int[vertexCount];
            }
        }
    }
}
