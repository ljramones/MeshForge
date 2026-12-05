package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.junit.jupiter.api.Test;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MgiPackedMeshCodecTest {
    private final Aabbf bounds = new Aabbf(-1, -1, -1, 1, 1, 1);

    @Test void cookedBytesRoundTripDirectPackingAndOwnTheirStorage() throws Exception {
        var mesh = Pipelines.realtime(Meshes.cube(1));
        mesh.setSubmeshes(List.of(new org.dynamisengine.meshforge.core.mesh.Submesh(0, 18, "oak"),
            new org.dynamisengine.meshforge.core.mesh.Submesh(18, 18, 2)));
        for (var spec : List.of(Packers.debug(), Packers.realtime(), Packers.realtimeWithMeshlets(),
                PackSpec.builder().target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
                    .indexPolicy(PackSpec.IndexPolicy.FORCE_32).build())) {
            var original = MeshPacker.pack(mesh, spec);
            byte[] bytes = MgiPackedMeshCodec.write(original, bounds);
            assertEquals(new MgiVersion(2, 0), new MgiReader().read(bytes).header().version());
            var decoded = MgiPackedMeshCodec.read(bytes);
            assertEquals(bounds, decoded.bounds());
            var actual = decoded.mesh();
            assertArrayEquals(bytes, MgiPackedMeshCodec.write(actual, decoded.bounds()));
            Arrays.fill(bytes, (byte) 0);
            assertEquals(original.layout().entries(), actual.layout().entries());
            assertEquals(original.layout().strideBytes(), actual.layout().strideBytes());
            assertEquals(original.vertexBuffer(), actual.vertexBuffer());
            assertEquals(original.indexType(), actual.indexType());
            assertEquals(original.indexCount(), actual.indexCount());
            assertEquals(original.indexBytes(), actual.indexBytes());
            assertEquals(original.submeshes(), actual.submeshes());
            assertEquals(original.meshletDescriptorStrideBytes(), actual.meshletDescriptorStrideBytes());
            assertEquals(original.meshletDescriptorBufferOrNull(), actual.meshletDescriptorBufferOrNull());
            if (original.hasMeshlets()) assertEquals(original.meshletsOrNull().asList(), actual.meshletsOrNull().asList());
        }
    }

    @Test void distinguishesAbsentIndicesFromEmptyAndPreservesTypedMaterialIds() throws Exception {
        var template = MeshPacker.pack(Pipelines.realtime(Meshes.cube(1)), Packers.realtime());
        var empty = new PackedMesh.IndexBufferView(PackedMesh.IndexType.UINT16, ByteBuffer.allocate(0), 0);
        for (var index : Arrays.asList(null, empty)) {
            var packed = new PackedMesh(template.layout(), template.vertexBuffer(), index, List.of(
                new PackedMesh.SubmeshRange(0, 0, null), new PackedMesh.SubmeshRange(0, 0, 1),
                new PackedMesh.SubmeshRange(0, 0, "1")));
            var result = MgiPackedMeshCodec.read(MgiPackedMeshCodec.write(packed, bounds)).mesh();
            assertEquals(packed.indexType(), result.indexType());
            assertEquals(packed.submeshes(), result.submeshes());
        }
    }
    @Test
    void emptyMeshPreservesAbsentBounds() throws Exception {
        var template = MeshPacker.pack(Pipelines.realtime(Meshes.cube(1)), Packers.realtime());
        var empty = new PackedMesh(template.layout(), ByteBuffer.allocate(0), null, List.of());
        var decoded = MgiPackedMeshCodec.read(MgiPackedMeshCodec.write(empty, null));
        assertNull(decoded.bounds());
        assertEquals(0, decoded.mesh().vertexCount());
    }

    @Test
    void detectsDamagedCookedStream() throws Exception {
        var packed = MeshPacker.pack(Pipelines.realtime(Meshes.cube(1)), Packers.realtime());
        var file = MgiPackedMeshCodec.write(packed, bounds);
        file[file.length - 1] ^= 1;
        assertThrows(MgiValidationException.class, () -> MgiPackedMeshCodec.read(file));
    }

    @Test
    void cookingIdentitiesIncludeOperationsAndTargetFormats() {
        assertNotEquals(Pipelines.realtimeIdentity(), Pipelines.realtimeFastIdentity());
        var a = PackSpec.builder().target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .target(AttributeSemantic.UV, 0, VertexFormat.F32x2).build();
        var b = PackSpec.builder().target(AttributeSemantic.UV, 0, VertexFormat.F32x2)
            .target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        assertEquals(a.stableHash(), b.stableHash());
        assertNotEquals(a.stableHash(), Packers.realtimeWithMeshlets().stableHash());
    }
}
