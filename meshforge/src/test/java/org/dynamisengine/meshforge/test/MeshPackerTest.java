package org.dynamisengine.meshforge.test;

import org.junit.jupiter.api.Test;
import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.pack.packer.PackProfile;
import org.dynamisengine.meshforge.pack.packer.RuntimeMeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimePackWorkspace;
import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.dynamisengine.vectrix.core.Vector3f;
import org.dynamisengine.vectrix.gpu.OctaNormal;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.ReadOnlyBufferException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MeshPackerTest {

    @Test
    void realtimeLayoutHasExpectedOffsetsAndStride() {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.TANGENT, 0, VertexFormat.F32x4)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2)
            .add(AttributeSemantic.COLOR, 0, VertexFormat.F32x4)
            .add(AttributeSemantic.JOINTS, 0, VertexFormat.I32x4)
            .add(AttributeSemantic.WEIGHTS, 0, VertexFormat.F32x4)
            .build();

        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            4,
            new int[] {0, 1, 2, 0, 2, 3},
            List.of(new Submesh(0, 6, "m"))
        );

        PackedMesh packed = MeshPacker.pack(mesh, PackSpec.realtime());
        assertEquals(36, packed.layout().strideBytes());

        assertEquals(0, packed.layout().entry(new AttributeKey(AttributeSemantic.POSITION, 0)).offsetBytes());
        assertEquals(12, packed.layout().entry(new AttributeKey(AttributeSemantic.NORMAL, 0)).offsetBytes());
        assertEquals(16, packed.layout().entry(new AttributeKey(AttributeSemantic.TANGENT, 0)).offsetBytes());
        assertEquals(20, packed.layout().entry(new AttributeKey(AttributeSemantic.UV, 0)).offsetBytes());
        assertEquals(24, packed.layout().entry(new AttributeKey(AttributeSemantic.COLOR, 0)).offsetBytes());
        assertEquals(28, packed.layout().entry(new AttributeKey(AttributeSemantic.JOINTS, 0)).offsetBytes());
        assertEquals(32, packed.layout().entry(new AttributeKey(AttributeSemantic.WEIGHTS, 0)).offsetBytes());

        assertNotNull(packed.indexBuffer());
        assertEquals(PackedMesh.IndexType.UINT16, packed.indexBuffer().type());
    }

    @Test
    void debugLayoutHasExpectedStride() {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.TANGENT, 0, VertexFormat.F32x4)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2)
            .add(AttributeSemantic.COLOR, 0, VertexFormat.F32x4)
            .add(AttributeSemantic.JOINTS, 0, VertexFormat.I32x4)
            .add(AttributeSemantic.WEIGHTS, 0, VertexFormat.F32x4)
            .build();

        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            3,
            new int[] {0, 1, 2},
            List.of(new Submesh(0, 3, "m"))
        );

        PackedMesh packed = MeshPacker.pack(mesh, PackSpec.debug());
        assertEquals(96, packed.layout().strideBytes());
        assertEquals(PackedMesh.IndexType.UINT16, packed.indexBuffer().type());
    }

    @Test
    void debugBytesMatchAllDeclaredFormatsInEveryPackPath() {
        MeshData mesh = new MeshData(VertexSchema.standardSkinned(), 2);
        mesh.addAttribute(AttributeSemantic.COLOR, 0, VertexFormat.F32x4);
        mesh.attribute(AttributeSemantic.POSITION, 0).set3f(1, 3f, 2f, 1f);
        mesh.attribute(AttributeSemantic.NORMAL, 0).set3f(1, 0f, 1f, 0f);
        mesh.attribute(AttributeSemantic.TANGENT, 0).set4f(1, 1f, 0f, 0f, -1f);
        mesh.attribute(AttributeSemantic.UV, 0).set2f(1, 0.5f, 1f);
        mesh.attribute(AttributeSemantic.COLOR, 0).set4f(1, 0.1f, 0.2f, 0.3f, 0.4f);
        mesh.attribute(AttributeSemantic.JOINTS, 0).setInt(1, 2, 40000);
        mesh.attribute(AttributeSemantic.WEIGHTS, 0).set4f(1, 0.75f, 0f, 0.25f, 0f);

        PackSpec spec = PackSpec.debug();
        var packed = MeshPacker.pack(mesh, spec);
        var layout = packed.layout();
        var direct = new RuntimePackWorkspace();
        var planned = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(mesh, spec, direct);
        RuntimeMeshPacker.packPlannedInto(RuntimeMeshPacker.buildRuntimePlan(mesh, spec), planned);
        for (var bytes : List.of(packed.vertexBuffer(), MeshPacker.pack(mesh, spec, new PackProfile()).vertexBuffer(),
                                 direct.vertexBuffer(), planned.vertexBuffer())) {
            assertEquals(ByteOrder.LITTLE_ENDIAN, bytes.order());
            for (var entry : layout.entries().values()) {
                var attribute = mesh.attribute(entry.key());
                assertEquals(spec.targetFormat(entry.key()), entry.format());
                int offset = layout.strideBytes() + entry.offsetBytes();
                for (int c = 0; c < entry.format().components(); c++) {
                    if (entry.key().semantic() == AttributeSemantic.JOINTS) {
                        assertEquals(attribute.getInt(1, c) & 0xffff, bytes.getInt(offset + c * 4));
                    } else {
                        assertEquals(attribute.getFloat(1, c), bytes.getFloat(offset + c * 4));
                    }
                }
            }
        }
    }

    @Test
    void packedBuffersAreIndependentReadOnlyViewsReadyForUpload() {
        var packed = MeshPacker.pack(Meshes.cube(1f), PackSpec.realtimeWithMeshlets());
        for (var bytes : List.of(packed.vertexBuffer(), packed.indexBuffer().buffer(),
                                 packed.meshletDescriptorBufferOrNull())) {
            assertTrue(bytes.isDirect());
            assertTrue(bytes.remaining() > 0);
            assertEquals(ByteOrder.LITTLE_ENDIAN, bytes.order());
            assertThrows(ReadOnlyBufferException.class, () -> bytes.put(0, (byte) 42));
            bytes.position(bytes.limit());
        }
        assertEquals(96, packed.vertexBuffer().remaining());
        assertEquals(72, packed.indexBuffer().buffer().remaining());
        assertEquals(0, packed.meshletDescriptorBufferOrNull().position());

        ByteBuffer source = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN);
        source.putInt(4, 123).position(4);
        var index = new PackedMesh.IndexBufferView(PackedMesh.IndexType.UINT32, source, 1);
        var copy = new PackedMesh(packed.layout(), source, index, List.of(), null, source, 4);
        org.junit.jupiter.api.Assertions.assertSame(index, copy.indexBuffer()); // share the immutable snapshot
        source.putInt(4, 456);
        assertEquals(123, copy.vertexBuffer().getInt());
        assertEquals(123, copy.indexBuffer().buffer().getInt());
        assertEquals(123, copy.meshletDescriptorBufferOrNull().getInt());
    }

    @Test
    void indexPolicyFallsBackToUint32() {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .build();

        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            70000,
            new int[] {0, 1, 69999},
            List.of(new Submesh(0, 3, "m"))
        );

        PackedMesh packed = MeshPacker.pack(mesh, PackSpec.realtime());
        assertNotNull(packed.indexBuffer());
        assertEquals(PackedMesh.IndexType.UINT32, packed.indexBuffer().type());
        var bytes = packed.indexBuffer().buffer();
        assertEquals(3 * Integer.BYTES, bytes.remaining());
        assertEquals(0, bytes.getInt());
        assertEquals(1, bytes.getInt());
        assertEquals(69999, bytes.getInt());

    }

    @Test
    void missingNormalsFailsWhenRequired() {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .build();

        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            3,
            new int[] {0, 1, 2},
            List.of(new Submesh(0, 3, "m"))
        );

        PackSpec spec = PackSpec.builder()
            .layout(PackSpec.LayoutMode.INTERLEAVED)
            .alignment(16)
            .indexPolicy(PackSpec.IndexPolicy.AUTO_16_IF_POSSIBLE)
            .target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .failIfMissingNormals(true)
            .build();

        assertThrows(IllegalStateException.class, () -> MeshPacker.pack(mesh, spec));
    }

    @Test
    void realtimeWithMeshletsBuildsDescriptorsWithinLimits() {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .build();

        int vertexCount = 16;
        int[] indices = {
            0, 1, 2, 0, 2, 3,
            4, 5, 6, 4, 6, 7,
            8, 9, 10, 8, 10, 11,
            12, 13, 14, 12, 14, 15
        };
        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            vertexCount,
            indices,
            List.of(new Submesh(0, indices.length, "m"))
        );

        float[] pos = mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
        assertNotNull(pos);
        for (int i = 0; i < vertexCount; i++) {
            pos[i * 3] = i;
            pos[i * 3 + 1] = 0.0f;
            pos[i * 3 + 2] = 0.0f;
        }

        PackSpec spec = PackSpec.builder()
            .layout(PackSpec.LayoutMode.INTERLEAVED)
            .alignment(16)
            .indexPolicy(PackSpec.IndexPolicy.AUTO_16_IF_POSSIBLE)
            .target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .meshletsEnabled(true)
            .maxMeshletVertices(6)
            .maxMeshletTriangles(2)
            .build();

        PackedMesh packed = MeshPacker.pack(mesh, spec);
        assertTrue(packed.hasMeshlets());
        var meshlets = packed.meshletsOrNull();
        assertNotNull(meshlets);
        assertTrue(meshlets.meshletCount() >= 4);
        assertNotNull(packed.meshletDescriptorBufferOrNull());
        int expectedStride = MeshletBuffers.descriptorStrideBytes(16);
        assertEquals(expectedStride, packed.meshletDescriptorStrideBytes());
        assertEquals(meshlets.meshletCount() * expectedStride, packed.meshletDescriptorBufferOrNull().capacity());

        int totalTri = 0;
        for (int i = 0; i < meshlets.meshletCount(); i++) {
            var m = meshlets.meshlet(i);
            assertTrue(m.triangleCount() <= 2);
            assertTrue(m.uniqueVertexCount() <= 6);
            totalTri += m.triangleCount();
        }
        assertEquals(indices.length / 3, totalTri);
    }

    @Test
    void realtimeWithOctaNormalsPacksExpectedFormatAndRoundTrips() {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3)
            .build();

        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            3,
            new int[] {0, 1, 2},
            List.of(new Submesh(0, 3, "m"))
        );

        mesh.attribute(AttributeSemantic.POSITION, 0).set3f(0, 0.0f, 0.0f, 0.0f);
        mesh.attribute(AttributeSemantic.POSITION, 0).set3f(1, 1.0f, 0.0f, 0.0f);
        mesh.attribute(AttributeSemantic.POSITION, 0).set3f(2, 0.0f, 1.0f, 0.0f);
        mesh.attribute(AttributeSemantic.NORMAL, 0).set3f(0, 0.0f, 0.0f, 1.0f);
        mesh.attribute(AttributeSemantic.NORMAL, 0).set3f(1, 0.57735f, 0.57735f, 0.57735f);
        mesh.attribute(AttributeSemantic.NORMAL, 0).set3f(2, -0.2f, 0.95f, 0.24f);

        PackedMesh packed = MeshPacker.pack(mesh, PackSpec.realtimeWithOctaNormals());

        var normalEntry = packed.layout().entry(new AttributeKey(AttributeSemantic.NORMAL, 0));
        assertNotNull(normalEntry);
        assertEquals(VertexFormat.OCTA_SNORM16x2, normalEntry.format());
        assertEquals(PackSpec.NormalPacking.OCTA_SNORM16x2, PackSpec.realtimeWithOctaNormals().normalPacking());

        ByteBuffer vb = packed.vertexBuffer();
        int stride = packed.layout().strideBytes();
        int normalOff = normalEntry.offsetBytes();

        Vector3f decoded = new Vector3f();
        int packed0 = vb.getInt(normalOff);
        OctaNormal.decodeSnorm16(packed0, decoded);
        assertEquals(0.0f, decoded.x(), 0.02f);
        assertEquals(0.0f, decoded.y(), 0.02f);
        assertEquals(1.0f, decoded.z(), 0.02f);

        int packed1 = vb.getInt(stride + normalOff);
        OctaNormal.decodeSnorm16(packed1, decoded);
        assertEquals(0.57735f, decoded.x(), 0.03f);
        assertEquals(0.57735f, decoded.y(), 0.03f);
        assertEquals(0.57735f, decoded.z(), 0.03f);
    }

    @Test
    void realtimePackWritesSkinnedJointAndWeightBuffers() {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.JOINTS, 0, VertexFormat.I32x4)
            .add(AttributeSemantic.WEIGHTS, 0, VertexFormat.F32x4)
            .build();

        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            1,
            new int[] {0, 0, 0},
            List.of(new Submesh(0, 3, "m"))
        );
        mesh.attribute(AttributeSemantic.POSITION, 0).set3f(0, 0.0f, 0.0f, 0.0f);
        var joints = mesh.attribute(AttributeSemantic.JOINTS, 0);
        joints.setInt(0, 0, 2);
        joints.setInt(0, 1, 7);
        joints.setInt(0, 2, 13);
        joints.setInt(0, 3, 255);
        var weights = mesh.attribute(AttributeSemantic.WEIGHTS, 0);
        weights.set4f(0, 0.5f, 0.25f, 0.25f, 0.0f);

        PackedMesh packed = MeshPacker.pack(mesh, PackSpec.realtime());
        int jointsOff = packed.layout().entry(new AttributeKey(AttributeSemantic.JOINTS, 0)).offsetBytes();
        int weightsOff = packed.layout().entry(new AttributeKey(AttributeSemantic.WEIGHTS, 0)).offsetBytes();
        ByteBuffer vb = packed.vertexBuffer();

        int packedJoints = vb.getInt(jointsOff);
        int expectedJoints = (2 & 0xFF) | ((7 & 0xFF) << 8) | ((13 & 0xFF) << 16) | ((255 & 0xFF) << 24);
        assertEquals(expectedJoints, packedJoints);
        int packedWeights = vb.getInt(weightsOff);
        assertEquals(128 | (63 << 8) | (64 << 16), packedWeights);
    }
}
