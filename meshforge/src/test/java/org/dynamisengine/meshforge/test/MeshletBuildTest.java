package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeshletBuildTest {
    private static MeshData mesh(int vertices, int[] indices, VertexFormat format, List<Submesh> draws) {
        return new MeshData(Topology.TRIANGLES, VertexSchema.builder().add(AttributeSemantic.POSITION, 0, format).build(),
            vertices, indices, draws);
    }

    @Test
    void packPartitionsMaterials() {
        var m = mesh(4, new int[]{0,1,2, 2,1,3}, VertexFormat.F32x3,
            List.of(new Submesh(0,3,"metal"), new Submesh(3,3,"glass")));
        var packed = MeshPacker.pack(m, PackSpec.realtimeWithMeshlets());
        assertEquals(2, packed.meshletsOrNull().meshletCount());
    }

    @Test
    void boundsRespectPositionStrideAndUseAFlatConeCutoff() {
        var m = mesh(3, new int[]{0,1,2}, VertexFormat.F32x4, List.of());
        var p = m.attribute(AttributeSemantic.POSITION, 0);
        p.set4f(0,0,0,0,999);
        p.set4f(1,1,0,0,999);
        p.set4f(2,0,1,0,999);
        var cluster = MeshletClusters.buildMeshlets(m, m.indicesOrNull(), 64,124).getFirst();
        assertEquals(1, cluster.bounds().maxX());
        assertEquals(0, cluster.coneCutoffCos(), 1e-6);
    }

    @Test
    void packRetainsCompatibleOpPartition() {
        var m = mesh(4, new int[]{0,1,2, 2,1,3}, VertexFormat.F32x3, List.of());
        MeshPipeline.run(m, Ops.clusterizeMeshlets(3, 1));
        assertEquals(2, MeshPacker.pack(m, PackSpec.realtimeWithMeshlets()).meshletsOrNull().meshletCount());
    }

    @Test
    void clustersGridWithoutRepeatedFullTriangleScans() {
        int n = 100, side = n + 1;
        int[] indices = new int[n * n * 6];
        for (int y = 0, at = 0; y < n; y++) {
            for (int x = 0; x < n; x++) {
                int a = y * side + x;
                for (int v : new int[]{a, a+1, a+side, a+side, a+1, a+side+1}) indices[at++] = v;
            }
        }
        var m = mesh(side * side, indices, VertexFormat.F32x3, List.of());
        for (int i = 0; i < m.vertexCount(); i++) m.attribute(AttributeSemantic.POSITION,0).set3f(i, i%side, i/side, 0);
        assertTimeoutPreemptively(Duration.ofSeconds(2), () -> MeshPipeline.run(m, Ops.clusterizeMeshlets(64,124)));
    }

    @Test
    void standaloneWeldSkipsNonfinitePositions() {
        int count = 60_000;
        int[] indices = new int[count];
        for (int i = 0; i < count; i++) indices[i] = i;
        var m = mesh(count, indices, VertexFormat.F32x3, List.of());
        var p = m.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < count; i++) p.set3f(i, i, 0, 0);
        p.set3f(0, Float.NaN, 1, 0);
        p.set3f(1, Float.NaN, 1, 0);
        p.set3f(2, Float.POSITIVE_INFINITY, 1, 0);
        p.set3f(3, Float.POSITIVE_INFINITY, 1, 0);
        p.set3f(6, 5, 0, 0);
        var result = assertTimeoutPreemptively(Duration.ofSeconds(2), () -> MeshPipeline.run(m, Ops.weld(1e-6f)));
        assertEquals(count - 1, result.vertexCount());
        assertArrayEquals(new int[]{0,1,2,3,4,5,5,6,7}, java.util.Arrays.copyOf(result.indicesOrNull(),9));
    }
}
