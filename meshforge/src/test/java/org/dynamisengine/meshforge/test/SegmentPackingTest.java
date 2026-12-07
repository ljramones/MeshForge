package org.dynamisengine.meshforge.test;

import com.sun.management.ThreadMXBean;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.management.BufferPoolMXBean;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.List;
import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.LodLevel;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimeMeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.junit.jupiter.api.Test;
import static java.lang.foreign.ValueLayout.JAVA_BYTE;
import static org.junit.jupiter.api.Assertions.*;

class SegmentPackingTest {
    private static void stream(ByteBuffer expected, ByteBuffer actual, MemorySegment storage, long offset) {
        assertEquals(expected, actual);
        var bytes = MemorySegment.ofBuffer(actual);
        assertEquals(expected.remaining(), bytes.byteSize());
        assertEquals(expected.order(), actual.order());
        assertEquals(storage.asSlice(offset, bytes.byteSize()).address(), bytes.address());
        assertTrue(actual.isReadOnly());
    }

    @Test
    void everyPackedStreamBorrowsItsSliceAndMatchesTheByteBufferPath() {
        var mesh = Meshes.cube(1);
        var normals = mesh.addAttribute(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3);
        var tangents = mesh.addAttribute(AttributeSemantic.TANGENT, 0, VertexFormat.F32x4);
        var uv = mesh.addAttribute(AttributeSemantic.UV, 0, VertexFormat.F32x2);
        var colors = mesh.addAttribute(AttributeSemantic.COLOR, 0, VertexFormat.F32x4);
        var weights = mesh.addAttribute(AttributeSemantic.WEIGHTS, 0, VertexFormat.F32x4);
        for (int v = 0; v < mesh.vertexCount(); v++) {
            normals.set3f(v, 0, 1, 0);
            tangents.set4f(v, 1, 0, 0, v % 2 == 0 ? 1 : -1);
            uv.set2f(v, v / 8f, (7 - v) / 8f);
            colors.set4f(v, v / 8f, 0.75f, 0.5f, 0.25f);
            weights.set4f(v, 0.4f, 0.3f, 0.2f, 0.1f);
        }
        var range = new Submesh(0, 3, mesh.submeshes().isEmpty() ? null : mesh.submeshes().getFirst().materialId());
        mesh.setLodLevels(List.of(new LodLevel(new int[]{0,1,2}, 0.5,
            List.of(new LodLevel.Draw(range, 3, LodLevel.Method.SLOPPY, LodLevel.Status.TARGET_REACHED)))));
        for (var spec : List.of(PackSpec.realtime(), PackSpec.debug(), PackSpec.realtimeFast(),
                               PackSpec.realtimeMinimal(), PackSpec.realtimeWithMeshlets(), PackSpec.realtimeWithOctaNormals())) {
            var expected = MeshPacker.pack(mesh, spec);
            var plan = RuntimeMeshPacker.buildRuntimePlan(mesh, spec);
            long size = MeshPacker.packedByteSize(mesh, spec);
            assertEquals(size, plan.packedByteSize());
            try (var arena = Arena.ofConfined()) {
                var allocation = arena.allocate(size + 2).fill((byte) 0x56);
                var dest = allocation.asSlice(1, size);
                for (boolean planned : new boolean[]{false, true}) {
                    dest.fill((byte) 0x56);
                    var actual = planned ? RuntimeMeshPacker.packPlannedInto(plan, dest) : MeshPacker.packInto(mesh, spec, dest);
                    stream(expected.vertexBuffer(), actual.vertexBuffer(), dest, 0);
                    long offset = expected.vertexBuffer().remaining();
                    stream(expected.indexBytes(), actual.indexBytes(), dest, offset);
                    offset += expected.indexBytes().remaining();
                    for (int i = 0; i < expected.lodLevels().size(); i++) {
                        var level = expected.lodLevels().get(i);
                        stream(level.indices().buffer(), actual.lodLevels().get(i).indices().buffer(), dest, offset);
                        assertEquals(level.draws(), actual.lodLevels().get(i).draws());
                        offset += level.indices().buffer().remaining();
                    }
                    var owned = actual.copy();
                    if (expected.hasMeshlets()) {
                        var descriptors = expected.meshletDescriptorBufferOrNull();
                        stream(descriptors, actual.meshletDescriptorBufferOrNull(), dest, offset);
                        offset += descriptors.remaining();
                    }
                    assertEquals(size, offset);
                    assertEquals(expected.submeshes(), actual.submeshes());
                    assertEquals(0x56, allocation.get(JAVA_BYTE, 0));
                    assertEquals(0x56, allocation.get(JAVA_BYTE, size+1));
                    dest.fill((byte) 0x33);
                    assertEquals(expected.vertexBuffer(), owned.vertexBuffer());
                    assertEquals(expected.lodLevels().getFirst().indices().buffer(), owned.lodLevels().getFirst().indices().buffer());
                }
                dest.fill((byte) 0x56);
                assertThrows(IllegalArgumentException.class, () -> MeshPacker.packInto(mesh, spec, dest.asSlice(0, size-1)));
                assertThrows(IllegalArgumentException.class, () -> MeshPacker.packInto(mesh, spec, dest.asReadOnly()));
                for (long i = 0; i < size; i++) assertEquals(0x56, dest.get(JAVA_BYTE, i));
            }
        }
    }

