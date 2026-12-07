package org.dynamisengine.meshforge.test;

import java.util.Arrays;
import java.util.List;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.optimize.MeshletLocality;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DrawOrderingTest {
    @Test void overdrawOrdersEachDrawAndPreservesGapsAndStride() {
        int[] indices = {0,1,2, 3,4,5, 2,1,0, 0,1,2, 3,4,5};
        var groups = List.of(new Submesh(9,6,"last"), new Submesh(0,6,"first"));
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION,0,VertexFormat.F32x4).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, 6, indices, groups);
        var positions = mesh.attribute(AttributeSemantic.POSITION,0);
        for (int v = 0; v < 6; v++)
            positions.set4f(v, v % 3 == 1 ? 1 : 0, v % 3 == 2 ? 1 : 0, v / 3, 9);
        var op = Ops.optimizeOverdraw(1.05f);
        var result = MeshPipeline.run(mesh, op);
        assertArrayEquals(new int[]{3,4,5, 0,1,2, 2,1,0, 3,4,5, 0,1,2}, result.indicesOrNull());
        assertArrayEquals(indices, mesh.indicesOrNull());
        assertEquals(groups, result.submeshes());
        assertArrayEquals(result.indicesOrNull(), MeshPipeline.run(mesh, op).indicesOrNull());
        String preset = Pipelines.realtimeIdentity();
        assertTrue(preset.indexOf("OptimizeVertexCacheOp") >= 0);
        assertTrue(preset.indexOf("OptimizeOverdrawOp") > preset.indexOf("OptimizeVertexCacheOp"));
        assertNotEquals(op.identity(), Ops.optimizeOverdraw(1.2f).identity());
        assertThrows(IllegalArgumentException.class, () -> Ops.optimizeOverdraw(Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> Ops.optimizeOverdraw(.99f));
    }

    @Test void overdrawPreservesPreviouslyBuiltLodLevelsAndTheirVertexIds() {
        var mesh = org.dynamisengine.meshforge.api.Meshes.cube(1);
        var levels = new org.dynamisengine.meshforge.ops.lod.LodOptions(List.of(.5), false);
        var withLods = MeshPipeline.run(mesh, Ops.lodChain(levels));
        int[] expected = withLods.lodLevels().getFirst().indices();
        var ordered = MeshPipeline.runOwned(withLods, Ops.optimizeOverdraw(1.05f));
        assertArrayEquals(expected, ordered.lodLevels().getFirst().indices());
    }

    @Test void meshletPrefersRecentNeighborsAndRenumbersInFirstUseOrder() {
        int[] vertices = {30,40,50,60,70,80,90};
        byte[] triangles = {2,0,1, 3,4,5, 0,1,6};
        MeshletLocality.optimize(vertices, triangles);
        assertArrayEquals(new int[]{50,30,40,90,60,70,80}, vertices);
        assertArrayEquals(new byte[]{0,1,2, 1,2,3, 4,5,6}, triangles);
    }

    @Test void meshletAddressesUnsignedLocalIdsAndRollsItsCacheClock() {
        int[] vertices = new int[256];
        Arrays.setAll(vertices, v -> 1000 + v);
        byte[] indices = new byte[256 * 3];
        for (int i = 0; i < 256; i++) Arrays.fill(indices, 3*i, 3*i+3, (byte)(255-i));
        MeshletLocality.optimize(vertices, indices);
        for (int i = 0; i < 256; i++) {
            assertEquals(1255-i, vertices[i]);
            assertEquals(i, Byte.toUnsignedInt(indices[i*3]));
        }
    }
}
