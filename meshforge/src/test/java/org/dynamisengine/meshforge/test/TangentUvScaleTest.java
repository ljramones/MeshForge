package org.dynamisengine.meshforge.test;

import java.util.List;

import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class TangentUvScaleTest {
    @ParameterizedTest(name = "U × 2^{0}, V × {2} × 2^{1}")
    @CsvSource({"-36,-36,1", "-36,-36,-1", "36,36,1", "36,36,-1", "-30,30,1", "-30,30,-1", "0,0,1", "-140,-140,1", "120,120,1"})
    void wellConditionedFaceKeepsItsFrameNextToASliver(int uExponent, int vExponent, int orientation) {
        var mesh = mesh(new float[]{0,0,0, 1,0,0, 0,1,0, -1,0,0, 0,-1,0}, 0,1,2, 0,3,4);
        float u = Math.scalb(1f, uExponent);
        float v = Math.scalb((float) orientation, vExponent);
        var uv = mesh.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(1, u, 0);
        uv.set2f(2, 0, v);
        uv.set2f(3, u, v);
        uv.set2f(4, u, v * (1f + 0x1p-22f));

        var result = MeshPipeline.run(mesh, Ops.normals(180), Ops.tangents());
        assertArrayEquals(new int[]{0, 1, 2, 0, 3, 4}, result.indicesOrNull());
        var tangent = result.attribute(TANGENT, 0);
        // Vertex 0 is shared. Its usable UV face has increasing U along +X at every scale.
        for (int vertex = 0; vertex < 3; vertex++) {
            assertEquals(1f, tangent.getFloat(vertex, 0), 1e-6f);
            assertEquals(0f, tangent.getFloat(vertex, 1), 1e-6f);
            assertEquals(0f, tangent.getFloat(vertex, 2), 1e-6f);
            assertEquals((float) -orientation, tangent.getFloat(vertex, 3));
        }
    }

    @ParameterizedTest(name = "UV edges ({0},{1}), ({2},{3})")
    @CsvSource({"0,1,0,2", "1,1,2,2"})
    void constantUAndCollinearUvsKeepThePerpendicularFallback(float u1, float v1, float u2, float v2) {
        var mesh = mesh(new float[]{0,0,0, 1,0,0, 0,1,0}, 0,1,2);
        var uv = mesh.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(1, u1, v1);
        uv.set2f(2, u2, v2);
        var result = MeshPipeline.run(mesh, Ops.normals(180), Ops.tangents());
        assertArrayEquals(new float[]{0,1,0,1, 0,1,0,1, 0,1,0,1},
            result.attribute(TANGENT, 0).rawFloatArrayOrNull(), 0f);
    }

    private static MeshData mesh(float[] xyz, int... indices) {
        var schema = VertexSchema.builder().add(POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, xyz.length / 3, indices, List.of());
        System.arraycopy(xyz, 0, mesh.attribute(POSITION, 0).rawFloatArrayOrNull(), 0, xyz.length);
        return mesh;
    }
}
