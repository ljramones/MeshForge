package org.dynamisengine.meshforge.test;

import java.lang.foreign.ValueLayout;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HeapSegmentStorageTest {
    @Test void heapSegmentsAliasAttributesAndOwnedIndices() {
        var schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, VertexFormat.F16x2)
            .add(AttributeSemantic.JOINTS, VertexFormat.U8x4)
            .add(AttributeSemantic.COLOR, VertexFormat.I32x1).build();
        var mesh = new MeshData(schema, 3);
        assertNull(mesh.indexSegmentOrNull());
        var input = new int[] {0, 1, 2};
        mesh.setIndices(input);
        var indices = mesh.indexSegmentOrNull();
        assertFalse(indices.isNative());
        indices.setAtIndex(ValueLayout.JAVA_INT, 0, 2);
        assertEquals(0, input[0]);
        assertEquals(2, mesh.indicesOrNull()[0]);
        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        position.segment().setAtIndex(ValueLayout.JAVA_INT, 4, 0x7fc00012);
        assertEquals(0x7fc00012, Float.floatToRawIntBits(position.getFloat(1, 1)));
        var uv = mesh.attribute(AttributeSemantic.UV, 0);
        uv.setFloat(2, 1, 0.5f);
        assertEquals(Float.floatToFloat16(0.5f), uv.segment().getAtIndex(ValueLayout.JAVA_SHORT, 5));
        var joints = mesh.attribute(AttributeSemantic.JOINTS, 0);
        joints.segment().set(ValueLayout.JAVA_BYTE, 3, (byte) 255);
        assertEquals(255, joints.getInt(0, 3));
        var color = mesh.attribute(AttributeSemantic.COLOR, 0);
        color.setInt(1, 0, 0x01000001);
        assertEquals(0x01000001, color.segment().getAtIndex(ValueLayout.JAVA_INT, 1));
        var copy = mesh.copy();
        assertEquals(-1L, position.segment().mismatch(copy.attribute(position.key()).segment()));
        copy.attribute(position.key()).setFloat(1, 1, 1);
        copy.indexSegmentOrNull().setAtIndex(ValueLayout.JAVA_INT, 0, 1);
        assertEquals(0x7fc00012, Float.floatToRawIntBits(position.getFloat(1, 1)));
        assertEquals(2, indices.getAtIndex(ValueLayout.JAVA_INT, 0));
    }
}
