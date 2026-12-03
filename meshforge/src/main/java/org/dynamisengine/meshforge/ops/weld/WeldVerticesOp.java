package org.dynamisengine.meshforge.ops.weld;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.ops.optimize.CompactVerticesOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Welds vertices within a position tolerance when their remaining attributes and morph deltas match.
 * Neighbor-cell checks cover positions on opposite sides of a quantization boundary.
 * Spatial lookup and union-find arrays are reused per thread.
 */
public final class WeldVerticesOp implements MeshOp {
    private static final int[][] FORWARD_NEIGHBOR_OFFSETS = new int[][] {
        {1, 0, 0},
        {1, 1, 0},
        {1, -1, 0},
        {1, 0, 1},
        {1, 0, -1},
        {1, 1, 1},
        {1, 1, -1},
        {1, -1, 1},
        {1, -1, -1},
        {0, 1, 0},
        {0, 1, 1},
        {0, 1, -1},
        {0, 0, 1}
    };

    private final float epsilon;
    private static final ThreadLocal<WeldWorkBuffers> WORK_BUFFERS =
        ThreadLocal.withInitial(WeldWorkBuffers::new);

    /**
     * Creates a new {@code WeldVerticesOp} instance.
     * @param epsilon parameter value
     */
    public WeldVerticesOp(float epsilon) {
        if (epsilon <= 0.0f) {
            throw new IllegalArgumentException("epsilon must be > 0");
        }
        this.epsilon = epsilon;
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
            return mesh;
        }

        VertexAttributeView position = require(mesh, AttributeSemantic.POSITION, 0);
        float[] pos = requireFloat(position, "POSITION");
        int posComps = position.format().components();
        if (posComps < 3) {
            throw new IllegalStateException("POSITION[0] must have at least 3 components");
        }

        int vertexCount = mesh.vertexCount();
        float epsilonSquared = epsilon * epsilon;

        int tableCapacity = tableCapacityFor(vertexCount * 2);
        WeldWorkBuffers work = WORK_BUFFERS.get();
        work.ensure(vertexCount, tableCapacity);
        work.reset(vertexCount, tableCapacity);

        long[] tableHashes = work.tableHashes;
        int[] tableCellIndex = work.tableCellIndex;
        int mask = tableCapacity - 1;

        int[] cellQx = work.cellQx;
        int[] cellQy = work.cellQy;
        int[] cellQz = work.cellQz;
        int[] cellHead = work.cellHead;
        float[] cellMinX = work.cellMinX;
        float[] cellMinY = work.cellMinY;
        float[] cellMinZ = work.cellMinZ;
        float[] cellMaxX = work.cellMaxX;
        float[] cellMaxY = work.cellMaxY;
        float[] cellMaxZ = work.cellMaxZ;
        int[] vertexNext = work.vertexNext;

        int cellCount = 0;
        for (int v = 0; v < vertexCount; v++) {
            int p = v * posComps;
            float vx = pos[p];
            float vy = pos[p + 1];
            float vz = pos[p + 2];
            int qx = quantize(vx, epsilon);
            int qy = quantize(vy, epsilon);
            int qz = quantize(vz, epsilon);

            long hash = hashCell(qx, qy, qz);
            int cell = getOrInsertCell(
                qx, qy, qz, hash, tableHashes, tableCellIndex, mask,
                cellQx, cellQy, cellQz, cellCount
            );
            if (cell == cellCount) {
                cellCount++;
            }

            vertexNext[v] = cellHead[cell];
            cellHead[cell] = v;

            if (vx < cellMinX[cell]) {
                cellMinX[cell] = vx;
            }
            if (vy < cellMinY[cell]) {
                cellMinY[cell] = vy;
            }
            if (vz < cellMinZ[cell]) {
                cellMinZ[cell] = vz;
            }
            if (vx > cellMaxX[cell]) {
                cellMaxX[cell] = vx;
            }
            if (vy > cellMaxY[cell]) {
                cellMaxY[cell] = vy;
            }
            if (vz > cellMaxZ[cell]) {
                cellMaxZ[cell] = vz;
            }
        }

        int[] parent = work.parent;
        byte[] rank = work.rank;
        for (int i = 0; i < vertexCount; i++) {
            parent[i] = i;
        }

        VertexSeams seams = posComps == 3 && mesh.schema().attributeCount() == 1 && mesh.morphTargets().isEmpty()
            ? null : new VertexSeams(mesh, position);
        for (int cell = 0; cell < cellCount; cell++) {
            mergeWithinCell(cellHead[cell], vertexNext, pos, posComps, epsilonSquared, seams, parent, rank);
        }

