package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.weld.ExactWeldOp;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ExactWeldTest {
    @Test void rawBitsSeamsAndFirstReferencedRepresentatives() {
        var mesh = new MeshData(VertexSchema.builder().add(AttributeSemantic.POSITION, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, VertexFormat.F16x2).build(), 8);
        mesh.setIndices(new int[]{5, 1, 0, 2, 3, 4, 5, 6, 1});
        var pos = mesh.attribute(AttributeSemantic.POSITION, 0);
        pos.setFloat(2, 0, -0f);
        pos.setFloat(3, 0, Float.intBitsToFloat(0x7fc00001));
        pos.setFloat(4, 0, Float.intBitsToFloat(0x7fc00002));
        pos.setFloat(6, 0, Float.intBitsToFloat(0x7fc00001));
        mesh.attribute(AttributeSemantic.UV, 0).setInt(1, 1, 0x8000);
        assertArrayEquals(new int[]{5,5,5,2,3,4,5,3,5}, Ops.shadowIndexBuffer(mesh));
        var expected = new int[]{0,1,0,2,3,4,0,3,1};
        assertArrayEquals(new int[]{0,1,2,3,4,0,3,-1}, ExactWeldOp.generateRemap(mesh).oldToNew());
        var welded = Ops.weldExact().apply(mesh, new MeshContext());
        assertEquals(5, welded.vertexCount());
        assertArrayEquals(expected, welded.indicesOrNull());
        assertEquals(0x7fc00002, Float.floatToRawIntBits(welded.attribute(AttributeSemantic.POSITION, 0).getFloat(4,0)));
        assertEquals(5, mesh.indicesOrNull()[0]);
    }

    @Test void nonindexedMorphSeamsAndEmptyIndices() {
        var mesh = new MeshData(VertexSchema.builder().add(AttributeSemantic.POSITION, VertexFormat.F32x3).build(), 3);
        mesh.addMorphTarget(new MorphTarget("raise", new float[]{0,0,0, 0,1,0, 0,0,0}, null, null));
        assertArrayEquals(new int[]{0,0,0}, Ops.shadowIndexBuffer(mesh));
        var welded = Ops.weldExact().apply(mesh, new MeshContext());
        assertArrayEquals(new int[]{0,1,0}, welded.indicesOrNull());
        assertArrayEquals(new float[]{0,0,0, 0,1,0}, welded.morphTargets().getFirst().positionDeltas());
        mesh.setIndices(new int[0]);
        assertArrayEquals(new int[0], Ops.shadowIndexBuffer(mesh));
        assertEquals(0, Ops.weldExact().apply(mesh,new MeshContext()).vertexCount());
    }
    @Test void integerAttributesAndMaterialDrawsSurviveCompaction() {
        var mesh = new MeshData(VertexSchema.builder().add(AttributeSemantic.POSITION, VertexFormat.F32x3)
            .add(AttributeSemantic.JOINTS, VertexFormat.U8x4)
            .add(AttributeSemantic.COLOR, VertexFormat.I32x1).build(), 4);
        mesh.setIndices(new int[]{3,1,0, 3,2,1});
        mesh.setSubmeshes(java.util.List.of(new Submesh(0,3,"stone"), new Submesh(3,3,"trim")));
        mesh.attribute(AttributeSemantic.JOINTS,0).setInt(1,2,255);
        mesh.attribute(AttributeSemantic.COLOR,0).setInt(2,0,0x01000001);
        var context = new MeshContext();
        var welded = Ops.weldExact().apply(mesh,context);
        assertEquals(mesh.submeshes(), welded.submeshes());
        assertArrayEquals(new int[]{0,1,0, 0,2,1}, welded.indicesOrNull());
        assertArrayEquals(new int[]{0,1,2,0}, (int[])context.get("weld.vertexRemap"));
        assertEquals(mesh.attribute(AttributeSemantic.JOINTS,0).getInt(1,2),
            welded.attribute(AttributeSemantic.JOINTS,0).getInt(1,2));
        assertEquals(0x01000001, welded.attribute(AttributeSemantic.COLOR,0).getInt(2,0));
    }

}
