package org.dynamisengine.meshforge.test;

import java.util.List;
import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimeMeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimePackWorkspace;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class UnifiedPackingTest {
    @Test
    void emptyIndicesHaveAnIndexBindingEvenWhenForcing32BitIndices() {
        var cube = Meshes.cube(1f);
        var empty = new MeshData(cube.topology(), cube.schema(), cube.vertexCount(), new int[0], List.of());
        var nonIndexed = new MeshData(cube.topology(), cube.schema(), cube.vertexCount(), null, List.of());
        var spec = PackSpec.builder().target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).indexPolicy(PackSpec.IndexPolicy.FORCE_32).build();
        var workspace = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(empty, spec, workspace);
        assertEquals(PackedMesh.IndexType.UINT16, workspace.indexTypeOrNull());
        assertEquals(0, workspace.indexBufferOrNull().remaining());
        assertEquals(PackedMesh.IndexType.UINT16, MeshPacker.pack(empty, spec).indexBuffer().type());
        RuntimeMeshPacker.packPlannedInto(RuntimeMeshPacker.buildRuntimePlan(nonIndexed, spec), workspace);
        assertNull(workspace.indexTypeOrNull());
        assertNull(workspace.indexBufferOrNull());
        assertNull(MeshPacker.pack(nonIndexed, spec).indexBuffer());
    }

    @Test
    void viewTracksTheWorkspaceWhileCopyRetainsAllItsStreams() {
        var workspace = new RuntimePackWorkspace();
        var mesh = Meshes.cube(1f);
        var view = RuntimeMeshPacker.packInto(mesh, PackSpec.realtimeWithMeshlets(), workspace);
        var owned = view.copy();
        assertTrue(view.vertexBuffer().isReadOnly());
        assertTrue(view.indexBytes().isReadOnly());
        assertTrue(view.meshletDescriptorBufferOrNull().isReadOnly());
        mesh.attribute(AttributeSemantic.POSITION, 0).set3f(0, 19f, 11f, 5f);
        RuntimeMeshPacker.packInto(mesh, PackSpec.debug(), workspace);
        assertEquals(19f, view.vertexBuffer().getFloat(0));
        assertNotEquals(19f, owned.vertexBuffer().getFloat(0));
        assertFalse(view.hasMeshlets());
        assertTrue(owned.hasMeshlets());
        assertEquals(36, owned.indexCount());
        assertNotNull(owned.meshletDescriptorBufferOrNull());
    }

    @Test
    void meshletPresetWorksWithADirectAndASnapshotPlan() {
        var cube = Meshes.cube(1f);
        var spec = PackSpec.realtimeWithMeshlets();
        var expected = MeshPacker.pack(cube, spec);
        var ws = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(cube, spec, ws);
        assertEquals(expected.indexBuffer().buffer(), ws.indexBufferOrNull());
        RuntimeMeshPacker.packPlannedInto(RuntimeMeshPacker.buildRuntimePlan(cube, spec), ws);
        assertEquals(expected.vertexBuffer(), ws.vertexBuffer());
        assertEquals(expected.indexBuffer().buffer(), ws.indexBufferOrNull());
    }
}
