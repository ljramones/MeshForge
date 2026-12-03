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
        var schema = VertexSchema.builder().add(POSITION,0,VertexFormat.F32x3).build();
        return new MeshData(Topology.TRIANGLES,schema,count,indices,List.of(new Submesh(0,indices.length,0)));
    }

    @Test
    void reusedWorkspaceMatchesFreshPadding() {
        var spec=PackSpec.realtime();
        var rich=mesh(3,0,1,2);
        rich.addAttribute(COLOR,0,VertexFormat.F32x4).set4f(0,1,1,1,1);
        var small=mesh(3,0,1,2);
        var reused=new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(rich,spec,reused);
        RuntimeMeshPacker.packInto(small,spec,reused);
        var fresh=new RuntimePackWorkspace();
        RuntimeMeshPacker.packPlannedInto(RuntimeMeshPacker.buildRuntimePlan(small,spec),fresh);
        assertEquals(fresh.vertexBuffer(),reused.vertexBuffer());
    }

    @Test
    void choosesLosslessRangesAndNormalizedWeights() {
        var m=mesh(3,0,1,2);
        var uv=m.addAttribute(UV,0,VertexFormat.F32x2);
        uv.set2f(0,.5f,1);
        var joints=m.addAttribute(JOINTS,0,VertexFormat.U16x4);
        m.addAttribute(WEIGHTS,0,VertexFormat.F32x4).set4f(0,.5f,.25f,.25f,0);
        var spec=PackSpec.realtime();
        var p=MeshPacker.pack(m,spec);
        var u=p.layout().entry(new AttributeKey(UV,0));
        assertEquals("UNORM16x2",u.format().name());
        assertEquals(32768,Short.toUnsignedInt(p.vertexBuffer().getShort(u.offsetBytes())));
        int at=p.layout().entry(new AttributeKey(WEIGHTS,0)).offsetBytes();
        int sum=0;
        for (int c=0;c<4;c++) sum+=Byte.toUnsignedInt(p.vertexBuffer().get(at+c));
        assertEquals(255,sum);
        var ws=new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(m,spec,ws);
        uv.set2f(0,3.125f,-1); joints.setInt(0,1,60000);
        p=MeshPacker.pack(m,spec);
        assertEquals(VertexFormat.F32x2,p.layout().entry(new AttributeKey(UV,0)).format());
        var j=p.layout().entry(new AttributeKey(JOINTS,0));
        assertEquals(VertexFormat.U16x4,j.format());
        assertEquals(60000,Short.toUnsignedInt(p.vertexBuffer().getShort(j.offsetBytes()+2)));
        RuntimeMeshPacker.packInto(m,spec,ws);
        assertEquals(p.vertexBuffer(),ws.vertexBuffer());
    }

    @Test
    void indexRestartAndFourByteAlignment() {
        var spec=PackSpec.realtime();
        var p=MeshPacker.pack(mesh(65536,0,1,65535),spec);
        assertEquals(PackedMesh.IndexType.UINT32,p.indexBuffer().type());
        var small=mesh(65535,0,1,65534);
        p=MeshPacker.pack(small,spec);
        assertEquals(PackedMesh.IndexType.UINT16,p.indexBuffer().type());
        assertEquals(8,p.indexBuffer().buffer().remaining());
        assertEquals(0,p.indexBuffer().buffer().getShort(6));
        var ws=new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(small,spec,ws);
        assertEquals(p.indexBuffer().buffer(),ws.indexBufferOrNull());
    }

    @Test
    void plannedGeometryIsAnIndependentSnapshot() {
        var m=mesh(3,0,1,2);
        var j=m.addAttribute(JOINTS,0,VertexFormat.U16x4);
        var plan=RuntimeMeshPacker.buildRuntimePlan(m,PackSpec.realtime());
        m.attribute(POSITION,0).rawFloatArrayOrNull()[0]=7;
        j.setInt(0,0,42);
        m.indicesOrNull()[0]=2;
        m.setSubmeshes(List.of());
        var ws=new RuntimePackWorkspace();
        RuntimeMeshPacker.packPlannedInto(plan,ws);
        assertEquals(0f,ws.vertexBuffer().getFloat(0));
        assertEquals(0,ws.vertexBuffer().get(plan.layout().entry(new AttributeKey(JOINTS,0)).offsetBytes()));
        assertEquals(0,ws.indexBufferOrNull().getShort(0));
        assertEquals(3,ws.submeshIndexCount(0));
    }
}
