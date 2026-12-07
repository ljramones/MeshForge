package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.mesh.LodLevel;
import org.dynamisengine.meshforge.ops.lod.LodOptions;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.pack.packer.RuntimeMeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimePackWorkspace;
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
        mesh.setSubmeshes(List.of(new Submesh(0, 18, "oak"),
            new Submesh(18, 18, 2)));
        for (var spec : List.of(Packers.debug(), Packers.realtime(), Packers.realtimeWithMeshlets(),
                PackSpec.builder().target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
                    .indexPolicy(PackSpec.IndexPolicy.FORCE_32).build())) {
            var original = MeshPacker.pack(mesh, spec);
            byte[] bytes = MgiPackedMeshCodec.write(original, bounds);
            assertEquals(new MgiVersion(2, 0), new MgiReader().read(bytes).header().version());
            var decoded = MgiPackedMeshCodec.read(bytes);
            assertEquals(bounds, decoded.bounds());
            assertTrue(decoded.mesh().lodLevels().isEmpty());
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

    @Test void lodStreamsSurvivePackingWorkspaceReuseAndCookedRoundTrip() throws Exception {
        var base = Pipelines.realtime(Meshes.cube(1));
        var draws = List.of(new Submesh(18, 18, "oak"),
            new Submesh(0, 18, 7));
        base.setSubmeshes(draws);
        var opts = new LodOptions(List.of(.5, .25), true);
        var mesh = Ops.lodChain(opts)
            .apply(base, new MeshContext());
        assertThrows(IllegalArgumentException.class, () -> new MgiMeshDataCodec().write(mesh));
        for (var spec : List.of(Packers.realtimeWithMeshlets(), PackSpec.builder()
                .target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
                .indexPolicy(PackSpec.IndexPolicy.FORCE_32).build())) {
            var workspace = new RuntimePackWorkspace();
            var plan = RuntimeMeshPacker.buildRuntimePlan(mesh, spec);
            var borrowed = RuntimeMeshPacker.packPlannedInto(plan, workspace);
            var snapshot = borrowed.copy();
            var cooked = MgiPackedMeshCodec.write(borrowed, bounds);
            var file = new MgiReader().read(cooked);
            assertEquals(MgiVersion.V2_1, file.header().version());
            assertEquals(file.header().version(), MgiConstants.MAX_SUPPORTED_VERSION);
            assertTrue(file.chunks().stream().anyMatch(chunk -> chunk.type() == 0x1200));
            RuntimeMeshPacker.packInto(base, spec, workspace);
            assertTrue(borrowed.lodLevels().isEmpty());
            assertEquals(mesh.lodLevels().size(), snapshot.lodLevels().size());
            var decoded = MgiPackedMeshCodec.read(cooked).mesh();
            assertArrayEquals(cooked, MgiPackedMeshCodec.write(decoded, bounds));
            assertArrayEquals(cooked, MgiPackedMeshCodec.write(MeshPacker.pack(mesh, spec), bounds));
            assertEquals(snapshot.vertexBuffer(), decoded.vertexBuffer());
            for (int n = 0; n < mesh.lodLevels().size(); n++) {
                var source = mesh.lodLevels().get(n);
                var actual = decoded.lodLevels().get(n);
                assertEquals(source.draws(), actual.draws());
                assertEquals(source.error(), actual.error());
                assertEquals(source.indexCount(), actual.indices().indexCount());
                var ib = actual.indices().buffer();
                assertTrue(ib.isReadOnly());
                for (int i = 0; i < source.indexCount(); i++) {
                    int v = actual.indices().type() == PackedMesh.IndexType.UINT16
                        ? Short.toUnsignedInt(ib.getShort()) : ib.getInt();
                    assertEquals(source.index(i), v);
                }
                while (ib.hasRemaining()) assertEquals(0, ib.get());
            }
        }
    }

    @Test void anOddTriangleHasZeroUploadPaddingAndKeepsItsImplicitMaterial() throws Exception {
        var mesh = Pipelines.realtime(Meshes.cube(1));
        mesh.setSubmeshes(List.of());
        var draw = new LodLevel.Draw(new Submesh(0, 3, null), 3,
            LodLevel.Method.SLOPPY, LodLevel.Status.GRID_RESOLUTION);
        var indices = Arrays.copyOf(mesh.indicesOrNull(), 3);
        mesh.setLodLevels(List.of(new LodLevel(indices, .125, List.of(draw))));
        var packed = MeshPacker.pack(mesh, Packers.realtime());
        var decoded = MgiPackedMeshCodec.read(MgiPackedMeshCodec.write(packed, bounds)).mesh();
        var level = decoded.lodLevels().getFirst();
        assertEquals(List.of(draw), level.draws());
        assertEquals(8, level.indices().buffer().remaining());
        assertEquals(0, level.indices().buffer().getShort(6));
        var chunk = MgiLodTable.encode(packed.lodLevels(), packed.submeshes(), packed.vertexCount());
        var partial = chunk.duplicate().order(chunk.order()).limit(chunk.limit()-1);
        assertThrows(MgiValidationException.class, () -> MgiLodTable.decode(partial, List.of(), packed.vertexCount()));
        chunk.putDouble(4, -1.0);
        assertThrows(MgiValidationException.class, () -> MgiLodTable.decode(chunk, List.of(), packed.vertexCount()));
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
