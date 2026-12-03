package org.dynamisengine.meshforge.mgi;

import com.sun.management.ThreadMXBean;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;

import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MgiReaderValidationTest {

    @Test
    void readsReleasedV10AndChecksEachV11Chunk() throws Exception {
        var path = Path.of(getClass().getResource("/compatibility/cube-v1.0.mgi").toURI());
        byte[] old = Files.readAllBytes(path);
        var codec = new MgiMeshDataCodec();
        var mesh = codec.read(old);
        assertEquals(36, mesh.indicesOrNull().length);
        assertEquals(MgiVersion.V1_0, new MgiReader().read(old).header().version());
        byte[] current = codec.write(mesh);
        var file = new MgiReader().read(current);
        assertEquals(MgiVersion.V1_1, file.header().version());
        for (var chunk : file.chunks()) {
            byte[] changed = current.clone();
            changed[Math.toIntExact(chunk.offsetBytes())] ^= 1;
            assertRejected(() -> codec.read(changed), "CRC32C");
        }
    }

    @Test
    void rejectsChunkCountBeyondDirectory() throws Exception {
        byte[] bytes = validBytes();
        assertRejected(() -> new MgiReader().read(Arrays.copyOf(bytes, bytes.length - 1)), "directory");
        var header = MgiHeader.v1(Integer.MAX_VALUE, MgiConstants.HEADER_SIZE_BYTES, 1);
        var directory = new java.io.ByteArrayInputStream(bytes, MgiConstants.HEADER_SIZE_BYTES,
            bytes.length - MgiConstants.HEADER_SIZE_BYTES);
        assertBoundedAllocation("directory", bytes.length, () -> new MgiReader().readFileDirectory(directory, header, bytes.length));
    }

    @Test
    void rejectsVertexCountBeyondStream() throws Exception {
        rejectsInconsistentField(MgiChunkType.MESH_TABLE, 0, -1, "vertex");
        byte[] triangle = new byte[36];
        var entry = new MgiChunkEntry(MgiChunkType.VERTEX_STREAMS.id(), 0, triangle.length, 0);
        var position = new MgiStaticMeshWriter.AttributeSpec(MgiStaticMeshWriter.SEM_POSITION, 3, 1, 12);
        assertBoundedAllocation("vertices", triangle.length, () ->
            MgiStaticMeshReader.decodeVertexStreams(triangle, entry, List.of(position), 178_956_971));
    }

    @Test
    void rejectsSchemaCountBeyondTable() throws Exception {
        rejectsInconsistentField(MgiChunkType.ATTRIBUTE_SCHEMA, 0, 4, "schema count");
        var descriptors = ByteBuffer.allocate(48).order(ByteOrder.LITTLE_ENDIAN);
        assertBoundedAllocation("schema", descriptors.remaining(), () ->
            MgiStaticMeshReader.decodeAttributeDescriptors(descriptors, 3 + 0x10000000));
    }

    @Test
    void rejectsSubmeshCountBeyondTable() throws Exception {
        rejectsInconsistentField(MgiChunkType.MESH_TABLE, 8, -1, "submesh");
        byte[] table = new byte[16];
        var entry = new MgiChunkEntry(MgiChunkType.SUBMESH_TABLE.id(), 0, table.length, 0);
        assertBoundedAllocation("submeshes", table.length, () ->
            MgiStaticMeshReader.decodeSubmeshes(table, entry, 1 + 0x40000000, MgiVersion.V1_0));
    }

    private static void rejectsInconsistentField(MgiChunkType type, int field, int value, String label) throws Exception {
        var codec = new MgiMeshDataCodec();
        byte[] bytes = Files.readAllBytes(Path.of(
            MgiReaderValidationTest.class.getResource("/compatibility/cube-v1.0.mgi").toURI()));
        MgiChunkEntry chunk = new MgiReader().read(bytes).chunks().stream()
            .filter(entry -> entry.type() == type.id()).findFirst().orElseThrow();
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(Math.toIntExact(chunk.offsetBytes()) + field, value);
        assertRejected(() -> codec.read(bytes), label);
    }

    private static void assertBoundedAllocation(String field, int inputBytes, Executable validation) {
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
            boolean measure = bean != null && bean.isThreadAllocatedMemoryEnabled();
            long before = measure ? bean.getCurrentThreadAllocatedBytes() : 0;
            assertThrows(MgiValidationException.class, validation);
            if (measure) {
                long allocated = bean.getCurrentThreadAllocatedBytes() - before;
                assertTrue(allocated < (1L << 20) + inputBytes, "allocated " + allocated);
                System.out.println("MGI " + field + " count rejection allocated " + allocated + " bytes");
            }
        });
    }

    private static void assertRejected(Executable read, String field) {
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            var error = assertThrows(MgiValidationException.class, read);
            assertTrue(error.getMessage().contains(field), error::getMessage);
        });
    }

    @Test
    void rejectsInvalidMagicOnRead() throws Exception {
        byte[] bytes = validBytes();
        bytes[0] = (byte) 0x00;

        MgiReader reader = new MgiReader();
        assertThrows(MgiValidationException.class, () -> reader.read(bytes));
    }

    @Test
    void rejectsUnsupportedVersionOnRead() throws Exception {
        byte[] bytes = validBytes();
        // major version at byte offset 4.
        bytes[4] = 0x02;
        bytes[5] = 0x00;
        bytes[6] = 0x00;
        bytes[7] = 0x00;

        MgiReader reader = new MgiReader();
        assertThrows(MgiValidationException.class, () -> reader.read(bytes));
    }

    @Test
    void rejectsDirectoryOffsetBeforeHeaderOnRead() throws Exception {
        byte[] bytes = validBytes();
        // chunkDirectoryOffset at byte offset 20 (little-endian long).
        bytes[20] = 0x08;
        bytes[21] = 0x00;
        bytes[22] = 0x00;
        bytes[23] = 0x00;
        bytes[24] = 0x00;
        bytes[25] = 0x00;
        bytes[26] = 0x00;
        bytes[27] = 0x00;

        MgiReader reader = new MgiReader();
        assertThrows(MgiValidationException.class, () -> reader.read(bytes));
    }

    private static byte[] validBytes() throws Exception {
        long payloadStart = MgiConstants.HEADER_SIZE_BYTES + (5L * MgiConstants.CHUNK_ENTRY_SIZE_BYTES);
        List<MgiChunkEntry> chunks = List.of(
            new MgiChunkEntry(MgiChunkType.MESH_TABLE.id(), payloadStart, 0, 0),
            new MgiChunkEntry(MgiChunkType.ATTRIBUTE_SCHEMA.id(), payloadStart, 0, 0),
            new MgiChunkEntry(MgiChunkType.VERTEX_STREAMS.id(), payloadStart, 0, 0),
            new MgiChunkEntry(MgiChunkType.INDEX_DATA.id(), payloadStart, 0, 0),
            new MgiChunkEntry(MgiChunkType.SUBMESH_TABLE.id(), payloadStart, 0, 0)
        );

        MgiFile file = new MgiFile(MgiHeader.v1(chunks.size(), MgiConstants.HEADER_SIZE_BYTES, 1), chunks);
        return new MgiWriter().write(file);
    }
}