        for (int cell = 0; cell < cellCount; cell++) {
            int qx = cellQx[cell];
            int qy = cellQy[cell];
            int qz = cellQz[cell];
            for (int[] offset : FORWARD_NEIGHBOR_OFFSETS) {
                int neighbor = findCell(
                    qx + offset[0],
                    qy + offset[1],
                    qz + offset[2],
                    tableHashes, tableCellIndex, mask,
                    cellQx, cellQy, cellQz
                );
                if (neighbor < 0) {
                    continue;
                }
                if (minDistanceSquaredBetweenBounds(cell, neighbor, cellMinX, cellMinY, cellMinZ, cellMaxX, cellMaxY, cellMaxZ) > epsilonSquared) {
                    continue;
                }
                mergeAcrossCells(cellHead[cell], cellHead[neighbor], vertexNext, pos, posComps, epsilonSquared, seams, parent, rank);
            }
        }

        boolean changed = false;
        for (int index : indices) {
            if (parent[index] != index) {
                changed = true;
                break;
            }
        }
        if (!changed) {
            return mesh;
        }

        // Keep only referenced representatives, in their original vertex order.
        int[] oldToNew = new int[vertexCount];
        Arrays.fill(oldToNew, -1);
        for (int index : indices) {
            oldToNew[find(parent, index)] = 0;
        }
        int kept = 0;
        for (int v = 0; v < vertexCount; v++) {
            if (oldToNew[v] >= 0) {
                oldToNew[v] = kept++;
            }
        }
        int[] remapped = new int[indices.length];
        for (int i = 0; i < indices.length; i++) {
            remapped[i] = oldToNew[parent[indices[i]]];
        }
        MeshData compacted = CompactVerticesOp.reorderAndCompact(mesh, remapped, oldToNew, kept);
        compacted.setBounds(null);
        return compacted;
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
        int qx,
        int qy,
        int qz,
        long hash,
        long[] tableHashes,
        int[] tableCellIndex,
        int mask,
        int[] cellQx,
        int[] cellQy,
        int[] cellQz,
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
        int qx,
        int qy,
        int qz,
        long[] tableHashes,
        int[] tableCellIndex,
        int mask,
        int[] cellQx,
        int[] cellQy,
        int[] cellQz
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

    private static void mergeWithinCell(
        int head,
        int[] next,
        float[] positions,
        int posComps,
        float epsilonSquared,
        VertexSeams seams,
        int[] parent,
        byte[] rank
    ) {
        for (int i = head; i != -1; i = next[i]) {
            int pi = i * posComps;
            float ix = positions[pi];
            float iy = positions[pi + 1];
            float iz = positions[pi + 2];
            for (int j = next[i]; j != -1; j = next[j]) {
                int pj = j * posComps;
                float dx = ix - positions[pj];
                float dy = iy - positions[pj + 1];
                float dz = iz - positions[pj + 2];
                if ((dx * dx + dy * dy + dz * dz) <= epsilonSquared && (seams == null || seams.match(i, j))) {
                    union(parent, rank, i, j);
                }
            }
        }
    }

    private static void mergeAcrossCells(
        int headA,
        int headB,
        int[] next,
        float[] positions,
        int posComps,
        float epsilonSquared,
        VertexSeams seams,
        int[] parent,
        byte[] rank
    ) {
        for (int a = headA; a != -1; a = next[a]) {
            int pa = a * posComps;
            float ax = positions[pa];
            float ay = positions[pa + 1];
            float az = positions[pa + 2];
            for (int b = headB; b != -1; b = next[b]) {
                int pb = b * posComps;
                float dx = ax - positions[pb];
                float dy = ay - positions[pb + 1];
                float dz = az - positions[pb + 2];
                if ((dx * dx + dy * dy + dz * dz) <= epsilonSquared && (seams == null || seams.match(a, b))) {
                    union(parent, rank, a, b);
                }
            }
        }
    }

    private static float minDistanceSquaredBetweenBounds(
        int a,
        int b,
        float[] minX,
        float[] minY,
        float[] minZ,
        float[] maxX,
        float[] maxY,
        float[] maxZ
    ) {
        float dx = minAxisDistanceBetweenIntervals(minX[a], maxX[a], minX[b], maxX[b]);
        float dy = minAxisDistanceBetweenIntervals(minY[a], maxY[a], minY[b], maxY[b]);
        float dz = minAxisDistanceBetweenIntervals(minZ[a], maxZ[a], minZ[b], maxZ[b]);
        return dx * dx + dy * dy + dz * dz;
    }

