package org.dynamisengine.meshforge.mgi;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32C;

/**
 * Minimal MGI reader skeleton (header + chunk directory only).
 */
public final class MgiReader {
    public MgiFile read(byte[] bytes) throws IOException {
        if (bytes == null) {
            throw new MgiValidationException("missing MGI input");
        }
        ByteArrayInputStream in = new ByteArrayInputStream(bytes);
        MgiHeader header = readHeader(in);

        List<MgiChunkEntry> chunks = readFileDirectory(in, header, bytes.length);
        MgiValidator.validate(header, chunks, bytes.length);
        if (header.version().compareTo(MgiVersion.V1_1) >= 0) {
            var crc = new CRC32C();
            for (var chunk : chunks) {
                crc.reset();
                crc.update(bytes, (int) chunk.offsetBytes(), (int) chunk.lengthBytes());
                if ((int) crc.getValue() != chunk.crc32c()) {
                    throw new MgiValidationException("CRC32C mismatch for chunk " + chunk.type());
                }
            }
        }
        return new MgiFile(header, chunks);
    }

    List<MgiChunkEntry> readFileDirectory(InputStream in, MgiHeader header, int fileSize) throws IOException {
        long currentOffset = MgiConstants.HEADER_SIZE_BYTES;
        long targetOffset = header.chunkDirectoryOffsetBytes();
        MgiSizes.directory(header.chunkCount(), fileSize - targetOffset);
        if (targetOffset > currentOffset) {
            MgiIo.skipFully(in, targetOffset - currentOffset);
        }

        return readChunkDirectory(in, header.chunkCount());
    }

    public MgiHeader readHeader(InputStream input) throws IOException {
        if (input == null) {
            throw new NullPointerException("input");
        }
        int magic = MgiIo.readIntLe(input);
        int major = MgiIo.readIntLe(input);
        int minor = MgiIo.readIntLe(input);
        int flags = MgiIo.readIntLe(input);
        int chunkCount = MgiIo.readIntLe(input);
        long chunkDirectoryOffsetBytes = MgiIo.readLongLe(input);
        int meshCount = MgiIo.readIntLe(input);
        MgiIo.readIntLe(input); // reserved

        try {
            return new MgiHeader(magic, new MgiVersion(major, minor), flags, chunkCount, chunkDirectoryOffsetBytes,
                meshCount);
        } catch (IllegalArgumentException ex) {
            throw new MgiValidationException("Invalid MGI header: " + ex.getMessage(), ex);
        }
    }

    public List<MgiChunkEntry> readChunkDirectory(InputStream input, int chunkCount) throws IOException {
        if (input == null) {
            throw new NullPointerException("input");
        }
        if (chunkCount < 0) {
            throw new MgiValidationException("chunkCount must be >= 0");
        }

        ArrayList<MgiChunkEntry> entries = new ArrayList<>();
        for (int i = 0; i < chunkCount; i++) {
            int type = MgiIo.readIntLe(input);
            int flags = MgiIo.readIntLe(input);
            long offset = MgiIo.readLongLe(input);
            long length = MgiIo.readLongLe(input);
            int checksum = MgiIo.readIntLe(input);
            MgiIo.readIntLe(input); // reserved
            if (offset < 0 || length < 0) throw new MgiValidationException("negative chunk offset or length");
            entries.add(new MgiChunkEntry(type, offset, length, flags, checksum));
        }
        return List.copyOf(entries);
    }
}
