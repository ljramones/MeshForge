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
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.ops.cull.gpu.MeshletVisibilityUploadPrep;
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
    void partitionIsReusedUntilIndicesPositionsOrDrawsChange() {
        var m = mesh(4, new int[]{0,1,2, 2,1,3}, VertexFormat.F32x3, List.of());
        m.clusterMeshlets(3,1);
        var original = m.meshletPartitionOrNull();
        var packed = MeshPacker.pack(m, PackSpec.realtimeWithMeshlets());
        assertSame(original.meshlets().getFirst(), packed.meshletsOrNull().meshlet(0));
        m.indicesOrNull()[0] = 3;
        assertNull(m.meshletPartitionOrNull());
        m.clusterMeshlets(3,1);
        m.attribute(AttributeSemantic.POSITION,0).rawFloatArrayOrNull()[0] = 4;
        assertNull(m.meshletPartitionOrNull());
        m.clusterMeshlets(3,1);
        m.setSubmeshes(List.of(new Submesh(0,3,1)));
        assertNull(m.meshletPartitionOrNull());
    }

    @Test
    void mortonOrderingMovesWholeStoredClusters() {
        var m = mesh(4, new int[]{0,1,2, 2,1,3}, VertexFormat.F32x3, List.of());
        MeshPipeline.run(m, Ops.clusterizeMeshlets(3,1), Ops.optimizeMeshletOrder());
        assertNotNull(m.meshletPartitionOrNull());
        assertEquals(2, MeshPacker.pack(m, PackSpec.realtimeWithMeshlets()).meshletsOrNull().meshletCount());
    }

    @Test
    void localTopologyMatchesPackedDrawsAndVisibilityBuffers() {
        var m = mesh(6, new int[]{0,1,2, 2,1,3, 3,4,5}, VertexFormat.F32x3,
            List.of(new Submesh(6,3,"last"), new Submesh(0,3,"first")));
        var positions = m.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < 6; i++) positions.set3f(i, i % 3, i / 3, 0);
        var packed = MeshPacker.pack(m, PackSpec.realtimeWithMeshlets());
        var meshlets = packed.meshletsOrNull();
        var visibility = MeshletVisibilityUploadPrep.fromMeshlets(meshlets);
        assertEquals(17, visibility.boundsStrideFloats());
        var descriptors = packed.meshletDescriptorBufferOrNull();
        var remap = MeshletBuffers.packVertices(visibility.meshlets()).asIntBuffer();
        var local = MeshletBuffers.packTriangles(visibility.meshlets());
        var parent = packed.indexBuffer().buffer().asShortBuffer();
        assertEquals(2, meshlets.meshletCount());
        assertEquals(3, parent.get(5)); // uncovered triangle retains its original corners
        for (int i = 0; i < meshlets.meshletCount(); i++) {
            var cluster = meshlets.meshlet(i);
            int at = i * packed.meshletDescriptorStrideBytes();
            assertEquals(i, descriptors.getInt(at + 20));
            int vertices = descriptors.getInt(at + 24), triangles = descriptors.getInt(at + 28);
            for (int j = 0; j < cluster.indexCount(); j++) {
                assertEquals(Short.toUnsignedInt(parent.get(cluster.firstIndex()+j)),
                    remap.get(vertices + Byte.toUnsignedInt(local.get(triangles+j))));
            }
            assertEquals(cluster.cullBounds().radius(), visibility.toBoundsFloatBuffer().get(i*17 + 9));
            assertEquals(cluster.cullBounds().cutoff(), visibility.toBoundsFloatBuffer().get(i*17 + 16));
        }
    }

    @Test
    void localIndicesUseAllEightBitsAndKeepTriangleWinding() {
        int[] indices = new int[254 * 3];
        for (int t = 0; t < 254; t++) {
            indices[3*t] = 0;
            indices[3*t+1] = t+1;
            indices[3*t+2] = t+2;
        }
        var mesh = mesh(256, indices, VertexFormat.F32x3, List.of());
        var p = mesh.attribute(AttributeSemantic.POSITION,0);
        for (int i = 1; i < 256; i++) p.set3f(i,i,1,0);
        mesh.clusterMeshlets(256,256);
        var emitted = new boolean[254];
        boolean highBit = false;
        for (var cluster : mesh.meshletPartitionOrNull().meshlets()) {
            var local = cluster.triangles();
            var remap = cluster.vertices();
            for (int i = 0; i < local.length; i += 3) {
                assertEquals(0,remap[Byte.toUnsignedInt(local[i])]);
                int a = remap[Byte.toUnsignedInt(local[i+1])];
                assertEquals(a+1,remap[Byte.toUnsignedInt(local[i+2])]);
                assertFalse(emitted[a-1]);
                emitted[a-1] = true;
                highBit |= local[i+1] < 0 || local[i+2] < 0;
            }
        }
        for (boolean triangle : emitted) assertTrue(triangle);
        assertTrue(highBit);
    }

    @Test
    void sphereAndApexConservativelyBoundFoldedTriangles() {
        var m = mesh(4, new int[]{0,1,2, 0,2,3}, VertexFormat.F32x3, List.of());
        var p = m.attribute(AttributeSemantic.POSITION, 0);
        p.set3f(1,1,0,0); p.set3f(2,0,1,0); p.set3f(3,-1,0,1);
        var b = MeshletClusters.buildMeshlets(m,m.indicesOrNull(),64,124).getFirst().cullBounds();
        assertFalse(b.rejectsCamera(0,0,4));
        assertTrue(b.rejectsCamera(-1,0,-4));
        assertTrue(b.apexZ() <= 1e-6 && b.apexX() + b.apexZ() <= 1e-6);
        for (int i = 0; i < 4; i++) {
            double x = b.centerX()-p.getFloat(i,0), y = b.centerY()-p.getFloat(i,1), z = b.centerZ()-p.getFloat(i,2);
            assertTrue(x*x+y*y+z*z <= (double)b.radius()*b.radius());
        }
        m.setIndices(new int[]{0,1,2, 2,1,0});
        var wide = MeshletClusters.buildMeshlets(m,m.indicesOrNull(),64,124).getFirst().cullBounds();
        assertEquals(1,wide.cutoff());
        assertFalse(wide.rejectsCamera(0,0,-4));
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