    private static float minAxisDistanceBetweenIntervals(float aMin, float aMax, float bMin, float bMax) {
        if (aMax < bMin) {
            return bMin - aMax;
        }
        if (bMax < aMin) {
            return aMin - bMax;
        }
        return 0.0f;
    }

    private static int find(int[] parent, int x) {
        int root = x;
        while (parent[root] != root) {
            root = parent[root];
        }
        while (parent[x] != x) {
            int next = parent[x];
            parent[x] = root;
            x = next;
        }
        return root;
    }

    private static void union(int[] parent, byte[] rank, int a, int b) {
        int rootA = find(parent, a);
        int rootB = find(parent, b);
        if (rootA == rootB) {
            return;
        }

        byte rankA = rank[rootA];
        byte rankB = rank[rootB];
        if (rankA < rankB || (rankA == rankB && rootA > rootB)) {
            parent[rootA] = rootB;
            return;
        }
        parent[rootB] = rootA;
        if (rankA == rankB) {
            rank[rootA]++;
        }
    }

    private static int quantize(float value, float epsilon) {
        return (int) Math.floor(value / epsilon);
    }

    private static long hashCell(int x, int y, int z) {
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
        private final float[][] morphStreams;

        VertexSeams(MeshData mesh, VertexAttributeView position) {
            this.position = position;
            attributes = mesh.schema().entries().stream()
                .filter(entry -> !entry.getKey().equals(position.key()))
                .map(entry -> mesh.attribute(entry.getKey()))
                .toArray(VertexAttributeView[]::new);
            List<float[]> streams = new ArrayList<>();
            for (MorphTarget target : mesh.morphTargets()) {
                streams.add(target.positionDeltas());
                float[] normals = target.normalDeltas();
                float[] tangents = target.tangentDeltas();
                if (normals != null) {
                    streams.add(normals);
                }
                if (tangents != null) {
                    streams.add(tangents);
                }
            }
            morphStreams = streams.toArray(float[][]::new);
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
            for (float[] values : morphStreams) {
                if (!Arrays.equals(values, a * 3, a * 3 + 3, values, b * 3, b * 3 + 3)) {
                    return false;
                }
            }
            return true;
        }
    }

    private static final class WeldWorkBuffers {
        long[] tableHashes;
        int[] tableCellIndex;
        int[] cellQx;
        int[] cellQy;
        int[] cellQz;
        int[] cellHead;
        float[] cellMinX;
        float[] cellMinY;
        float[] cellMinZ;
        float[] cellMaxX;
        float[] cellMaxY;
        float[] cellMaxZ;
        int[] vertexNext;
        int[] parent;
        byte[] rank;

        void ensure(int vertexCount, int tableCapacity) {
            if (tableHashes == null || tableHashes.length < tableCapacity) {
                tableHashes = new long[tableCapacity];
                tableCellIndex = new int[tableCapacity];
            }
            if (cellHead == null || cellHead.length < vertexCount) {
                cellQx = new int[vertexCount];
                cellQy = new int[vertexCount];
                cellQz = new int[vertexCount];
                cellHead = new int[vertexCount];
                cellMinX = new float[vertexCount];
                cellMinY = new float[vertexCount];
                cellMinZ = new float[vertexCount];
                cellMaxX = new float[vertexCount];
                cellMaxY = new float[vertexCount];
                cellMaxZ = new float[vertexCount];
                vertexNext = new int[vertexCount];
                parent = new int[vertexCount];
                rank = new byte[vertexCount];
            }
        }

        void reset(int vertexCount, int tableCapacity) {
            Arrays.fill(tableCellIndex, 0, tableCapacity, -1);
            Arrays.fill(cellHead, 0, vertexCount, -1);
            Arrays.fill(cellMinX, 0, vertexCount, Float.POSITIVE_INFINITY);
            Arrays.fill(cellMinY, 0, vertexCount, Float.POSITIVE_INFINITY);
            Arrays.fill(cellMinZ, 0, vertexCount, Float.POSITIVE_INFINITY);
            Arrays.fill(cellMaxX, 0, vertexCount, Float.NEGATIVE_INFINITY);
            Arrays.fill(cellMaxY, 0, vertexCount, Float.NEGATIVE_INFINITY);
            Arrays.fill(cellMaxZ, 0, vertexCount, Float.NEGATIVE_INFINITY);
            Arrays.fill(rank, 0, vertexCount, (byte) 0);
        }
    }
}
