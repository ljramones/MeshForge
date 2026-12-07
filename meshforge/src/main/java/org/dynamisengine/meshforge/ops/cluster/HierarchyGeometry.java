// Geometry preparation for meshoptimizer clodBuild (73583c3, Arseny Kapoulkine, MIT).
package org.dynamisengine.meshforge.ops.cluster;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.dynamisengine.meshforge.ops.simplify.MeshSimplifier;

final class HierarchyGeometry {
    private static final VertexSchema XYZ = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
    record Range(int draw, int first, int end) {}
    record Piece(int[] indices, int vertices, int refined, ClusterHierarchy.Bounds bounds) {}

    final int[] indices, canonical;
    final float[] xyz, attributes, weights;
    final byte[] permanent;
    final List<Range> ranges;

    HierarchyGeometry(MeshData mesh) {
        if (mesh.topology() != Topology.TRIANGLES) throw new IllegalArgumentException("Expected triangle geometry");
        int n = mesh.vertexCount();
        int[] input = mesh.indicesOrNull();
        if (input == null) {
            input = new int[n];
            Arrays.setAll(input, i -> i);
        }
        if (input.length % 3 != 0) throw new IllegalArgumentException("Incomplete triangle");
        for (int v : input) if (v < 0 || v >= n) throw new IllegalArgumentException("Invalid vertex index");
        indices = input;
        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        var normal = mesh.attributeOrNull(new AttributeKey(AttributeSemantic.NORMAL, 0));
        var uv = mesh.attributeOrNull(new AttributeKey(AttributeSemantic.UV, 0));
        xyz = new float[Math.multiplyExact(n, 3)];
        int width = (normal == null ? 0 : 3) + (uv == null ? 0 : 2);
        weights = new float[width];
        Arrays.fill(weights, 1);
        attributes = new float[Math.multiplyExact(n, width)];
        for (int v = 0; v < n; v++) {
            copy(position, v, xyz, v*3, 3);
            if (normal != null) copy(normal, v, attributes, v*width, 3);
            if (uv != null) copy(uv, v, attributes, v*width + width-2, 2);
        }
        canonical = representatives(xyz);
        ranges = ranges(mesh.submeshes(), input.length);
        permanent = new byte[n];
        int[] owner = new int[n];
        for (int d = 0; d < ranges.size(); d++) {
            var r = ranges.get(d);
            for (int i = r.first; i < r.end; i++) {
                int v = canonical[input[i]];
                if (owner[v] != 0 && owner[v] != d+1) permanent[v] = MeshSimplifier.LOCK;
                owner[v] = d+1;
            }
        }
    }

    private static void copy(VertexAttributeView view, int v, float[] out, int offset, int components) {
        if (view.format().components() < components) throw new IllegalArgumentException("Incomplete vertex attribute");
        for (int i = 0; i < components; i++) {
            float value = view.getFloat(v, i);
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Non-finite hierarchy input");
            out[offset+i] = value;
        }
    }

    private static List<Range> ranges(List<Submesh> draws, int length) {
        SubmeshRanges.ordered(draws, length, true);
        var ordered = new ArrayList<Range>();
        for (int d = 0; d < draws.size(); d++) {
            var s = draws.get(d);
            if (s.indexCount() > 0) ordered.add(new Range(d, s.firstIndex(), s.firstIndex()+s.indexCount()));
        }
        ordered.sort(Comparator.comparingInt(Range::first));
        var result = new ArrayList<Range>();
        int end = 0;
        for (var r : ordered) {
            if (end < r.first) result.add(new Range(-1, end, r.first));
            result.add(r);
            end = r.end;
        }
        if (end < length) result.add(new Range(draws.isEmpty() ? 0 : -1, end, length));
        return result;
    }

    private static int capacity(int n) {
        int capacity = 2;
        while ((long) capacity * 3 < (long) n * 4) capacity = Math.multiplyExact(capacity, 2);
        return capacity;
    }

    private static int hash(int x) {
        x = (x ^ (x >>> 16)) * 0x7feb352d;
        x = (x ^ (x >>> 15)) * 0x846ca68b;
        return x ^ (x >>> 16);
    }

    static int[] representatives(float[] xyz) {
        int n = xyz.length / 3;
        int[] slots = new int[capacity(n)], remap = new int[n];
        for (int v = 0; v < n; v++) {
            int key = 0;
            for (int c = 0; c < 3; c++) {
                float f = xyz[3*v+c];
                key = hash(key ^ Float.floatToIntBits(f == 0 ? 0 : f));
            }
            int slot = key & (slots.length-1);
            while (slots[slot] != 0) {
                int p = 3*(slots[slot]-1);
                if (xyz[p] == xyz[3*v] && xyz[p+1] == xyz[3*v+1] && xyz[p+2] == xyz[3*v+2]) break;
                slot = (slot+1) & (slots.length-1);
            }
            if (slots[slot] == 0) slots[slot] = v+1;
            remap[v] = slots[slot]-1;
        }
        return remap;
    }

    /** Densify one draw or one group in first-use order. */
    record Subset(int[] corners, int[] original) {
        static Subset of(int[] input, int first, int end, int vertexCount) {
            int limit = Math.min(end-first, vertexCount);
            int[] slots = new int[capacity(limit)], source = new int[limit], local = new int[end-first];
            int used = 0;
            for (int i = first; i < end; i++) {
                int v = input[i], slot = hash(v) & (slots.length-1);
                while (slots[slot] != 0 && source[slots[slot]-1] != v) slot = (slot+1) & (slots.length-1);
                if (slots[slot] == 0) {
                    source[used++] = v;
                    slots[slot] = used;
                }
                local[i-first] = slots[slot]-1;
            }
            return new Subset(local, Arrays.copyOf(source, used));
        }

        float[] gather(float[] data, int width) {
            float[] result = new float[Math.multiplyExact(original.length, width)];
            for (int i = 0; i < original.length; i++)
                System.arraycopy(data, original[i]*width, result, i*width, width);
            return result;
        }
    }

    static List<Piece> clusterize(int[] indices, float[] xyz, int[] original, int refined, ClusterHierarchy.Bounds inherited) {
        var positions = new MeshData(XYZ, xyz.length / 3);
        System.arraycopy(xyz, 0, positions.attribute(AttributeSemantic.POSITION,0).rawFloatArrayOrNull(), 0, xyz.length);
        var meshlets = MeshletClusters.buildMeshlets(positions, indices, 64, 124);
        var pieces = new ArrayList<Piece>(meshlets.size());
        for (var m : meshlets) {
            int[] corners = new int[m.indexCount()];
            m.writeGlobalIndices(corners, 0);
            if (original != null) for (int i = 0; i < corners.length; i++) corners[i] = original[corners[i]];
            var sphere = m.cullBounds();
            var bounds = inherited == null ? new ClusterHierarchy.Bounds(sphere.centerX(), sphere.centerY(),
                sphere.centerZ(), sphere.radius(), 0) : inherited;
            pieces.add(new Piece(corners, m.uniqueVertexCount(), refined, bounds));
        }
        return pieces;
    }
}
