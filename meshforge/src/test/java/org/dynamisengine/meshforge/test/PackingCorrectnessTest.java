package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.*;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class PackingCorrectnessTest {
    private static MeshData mesh(int count, int... indices) {
        var schema = VertexSchema.builder().add(POSITION, 0, VertexFormat.F32x3).build();
        return new MeshData(Topology.TRIANGLES, schema, count, indices, List.of(new Submesh(0, indices.length, 0)));
    }

    @Test
    void reusedWorkspaceMatchesFreshPadding() {
        var spec = PackSpec.realtime();
        var rich = mesh(3, 0, 1, 2);
        rich.addAttribute(COLOR, 0, VertexFormat.F32x4).set4f(0, 1, 1, 1, 1);
        var small = mesh(3, 0, 1, 2);
        var reused = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(rich, spec, reused);
        RuntimeMeshPacker.packInto(small, spec, reused);
        var fresh = new RuntimePackWorkspace();
        RuntimeMeshPacker.packPlannedInto(RuntimeMeshPacker.buildRuntimePlan(small, spec), fresh);
        assertEquals(fresh.vertexBuffer(), reused.vertexBuffer());
    }

    @Test
    void choosesLosslessRangesAndNormalizedWeights() {
        var source = mesh(3, 0, 1, 2);
        var uv = source.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(0, .5f, 1);
        var joints = source.addAttribute(JOINTS, 0, VertexFormat.U16x4);
        source.addAttribute(WEIGHTS, 0, VertexFormat.F32x4).set4f(0, .5f, .25f, .25f, 0);
        var spec = PackSpec.realtime();
        var packed = MeshPacker.pack(source, spec);
        var uvEntry = packed.layout().entry(new AttributeKey(UV, 0));
        assertEquals(VertexFormat.UNORM16x2, uvEntry.format());
        assertEquals(32768, Short.toUnsignedInt(packed.vertexBuffer().getShort(uvEntry.offsetBytes())));
        int weightOffset = packed.layout().entry(new AttributeKey(WEIGHTS, 0)).offsetBytes();
        int sum = 0;
        for (int c = 0; c < 4; c++) sum += Byte.toUnsignedInt(packed.vertexBuffer().get(weightOffset + c));
        assertEquals(255, sum);
        var workspace = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(source, spec, workspace);
        uv.set2f(0, 3.125f, -1);
        joints.setInt(0, 1, 60000);
        packed = MeshPacker.pack(source, spec);
        assertEquals(VertexFormat.F32x2, packed.layout().entry(new AttributeKey(UV, 0)).format());
        var jointEntry = packed.layout().entry(new AttributeKey(JOINTS, 0));
        assertEquals(VertexFormat.U16x4, jointEntry.format());
        assertEquals(60000, Short.toUnsignedInt(packed.vertexBuffer().getShort(jointEntry.offsetBytes() + 2)));
        RuntimeMeshPacker.packInto(source, spec, workspace);
        assertEquals(packed.vertexBuffer(), workspace.vertexBuffer());
        var plan = RuntimeMeshPacker.buildRuntimePlan(source, spec);
        RuntimeMeshPacker.packPlannedInto(plan, workspace);
        assertEquals(packed.vertexBuffer(), workspace.vertexBuffer());
    }

    @Test
    void explicitHalfUvSpecKeepsTiledCoordinates() {
        var source = mesh(3, 0, 1, 2);
        source.addAttribute(UV, 0, VertexFormat.F16x2).set2f(0, 2.5f, -0.25f);
        var spec = PackSpec.builder().target(POSITION, 0, VertexFormat.F32x3)
            .target(UV, 0, VertexFormat.F16x2).build();
        var packed = MeshPacker.pack(source, spec);
        var entry = packed.layout().entry(new AttributeKey(UV, 0));
        assertEquals(VertexFormat.F16x2, entry.format());
        assertEquals(2.5f, Float.float16ToFloat(packed.vertexBuffer().getShort(entry.offsetBytes())));
        assertEquals(-0.25f, Float.float16ToFloat(packed.vertexBuffer().getShort(entry.offsetBytes() + 2)));
    }

    @Test
    void indexRestartAndFourByteAlignment() {
        var spec = PackSpec.realtime();
        var packed = MeshPacker.pack(mesh(65536, 0, 1, 65535), spec);
        assertEquals(PackedMesh.IndexType.UINT32, packed.indexBuffer().type());
        var small = mesh(65535, 0, 1, 65534);
        packed = MeshPacker.pack(small, spec);
        assertEquals(PackedMesh.IndexType.UINT16, packed.indexBuffer().type());
        assertEquals(8, packed.indexBuffer().buffer().remaining());
        assertEquals(0, packed.indexBuffer().buffer().getShort(6));
        var workspace = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(small, spec, workspace);
        assertEquals(packed.indexBuffer().buffer(), workspace.indexBufferOrNull());
    }

    @Test
    void plannedGeometryIsAnIndependentSnapshot() {
        var source = mesh(3, 0, 1, 2);
        var joints = source.addAttribute(JOINTS, 0, VertexFormat.U16x4);
        var plan = RuntimeMeshPacker.buildRuntimePlan(source, PackSpec.realtime());
        source.attribute(POSITION, 0).rawFloatArrayOrNull()[0] = 7;
        joints.setInt(0, 0, 42);
        source.indicesOrNull()[0] = 2;
        source.setSubmeshes(List.of());
        var workspace = new RuntimePackWorkspace();
        RuntimeMeshPacker.packPlannedInto(plan, workspace);
        assertEquals(0f, workspace.vertexBuffer().getFloat(0));
        assertEquals(0, workspace.vertexBuffer().get(plan.layout().entry(new AttributeKey(JOINTS, 0)).offsetBytes()));
        assertEquals(0, workspace.indexBufferOrNull().getShort(0));
        assertEquals(3, workspace.submeshIndexCount(0));
    }
}
