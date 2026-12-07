package org.dynamisengine.meshforge.test;

import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.cluster.ClusterHierarchy;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClusterHierarchyTest {
    private static MeshData grid(int side) {
        int[] indices = new int[side * side * 6];
        int n = side + 1;
        for (int y = 0, i = 0; y < side; y++) for (int x = 0; x < side; x++) {
            int a = y*n+x;
            for (int v : new int[]{a,a+1,a+n, a+n,a+1,a+n+1}) indices[i++] = v;
        }
        var mesh = new MeshData(Topology.TRIANGLES, VertexSchema.builder().add(AttributeSemantic.POSITION,0,
            VertexFormat.F32x3).build(), n*n, indices, List.of());
        var pos = mesh.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < n*n; i++) pos.set3f(i, i%n, i/n, (i%n)*(i/n)*.001f);
        return mesh;
    }

    @Test void preservesEveryLeafAndLinksCoarseClustersToFinerGroups() {
        var mesh = grid(48);
        var serial = ClusterHierarchy.build(mesh, Runnable::run);
        assertTrue(serial.groups().size() > 3);
        assertEquals(mesh.indicesOrNull().length, serial.clusters().stream().filter(c -> c.level()==0)
            .mapToInt(c -> c.indices().remaining()).sum());
        try (var executor = Executors.newFixedThreadPool(3)) {
            var parallel = ClusterHierarchy.build(mesh, executor);
            assertEquals(serial.groups(), parallel.groups());
            assertEquals(serial.clusters().size(), parallel.clusters().size());
            for (int i = 0; i < serial.clusters().size(); i++) {
                var c = serial.clusters().get(i);
                var other = parallel.clusters().get(i);
                assertEquals(c.indices(), other.indices());
                assertEquals(c.bounds(), other.bounds());
                assertEquals(c.refinedGroup(), other.refinedGroup());
                assertEquals(c.group(), other.group());
                assertEquals(c.parent(), serial.groups().get(c.group()).parent());
                assertTrue(c.parent().error() >= c.bounds().error());
                double dx = (double)c.parent().x() - c.bounds().x();
                double dy = (double)c.parent().y() - c.bounds().y();
                double dz = (double)c.parent().z() - c.bounds().z();
                assertTrue(Math.sqrt(dx*dx+dy*dy+dz*dz) + c.bounds().radius() <= c.parent().radius());
                if (c.level() == 0) assertEquals(-1, c.refinedGroup());
                else {
                    var group = serial.groups().get(c.refinedGroup());
                    assertEquals(group.level()+1, c.level());
                    assertEquals(group.parent(), c.bounds());
                }
            }
        }
    }

    @Test void sharedGroupBordersSurviveRefinement() {
        var h = ClusterHierarchy.build(grid(64), Runnable::run);
        var first = new HashMap<Integer,Integer>();
        var borders = new BitSet();
        for (var c : h.clusters()) if (c.level() == 0) {
            var indices = c.indices();
            while (indices.hasRemaining()) {
                int v = indices.get();
                Integer other = first.putIfAbsent(v, c.group());
                if (other != null && other != c.group()) borders.set(v);
            }
        }
        assertFalse(borders.isEmpty());
        for (int group = 0; group < h.groups().size(); group++) {
            var g = h.groups().get(group);
            if (g.level() != 0 || g.terminal()) continue;
            var required = new BitSet();
            for (int i = 0; i < g.clusterCount(); i++) {
                var indices = h.clusters().get(g.firstCluster()+i).indices();
                while (indices.hasRemaining()) required.set(indices.get());
            }
            required.and(borders);
            for (var c : h.clusters()) if (c.refinedGroup() == group) {
                var indices = c.indices();
                while (indices.hasRemaining()) required.clear(indices.get());
            }
            assertTrue(required.isEmpty(), "Lost border vertices of group " + group);
        }
    }

    @Test void duplicatedMaterialSeamRemainsLockedOnBothSides() {
        int side = 20, width = side+1, vertices = width*width;
        int[] left = grid(side).indicesOrNull();
        int[] indices = new int[left.length*2];
        for (int i=0; i<left.length; i++) {
            indices[i]=left[i];
            indices[i+left.length]=left[i]+vertices;
        }
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION,0,VertexFormat.F32x3)
            .add(AttributeSemantic.UV,0,VertexFormat.F32x2).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, vertices*2, indices,
            List.of(new Submesh(left.length,left.length,"right"), new Submesh(0,left.length,"left")));
        var pos=mesh.attribute(AttributeSemantic.POSITION,0);
        var uv=mesh.attribute(AttributeSemantic.UV,0);
        for (int v=0; v<vertices; v++) {
            pos.set3f(v, v%width, v/width, 0);
            pos.set3f(v+vertices, side+v%width, v/width, -0.0f);
            uv.set2f(v,0,0);
            uv.set2f(v+vertices,1,1);
        }
        var h=ClusterHierarchy.build(mesh);
        var roots=new BitSet();
        for (var c:h.clusters()) if (h.groups().get(c.group()).terminal()) {
            var corners=c.indices();
            while (corners.hasRemaining()) {
                int v=corners.get();
                assertEquals(v<vertices ? 1 : 0,h.groups().get(c.group()).draw());
                roots.set(v);
            }
        }
        for (int y=0; y<width; y++) {
            assertTrue(roots.get(y*width+side));
            assertTrue(roots.get(vertices+y*width));
        }
    }

    @Test void submitsEvenASingleHierarchyGroupToTheSuppliedExecutor() {
        var rejected = new RejectedExecutionException("closed executor");
        assertSame(rejected, assertThrows(RejectedExecutionException.class,
            () -> ClusterHierarchy.build(grid(1), task -> { throw rejected; })));
    }

    @Test void canBuildFromInsideTheOnlyWorkerOfASuppliedExecutor() throws Exception {
        try (var executor = Executors.newSingleThreadExecutor()) {
            assertFalse(executor.submit(() -> ClusterHierarchy.build(grid(24), executor))
                .get(15, TimeUnit.SECONDS).clusters().isEmpty());
        }
    }

    @Test void emptyMeshesAndUnassignedTriangleRangesKeepTheirTopology() {
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION,0,VertexFormat.F32x3).build();
        var empty = ClusterHierarchy.build(new MeshData(schema, 0));
        assertTrue(empty.groups().isEmpty());
        assertTrue(empty.clusters().isEmpty());
        // Non-indexed with a single assigned draw between two unclaimed triangles.
        var mesh = new MeshData(Topology.TRIANGLES, schema, 9, null, List.of(new Submesh(3,3,"middle")));
        var p = mesh.attribute(AttributeSemantic.POSITION, 0);
        for (int i=0; i<9; i++) p.set3f(i, i/3 + (i%3==1 ? 1 : 0), i%3==2 ? 1 : 0, 0);
        var h = ClusterHierarchy.build(mesh);
        assertEquals(List.of(-1,0,-1), h.groups().stream().map(ClusterHierarchy.Group::draw).toList());
        var used = new BitSet();
        for (var c : h.clusters()) {
            var corners = c.indices();
            while (corners.hasRemaining()) used.set(corners.get());
        }
        assertEquals(9, used.cardinality());
    }

    @Test void aSingleClusterIsTerminalWithFiniteOwnBounds() {
        var h = ClusterHierarchy.build(grid(1));
        assertEquals(1, h.clusters().size());
        var c = h.clusters().getFirst();
        assertEquals(0, c.bounds().error());
        assertEquals(Float.MAX_VALUE, c.parent().error());
        assertTrue(c.indices().isReadOnly());
    }
}