    @Test
    void emptyBindingsAndMeshletTopologyCanUseHeapByteSegments() {
        var cube = Meshes.cube(1f);
        var spec = PackSpec.realtimeWithMeshlets();
        var meshlets = MeshPacker.pack(cube, spec).meshletsOrNull();
        var vertices = MeshletBuffers.packVertices(meshlets);
        var triangles = MeshletBuffers.packTriangles(meshlets);
        var remap = MemorySegment.ofArray(new byte[vertices.remaining()]);
        var local = MemorySegment.ofArray(new byte[triangles.remaining()]);
        assertEquals(vertices, MeshletBuffers.packVertices(meshlets, remap));
        assertEquals(triangles, MeshletBuffers.packTriangles(meshlets, local));
        assertEquals(vertices, remap.asByteBuffer());
        assertEquals(triangles, local.asByteBuffer());

        for (int[] indices : new int[][]{null, {}, {0, 1, 2}}) {
            cube.setIndices(indices);
            var size = MeshPacker.packedByteSize(cube, PackSpec.realtime());
            var destination = MemorySegment.ofArray(new byte[Math.toIntExact(size)]);
            var view = MeshPacker.packInto(cube, PackSpec.realtime(), destination);
            if (indices == null) {
                assertNull(view.indexBytes());
            } else {
                assertEquals(PackedMesh.IndexType.UINT16, view.indexType());
                assertEquals(indices.length, view.indexCount());
                assertEquals(indices.length == 0 ? 0 : 8, view.indexBytes().remaining());
            }
        }
    }

    @Test
    void largeQuantizedInputsWriteWithoutAllocatingIntermediatePayloads() {
        int count = 131_072;
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, 0, VertexFormat.F16x2)
            .add(AttributeSemantic.JOINTS, 0, VertexFormat.U16x4).build();
        var mesh = new MeshData(schema, count);
        mesh.attribute(AttributeSemantic.JOINTS, 0).setInt(count-1, 0, 500);
        mesh.attribute(AttributeSemantic.UV, 0).setFloat(count-1, 1, 0.75f);
        mesh.setIndices(new int[]{0, count-1, 1});
        var spec = PackSpec.realtime();
        var expected = MeshPacker.pack(mesh, spec);
        var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        assertNotNull(bean, "Allocation verification needs the JDK thread allocation counter");
        assertTrue(bean.isThreadAllocatedMemoryEnabled(), "Thread allocation counting must be enabled");
        var pool = ManagementFactory.getPlatformMXBeans(BufferPoolMXBean.class).stream()
            .filter(p -> p.getName().equals("direct")).findFirst().orElseThrow();
        try (var arena = Arena.ofConfined()) {
            var output = arena.allocate(MeshPacker.packedByteSize(mesh, spec));
            for (int i = 0; i < 6; i++) MeshPacker.packInto(mesh, spec, output);
            long direct = pool.getTotalCapacity();
            long before = bean.getCurrentThreadAllocatedBytes();
            var actual = MeshPacker.packInto(mesh, spec, output);
            long allocated = bean.getCurrentThreadAllocatedBytes() - before;
            assertTrue(allocated >= 0 && allocated < 32_768, "Heap bytes allocated: " + allocated);
            long directGrowth = pool.getTotalCapacity() - direct;
            assertTrue(directGrowth <= 0, "Pack allocated a direct buffer");
            System.out.printf("Segment pack: %d output bytes, %d heap bytes, %d direct buffer growth%n",
                output.byteSize(), allocated, directGrowth);
            stream(expected.vertexBuffer(), actual.vertexBuffer(), output, 0);
            stream(expected.indexBytes(), actual.indexBytes(), output, expected.vertexBuffer().remaining());
        }
    }
}
