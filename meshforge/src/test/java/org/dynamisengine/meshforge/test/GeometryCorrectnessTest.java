package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class GeometryCorrectnessTest {
    private static MeshData mesh(float[] xyz, int... indices) {
        var schema = VertexSchema.builder().add(POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, xyz.length / 3, indices, List.of());
        System.arraycopy(xyz, 0, mesh.attribute(POSITION, 0).rawFloatArrayOrNull(), 0, xyz.length);
        return mesh;
    }

    @Test
    void preservesGapsAndRejectsOverlappingSubmeshes() {
        var m = mesh(new float[]{0,0,0, 1,0,0, 0,1,0, 1,1,0}, 0,1,2, 1,3,2, 0,2,3);
        var middle = List.of(new Submesh(3, 3, "mat"));
        for (var op : List.of(Ops.optimizeVertexCache(), Ops.optimizeMeshletOrder(64,64), Ops.clusterizeMeshlets(64,64))) {
            m.setIndices(new int[]{0,1,2, 1,3,2, 0,2,3});
            m.setSubmeshes(middle);
            var result = MeshPipeline.run(m, op);
            assertArrayEquals(new int[]{0,1,2, 1,3,2, 0,2,3}, result.indicesOrNull());
            assertEquals(middle, result.submeshes());
        }
        m.setIndices(new int[]{0,1,2, 1,1,2, 0,2,3});
        MeshPipeline.run(m, Ops.removeDegenerates());
        assertArrayEquals(new int[]{0,1,2, 0,2,3}, m.indicesOrNull());
        m.setSubmeshes(List.of(new Submesh(0,3,"a"), new Submesh(0,3,"b")));
        assertTrue(assertThrows(IllegalStateException.class, () -> MeshPipeline.run(m, Ops.validate()))
            .getMessage().toLowerCase().contains("overlap"));
    }

    @Test
    void splitsHardCubeNormalsAndSmoothsPositionDuplicates() {
        var cube = MeshPipeline.run(Meshes.cube(1), Ops.normals(60));
        assertEquals(24, cube.vertexCount());
        var seam = mesh(new float[]{0,0,0, 1,0,0, 0,1,0, 0,0,0, 0,1,0, -1,0,0.25f}, 0,1,2, 3,4,5);
        var result = MeshPipeline.run(seam, Ops.normals(60));
        var normals = result.attribute(NORMAL,0);
        for (int c=0;c<3;c++) assertEquals(normals.getFloat(0,c), normals.getFloat(3,c), 1e-6f);
        assertTrue(normals.getFloat(0,0)>0);
    }

    @Test
    void splitsMirroredTangentsAndPreservesHandedness() {
        var m = mesh(new float[]{0,0,0, 1,0,0, 0,1,0, -1,0,0}, 0,1,2, 0,2,3);
        var n = m.addAttribute(NORMAL,0,VertexFormat.F32x3);
        for (int i=0;i<4;i++) n.set3f(i,0,0,1);
        var uv = m.addAttribute(UV,0,VertexFormat.F32x2);
        uv.set2f(1,1,0); uv.set2f(2,0,1); uv.set2f(3,1,0);
        var result = MeshPipeline.run(m, Ops.tangents(), Ops.validate());
        assertEquals(6, result.vertexCount());
        for (int c=0;c<6;c++) {
            int i = result.indicesOrNull()[c];
            assertEquals(c<3 ? 1f : -1f, result.attribute(TANGENT,0).getFloat(i,0), 1e-6f);
            assertEquals(c<3 ? 1f : -1f, result.attribute(TANGENT,0).getFloat(i,3));
        }
    }

    @Test
    void fallbackTangentIsOrthogonal() {
        var m = mesh(new float[]{0,0,0, 0,1,0, 0,0,1}, 0,1,2);
        m.addAttribute(UV,0,VertexFormat.F32x2);
        MeshPipeline.run(Pipelines.realtime(m), Ops.validate());
    }

    @Test
    void float3TangentIsDiagnosed() {
        var invalid = mesh(new float[]{0,0,0, 0,1,0, 0,0,1}, 0,1,2);
        invalid.addAttribute(UV,0,VertexFormat.F32x2);
        invalid.addAttribute(NORMAL,0,VertexFormat.F32x3);
        invalid.addAttribute(TANGENT,0,VertexFormat.F32x3);
        assertTrue(assertThrows(IllegalStateException.class, () -> MeshPipeline.run(invalid, Ops.tangents()))
            .getMessage().contains("F32x4"));
    }

    @Test
    void weldUsesFirstRepresentativeAndRemovesCollapsedTriangles() {
        var m = mesh(new float[]{0,0,0, .009f,0,0, .018f,0,0, 0,1,0, 0,0,1}, 0,3,4, 1,3,4, 2,3,4, 0,1,3);
        var result = MeshPipeline.run(m, Ops.weld(.01f));
        assertEquals(4, result.vertexCount());
        assertEquals(9, result.indicesOrNull().length);
    }

    @Test
    void unsignedAndHalfViewsRoundTrip() {
        var m = mesh(new float[]{0,0,0});
        var b = m.addAttribute(COLOR,0,VertexFormat.U8x4);
        var s = m.addAttribute(JOINTS,0,VertexFormat.U16x4);
        var h = m.addAttribute(UV,0,VertexFormat.F16x2);
        b.setInt(0,0,200); s.setInt(0,1,60000); h.set2f(0,.5f,.75f);
        assertEquals(200, b.getInt(0,0)); assertEquals(200f,b.getFloat(0,0));
        assertEquals(60000, s.getInt(0,1)); assertEquals(60000f,s.getFloat(0,1));
        assertEquals(.5f,h.getFloat(0,0)); assertEquals(.75f,h.getFloat(0,1));
    }
}
