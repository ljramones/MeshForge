package org.dynamisengine.meshforge.mgi;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;

class MgiReaderValidationTest {

    @Test
    void rejectsChunkCountBeyondDirectory() throws Exception {
        byte[] bytes = validBytes();
        assertRejected(() -> new MgiReader().read(java.util.Arrays.copyOf(bytes, bytes.length - 1)), "directory");
    }

    @Test
    void rejectsVertexCountBeyondStream() throws Exception {
        rejectsInconsistentField(MgiChunkType.MESH_TABLE, 0, -1, "vertex");
    }

    @Test
    void rejectsSchemaCountBeyondTable() throws Exception {
        rejectsInconsistentField(MgiChunkType.ATTRIBUTE_SCHEMA, 0, 4, "schema count");
    }

    @Test
    void rejectsSubmeshCountBeyondTable() throws Exception {
        rejectsInconsistentField(MgiChunkType.MESH_TABLE, 8, -1, "submesh");
    }

    private static void rejectsInconsistentField(MgiChunkType type, int field, int value, String label) throws Exception {
        var codec = new MgiMeshDataCodec();
        byte[] bytes = java.nio.file.Files.readAllBytes(java.nio.file.Path.of(
            MgiReaderValidationTest.class.getResource("/compatibility/cube-v1.0.mgi").toURI()));
        MgiChunkEntry chunk = new MgiReader().read(bytes).chunks().stream()
            .filter(entry -> entry.type() == type.id()).findFirst().orElseThrow();
        java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            .putInt(Math.toIntExact(chunk.offsetBytes()) + field, value);
        assertRejected(() -> codec.read(bytes), label);
    }

    private static void assertRejected(org.junit.jupiter.api.function.Executable read, String field) {
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(3), () -> {
            var error = assertThrows(MgiValidationException.class, read);
            org.junit.jupiter.api.Assertions.assertTrue(error.getMessage().contains(field), error::getMessage);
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
