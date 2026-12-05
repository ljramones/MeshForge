package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.builder.MeshBuilder;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.packer.*;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.junit.jupiter.api.Test;

import java.util.Random;
import static org.junit.jupiter.api.Assertions.*;

class PerformanceContractsTest {
    @Test
    void realtimeVerticesUseTwentyBytesWithUvs() {
        var mesh = triangle();
        mesh.addAttribute(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3);
        mesh.addAttribute(AttributeSemantic.UV, 0, VertexFormat.F32x2);
        assertEquals(4, PackSpec.builder().build().alignmentBytes());
        assertEquals(20, MeshPacker.pack(mesh, PackSpec.realtime()).layout().strideBytes());
    }

    @Test
    void staticAndRuntimeNormalPackingAgreeByteForByte() {
        var builder = new MeshBuilder(Topology.TRIANGLES);
        for (int i = 0; i < 65536; i++) builder.vertex(i, i % 10, -i);
        var mesh = builder.triangle(0, 1, 2).build();
        var n = mesh.addAttribute(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3);
        Random random = new Random(42);
        for (int i = 0; i < mesh.vertexCount(); i++)
            n.set3f(i, random.nextFloat(-2, 2), random.nextFloat(-2, 2), random.nextFloat(-2, 2));
        for (var spec : new PackSpec[]{PackSpec.realtime(), PackSpec.realtimeWithOctaNormals()}) {
            var expected = MeshPacker.pack(mesh, spec);
            var ws = new RuntimePackWorkspace();
            RuntimeMeshPacker.packInto(mesh, spec, ws);
            assertEquals(expected.vertexBuffer(), ws.vertexBuffer());
            assertEquals(expected.indexBuffer().buffer(), ws.indexBufferOrNull());
        }
    }

    @Test
    void morphStreamsProvideReadOnlyWindows() {
        var target = new MorphTarget("smile", new float[]{1,2,3}, null, null);
        var first = target.positionView();
        assertTrue(first.isReadOnly());
        assertEquals(1f, first.get());
        assertEquals(0, target.positionView().position());
    }

    @Test
    void coneIsIndependentOfRepeatedCoplanarFaces() {
        var builder = new MeshBuilder(Topology.TRIANGLES).vertex(0,0,0).vertex(1,0,0)
            .vertex(0,1,0).vertex(0,0,1);
        for (int i = 0; i < 20; i++) builder.triangle(0,1,2);
        var mesh = builder.triangle(0,2,3).build();
        var bounds = org.dynamisengine.meshforge.ops.optimize.MeshletClusters
            .buildMeshlets(mesh, mesh.indicesOrNull(), 64, 124).getFirst().cullBounds();
        assertEquals(Math.sqrt(0.5), bounds.cutoff(), 0.001);
    }

    @Test
    void weldKeepsTranslatedGridDistinctWithinBoundedTime() {
        int side = 400;
        var builder = new MeshBuilder(Topology.TRIANGLES);
        for (int y = 0; y < side; y++) {
            for (int x = 0; x < side; x++) {
                builder.vertex(3000 + x*.25f, 3000 + y*.25f, 0);
                int v = y*side+x;
                if (x > 0 && y > 0) builder.triangle(v, v-1, v-side);
            }
        }
        var mesh = builder.build();
        assertTimeoutPreemptively(java.time.Duration.ofSeconds(3), () ->
            assertSame(mesh, org.dynamisengine.meshforge.ops.pipeline.MeshPipeline.runOwned(mesh,
                org.dynamisengine.meshforge.api.Ops.weld(1e-6f))));
    }

    static MeshData triangle() {
        return new MeshBuilder(Topology.TRIANGLES).vertex(0,0,0).vertex(1,0,0)
            .vertex(0,1,0).triangle(0,1,2).build();
    }
}
