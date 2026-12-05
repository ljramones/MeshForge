package org.dynamisengine.meshforge.mgi;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32C;

/**
 * Writes MGI headers, directories and checksummed chunk payloads.
 */
public final class MgiWriter {
    /** Writes the common little-endian MGI directory and per-chunk checksums for one mesh. */
    static byte[] writeChunks(MgiVersion version, Map<MgiChunkType, ByteBuffer> chunks) throws IOException {
        var header = new MgiHeader(MgiConstants.MAGIC, version, MgiConstants.FLAG_LITTLE_ENDIAN,
            chunks.size(), MgiConstants.HEADER_SIZE_BYTES, 1);
        int offset = Math.addExact(MgiConstants.HEADER_SIZE_BYTES, Math.multiplyExact(chunks.size(), MgiConstants.CHUNK_ENTRY_SIZE_BYTES));
        var entries = new ArrayList<MgiChunkEntry>(chunks.size());
        var crc = new CRC32C();
        for (var chunk : chunks.entrySet()) {
            int length = chunk.getValue().remaining();
            crc.reset();
            crc.update(chunk.getValue().duplicate());
            entries.add(new MgiChunkEntry(chunk.getKey().id(), offset, length, 0, (int) crc.getValue()));
            offset = Math.addExact(offset, length);
        }
        var directory = new ByteArrayOutputStream();
        var writer = new MgiWriter();
        writer.writeHeader(directory, header);
        writer.writeChunkDirectory(directory, entries);
        var file = ByteBuffer.allocate(offset);
        file.put(directory.toByteArray());
        for (var chunk : chunks.values()) file.put(chunk.duplicate());
        return file.array();
    }

    public byte[] write(MgiFile file) throws IOException {
        if (file == null) {
            throw new NullPointerException("file");
        }
        MgiValidator.validate(file.header(), file.chunks(), plannedFileSize(file));

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeHeader(out, file.header());

        long written = MgiConstants.HEADER_SIZE_BYTES;
        long targetOffset = file.header().chunkDirectoryOffsetBytes();
        while (written < targetOffset) {
            out.write(0);
            written++;
        }

        writeChunkDirectory(out, file.chunks());
        return out.toByteArray();
    }

    public void writeHeader(OutputStream output, MgiHeader header) throws IOException {
        if (output == null) {
            throw new NullPointerException("output");
        }
        if (header == null) {
            throw new NullPointerException("header");
        }
        MgiIo.writeIntLe(output, header.magic());
        MgiIo.writeIntLe(output, header.version().major());
        MgiIo.writeIntLe(output, header.version().minor());
        MgiIo.writeIntLe(output, header.flags());
        MgiIo.writeIntLe(output, header.chunkCount());
        MgiIo.writeLongLe(output, header.chunkDirectoryOffsetBytes());
        MgiIo.writeIntLe(output, header.meshCount());
        MgiIo.writeIntLe(output, 0); // reserved
    }

    public void writeChunkDirectory(OutputStream output, List<MgiChunkEntry> chunks) throws IOException {
        if (output == null) {
            throw new NullPointerException("output");
        }
        if (chunks == null) {
            throw new NullPointerException("chunks");
        }
        for (MgiChunkEntry chunk : chunks) {
            MgiIo.writeIntLe(output, chunk.type());
            MgiIo.writeIntLe(output, chunk.flags());
            MgiIo.writeLongLe(output, chunk.offsetBytes());
            MgiIo.writeLongLe(output, chunk.lengthBytes());
            MgiIo.writeIntLe(output, chunk.crc32c());
            MgiIo.writeIntLe(output, 0); // reserved
        }
    }

    private static long plannedFileSize(MgiFile file) {
        long directoryBytes = (long) file.chunks().size() * MgiConstants.CHUNK_ENTRY_SIZE_BYTES;
        long max = Math.max(
            file.header().chunkDirectoryOffsetBytes() + directoryBytes,
            MgiConstants.HEADER_SIZE_BYTES
        );
        for (MgiChunkEntry chunk : file.chunks()) {
            max = Math.max(max, chunk.endExclusive());
        }
        return max;
    }
}
