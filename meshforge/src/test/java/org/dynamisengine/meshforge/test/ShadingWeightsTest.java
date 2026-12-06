package org.dynamisengine.meshforge.test;

import java.util.List;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.generate.NormalWeighting;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class ShadingWeightsTest {
    private static MeshData faces(int... indices) {
        var schema = VertexSchema.builder().add(POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, 5, indices, List.of());
        float[] points = {0,0,0, 4,0,0, 0,2,0, 0,0,1, 2,0,0};
        System.arraycopy(points, 0, mesh.attribute(POSITION, 0).rawFloatArrayOrNull(), 0, points.length);
        return mesh;
    }

    @Test
    void planarSubdivisionPreservesAngleWeightedNormalsAcrossAnAdjacentFace() {
        var original = faces(0,1,2, 0,3,1);
        var divided = faces(0,4,2, 4,1,2, 0,3,1);
        for (float crease : new float[] {120, 180}) {
            var op = Ops.normals(crease, NormalWeighting.ANGLE);
            var a = MeshPipeline.run(original, op).attribute(NORMAL, 0);
            var b = MeshPipeline.run(divided, op).attribute(NORMAL, 0);
            for (int v = 0; v < 4; v++)
                for (int k = 0; k < 3; k++) assertEquals(a.getFloat(v,k), b.getFloat(v,k), 1e-6);
            assertEquals(Math.sqrt(0.5), a.getFloat(0, 1), 1e-6);
            var areaAngle = MeshPipeline.run(original, Ops.normals(crease, NormalWeighting.AREA_ANGLE));
            assertEquals(2.0, areaAngle.attribute(NORMAL,0).getFloat(0,2) /
                areaAngle.attribute(NORMAL,0).getFloat(0,1), 1e-6);
            var legacy = MeshPipeline.run(original, Ops.normals(crease)).attribute(NORMAL,0);
            var area = MeshPipeline.run(original, Ops.normals(crease, NormalWeighting.AREA)).attribute(NORMAL,0);
            assertArrayEquals(legacy.rawFloatArrayOrNull(), area.rawFloatArrayOrNull());
        }
        assertEquals(3, java.util.Arrays.stream(NormalWeighting.values())
            .map(w -> Ops.normals(60,w).identity()).distinct().count());
    }

    @Test
    void disconnectedFansWithTheSameHandednessKeepDistinctTangentFrames() {
        var mesh = faces(0,1,2, 0,3,4);
        mesh.attribute(POSITION,0).set3f(3,-1,0,0);
        mesh.attribute(POSITION,0).set3f(4,0,-1,0);
        var n = mesh.addAttribute(NORMAL,0,VertexFormat.F32x3);
        var uv = mesh.addAttribute(UV,0,VertexFormat.F32x2);
        for (int v=0; v<5; v++) n.set3f(v,0,0,1);
        uv.set2f(1,1,0); uv.set2f(2,0,1);
        uv.set2f(3,1,0); uv.set2f(4,0,1);
        var result = MeshPipeline.run(mesh, Ops.mikkTangents());
        assertEquals(6, result.vertexCount());
        int left = result.indicesOrNull()[0], right = result.indicesOrNull()[3];
        var tangent = result.attribute(TANGENT,0);
        assertEquals(1, tangent.getFloat(left,0));
        assertEquals(-1, tangent.getFloat(right,0));
        assertEquals(tangent.getFloat(left,3), tangent.getFloat(right,3));
        assertArrayEquals(result.indicesOrNull(), Pipelines.realtimeFast(mesh).indicesOrNull());
        assertEquals(5, MeshPipeline.run(mesh, Ops.tangents()).vertexCount());
    }
}
