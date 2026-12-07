package org.dynamisengine.meshforge.test;

import java.util.List;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.cluster.ClusterPartition;
import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ClusterPartitionTest {
    @Test
    void sharedVerticesIgnoreRepeatedCornersAndIsolatedGroupsUsePositions() {
        int[] corners = {0,1,1, 1,1,0, 2,3,3, 3,3,2};
        int[] counts = {3,3,3,3};
        assertArrayEquals(new int[]{0,0,1,1}, ClusterPartition.partition(corners, counts, null, 4, 0, 2).groups());
        int[] isolated = {0,1,2,3};
        int[] singles = {1,1,1,1};
        float[] points = {0,0,0,9, 1,0,0,9, 100,0,0,9, 101,0,0,9};
        assertEquals(4, ClusterPartition.partition(isolated, singles, null, 4, 0, 2).groupCount());
        assertEquals(2, ClusterPartition.partition(isolated, singles, points, 4, 4, 2).groupCount());
    }

    @Test
    void readsExistingMeshletsAndPreservesDrawBoundaries() {
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        int[] corners = {0,1,2, 2,1,3, 0,1,2};
        var mesh = new MeshData(Topology.TRIANGLES, schema, 4, corners,
            List.of(new Submesh(0,6,"a"), new Submesh(6,3,"b")));
        var meshlets = MeshletClusters.buildMeshlets(mesh, corners, 3, 1);
        var partition = ClusterPartition.partitionMeshlets(meshlets, mesh.attribute(AttributeSemantic.POSITION, 0)
            .rawFloatArrayOrNull(), 4, 3, null, 16);
        assertEquals(2, partition.groupCount());
        assertArrayEquals(new int[]{0,0,1}, partition.groups());
        assertArrayEquals(new int[]{0,1,2, 2,1,3, 0,1,2}, corners);
    }

    @Test
    void seamRepresentativesCanConnectDisconnectedMeshletVertexIds() {
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        int[] corners = {0,1,2, 3,4,5};
        var mesh = new MeshData(Topology.TRIANGLES, schema, 6, corners, List.of());
        var meshlets = MeshletClusters.buildMeshlets(mesh, corners, 3, 1);
        assertEquals(2, ClusterPartition.partitionMeshlets(meshlets, null, 6, 0, null, 2).groupCount());
        assertArrayEquals(new int[]{0,0}, ClusterPartition.partitionMeshlets(meshlets, null, 6, 0,
            new int[]{0,1,2,0,1,2}, 2).groups());
    }

    @Test
    void validatesFlatViewsAndHandlesEmptyInput() {
        assertEquals(0, ClusterPartition.partition(new int[0], new int[0], null, 0, 0, 16).groupCount());
        assertThrows(IllegalArgumentException.class, () -> ClusterPartition.partition(new int[]{4}, new int[]{1}, null, 4, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> ClusterPartition.partition(new int[]{1}, new int[]{0}, null, 4, 0, 1));
        assertThrows(IllegalArgumentException.class, () -> ClusterPartition.partition(new int[]{1}, new int[]{1}, new float[3], 4, 3, 1));
    }
}
