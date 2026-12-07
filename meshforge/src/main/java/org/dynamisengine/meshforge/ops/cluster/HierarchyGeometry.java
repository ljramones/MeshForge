// Geometry preparation for meshoptimizer clodBuild (73583c3, Arseny Kapoulkine, MIT).
package org.dynamisengine.meshforge.ops.cluster;

import static org.dynamisengine.meshforge.ops.parallel.TriangleSubset.representatives;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.concurrent.Executor;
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

    static List<Piece> clusterize(int[] indices, float[] xyz, int[] original, int refined,
                                 ClusterHierarchy.Bounds inherited, Executor executor) {
        var positions = new MeshData(XYZ, xyz.length / 3);
        System.arraycopy(xyz, 0, positions.attribute(AttributeSemantic.POSITION,0).rawFloatArrayOrNull(), 0, xyz.length);
        var meshlets = MeshletClusters.partition(positions, indices, 64, 124, executor).meshlets();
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
