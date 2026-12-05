package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32C;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/**
 * Binary cache reader/writer for runtime geometry payloads.
 */
public final class RuntimeGeometryCacheIO {
    private static final int MAGIC = 0x4D464743; // MFGC
    private static final int VERSION = 5;
    private static final byte ENDIAN_LITTLE = 1;
    private static final int SUPPORTED_FLAGS = 0x3;
    private static final int FLAG_INDEXED = 1 << 0;
    private static final int FLAG_HAS_MATERIAL_IDS = 1 << 1;

    // Fixed footer before the CRC32C: source size, mtime seconds/nanos, bake version and pipeline hash.
    private static final int KEY_BYTES = 32;
    record BakeKey(RuntimeGeometryCachePolicy.SourceStamp source, int bakeVersion, long pipelineHash) {}

    static long pipelineHash(String registry, String pipeline) {
        long hash = 1469598103934665603L;
        hash = fnvMix(hash, registry.length());
        for (char value : registry.toCharArray()) hash = fnvMix(hash, value);
        for (char value : pipeline.toCharArray()) hash = fnvMix(hash, value);
        return hash;
    }

    private RuntimeGeometryCacheIO() {
    }

    public static void write(Path path, PackedMeshView payload) throws IOException {
        write(path, payload, null, null, java.util.Map.of());
    }

    static void write(Path path, PackedMeshView payload, Long packSpecHash, BakeKey key,
                      java.util.Map<String, RuntimeGeometryCachePolicy.SourceStamp> dependencies) throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        if (payload.hasMeshlets()) throw new IOException("The legacy .mfgc sidecar cannot store meshlets");
        Path directory = path.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path pending = Files.getFileStore(directory).supportsFileAttributeView("posix")
            ? Files.createTempFile(directory, ".mfgc-", ".tmp", PosixFilePermissions
                .asFileAttribute(PosixFilePermissions.fromString("rw-r--r--")))
            : Files.createTempFile(directory, ".mfgc-", ".tmp");
        try {
            try (var channel = FileChannel.open(pending, StandardOpenOption.WRITE);
                 var buffer = new BufferedOutputStream(Channels.newOutputStream(channel))) {
                var crc = new CRC32C();
                var out = new DataOutputStream(new CheckedOutputStream(buffer, crc));
                writePayload(out, payload, packSpecHash);
                var table = new DataOutputStream(out);
                writeDependencies(table, dependencies);
                out.writeInt(table.size());
                out.writeLong(key == null ? -1 : key.source().size());
                out.writeLong(key == null ? 0 : key.source().seconds());
                out.writeInt(key == null ? 0 : key.source().nanos());
                out.writeInt(key == null ? 0 : key.bakeVersion());
                out.writeLong(key == null ? 0 : key.pipelineHash());
                out.writeInt((int) crc.getValue());
                out.flush();
                channel.force(true);
            }
            try {
                Files.move(pending, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(pending, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(pending);
        }
    }

    private static void writePayload(DataOutputStream out, PackedMeshView payload, Long packSpecHash) throws IOException {
        int flags = computeFlags(payload);
        long layoutHash = computeLayoutHash(payload.layout());

        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeByte(ENDIAN_LITTLE);
        out.writeInt(flags);
        out.writeLong(layoutHash);
        out.writeBoolean(packSpecHash != null);
        if (packSpecHash != null) {
            out.writeLong(packSpecHash);
        }
        out.writeInt(payload.vertexCount());
        out.writeInt(payload.indexCount());
        out.writeInt(payload.indexType() == null ? -1 : payload.indexType().ordinal());
        out.writeInt(payload.layout().strideBytes());

        out.writeInt(payload.layout().entries().size());
        for (VertexLayout.Entry entry : payload.layout().entries().values()) {
            out.writeInt(entry.key().semantic().ordinal());
            out.writeInt(entry.key().setIndex());
            out.writeInt(entry.format().ordinal());
            out.writeInt(entry.offsetBytes());
        }

        byte[] vertexBytes = toArray(payload.vertexBuffer());
        out.writeInt(vertexBytes.length);
        out.write(vertexBytes);

        byte[] indexBytes = payload.indexBytes() == null ? new byte[0] : toArray(payload.indexBytes());
        int indexPadding = (-indexBytes.length) & 3;
        out.writeInt(Math.addExact(indexBytes.length, indexPadding));
        out.write(indexBytes);
        for (int i = 0; i < indexPadding; i++) out.writeByte(0);

        out.writeInt(payload.submeshes().size());
        for (PackedMesh.SubmeshRange submesh : payload.submeshes()) {
            out.writeInt(submesh.firstIndex());
            out.writeInt(submesh.indexCount());
            if (submesh.materialId() == null) {
                out.writeByte(0);
            } else if (submesh.materialId() instanceof Integer slot) {
                out.writeByte(2);
                out.writeInt(slot);
            } else {
                out.writeByte(1);
                out.writeUTF(String.valueOf(submesh.materialId()));
            }
        }
    }

    public static PackedMesh read(Path path) throws IOException {
        return read(path, null, null, null);
    }

    static boolean matchesSource(Path path, Path source, RuntimeGeometryCachePolicy.SourceStamp expected) throws IOException {
        try (var channel = FileChannel.open(path)) {
            var in = new DataInputStream(Channels.newInputStream(channel));
            if (in.readInt() != MAGIC || in.readInt() != VERSION || channel.size() < KEY_BYTES + 4) return false;
            long lengthOffset = channel.size() - KEY_BYTES - 8;
            if (lengthOffset < 4) return false;
            channel.position(lengthOffset);
            int length = in.readInt();
            if (length < 4 || length > lengthOffset) return false;
            channel.position(lengthOffset - length);
            checkDependencies(in, source);
            if (channel.position() != lengthOffset) return false;
            channel.position(channel.size() - KEY_BYTES - 4);
            BakeKey key = readKey(in);
            return key.source().equals(expected) && key.bakeVersion() == RuntimeGeometryLoader.BAKE_VERSION;
        }
    }

    private static void writeDependencies(DataOutputStream out, java.util.Map<String, RuntimeGeometryCachePolicy.SourceStamp> dependencies) throws IOException {
        out.writeInt(dependencies.size());
        for (var entry : dependencies.entrySet()) {
            out.writeUTF(entry.getKey());
            out.writeLong(entry.getValue().size());
            out.writeLong(entry.getValue().seconds());
            out.writeInt(entry.getValue().nanos());
        }
    }

    private static void checkDependencies(DataInputStream in, Path source) throws IOException {
        int count = in.readInt();
        if (count < 0 || count > in.available() / 22) throw new IOException("Invalid dependency count");
        for (int i = 0; i < count; i++) {
            String uri = in.readUTF();
            var stamp = new RuntimeGeometryCachePolicy.SourceStamp(in.readLong(), in.readLong(), in.readInt());
            if (source != null && !stamp.matchesBuffer(source, uri)) throw new IOException("Stale external buffer " + uri);
        }
    }

    private static BakeKey readKey(DataInput in) throws IOException {
        var source = new RuntimeGeometryCachePolicy.SourceStamp(in.readLong(), in.readLong(), in.readInt());
        return new BakeKey(source, in.readInt(), in.readLong());
    }

    static PackedMesh read(Path path, Long expectedSpecHash, BakeKey expectedKey, Path source) throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        try (var channel = FileChannel.open(path)) {
            if (expectedKey != null) {
                if (channel.size() < KEY_BYTES + 4) throw new IOException("Missing bake key");
                channel.position(channel.size() - KEY_BYTES - 4);
                var footer = new DataInputStream(Channels.newInputStream(channel));
                if (!expectedKey.equals(readKey(footer))) throw new IOException("Stale geometry cache");
                channel.position(0);
            }
            var crc = new CRC32C();
            var buffer = new BufferedInputStream(Channels.newInputStream(channel));
            var in = new DataInputStream(new CheckedInputStream(buffer, crc));
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("Invalid cache magic");
            }
            int version = in.readInt();
            if (version < 1 || version > VERSION || (expectedKey != null && version != VERSION)) {
                throw new IOException("Unsupported cache version: " + version);
            }
            int endianness = in.readUnsignedByte();
            if (endianness != ENDIAN_LITTLE) {
                throw new IOException("Unsupported cache endianness flag: " + endianness);
            }
            int flags = in.readInt();
            if ((flags & ~SUPPORTED_FLAGS) != 0) {
                throw new IOException("Unsupported cache flags: 0x" + Integer.toHexString(flags));
            }
            long layoutHash = in.readLong();
            Long storedSpecHash = version >= 2 && in.readBoolean() ? in.readLong() : null;
            if (expectedSpecHash != null && !expectedSpecHash.equals(storedSpecHash)) {
                throw new IOException("Cache was built with a different or unknown PackSpec");
            }

            int vertexCount = in.readInt();
            int indexCount = in.readInt();
            int indexTypeOrdinal = in.readInt();
            int stride = in.readInt();

            int entryCount = in.readInt();
            if (vertexCount < 0 || indexCount < 0 || stride <= 0 || entryCount < 1 || entryCount > in.available() / 16
                || indexTypeOrdinal < -1 || indexTypeOrdinal >= PackedMesh.IndexType.values().length) {
                throw new IOException("Invalid cache counts or index type");
            }
            LinkedHashMap<AttributeKey, VertexLayout.Entry> entries = new LinkedHashMap<>();
            for (int i = 0; i < entryCount; i++) {
                AttributeSemantic semantic = AttributeSemantic.values()[in.readInt()];
                int setIndex = in.readInt();
                VertexFormat format = VertexFormat.values()[in.readInt()];
                int offset = in.readInt();
                AttributeKey key = new AttributeKey(semantic, setIndex);
                if (setIndex < 0 || offset < 0 || (long) offset + format.bytesPerVertex() > stride
                    || entries.put(key, new VertexLayout.Entry(key, format, offset)) != null) {
                    throw new IOException("Invalid cache layout entry");
                }
            }

            int vertexByteCount = in.readInt();
            if (vertexByteCount != (long) vertexCount * stride || vertexByteCount > in.available()) {
                throw new IOException("Invalid cache vertex payload length");
            }
            byte[] vertexBytes = in.readNBytes(vertexByteCount);
            if (vertexBytes.length != vertexByteCount) {
                throw new IOException("Unexpected EOF in vertex payload");
            }

            int indexByteCount = in.readInt();
            int indexWidth = indexTypeOrdinal < 0 ? 0 : indexTypeOrdinal == PackedMesh.IndexType.UINT16.ordinal() ? 2 : 4;
            long required = (long) indexCount * indexWidth;
            if (version >= 4) required = (required + 3) & ~3L;
            if ((indexWidth == 0 && indexCount != 0) || indexByteCount != required
                || indexByteCount > in.available()) {
                throw new IOException("Invalid cache index payload length");
            }
            byte[] indexBytesRaw = in.readNBytes(indexByteCount);
            if (indexBytesRaw.length != indexByteCount) {
                throw new IOException("Unexpected EOF in index payload");
            }

            int submeshCount = in.readInt();
            var submeshes = readSubmeshes(in, submeshCount, version, indexWidth == 0 ? vertexCount : indexCount);

            PackedMesh.IndexType indexType =
                indexTypeOrdinal < 0 ? null : PackedMesh.IndexType.values()[indexTypeOrdinal];
            ByteBuffer vertexBuffer = ByteBuffer.wrap(vertexBytes).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer indexBuffer = indexType == null
                ? null
                : ByteBuffer.wrap(indexBytesRaw).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
            for (int i = 0; i < indexCount; i++) {
                long index = indexWidth == 2 ? Short.toUnsignedInt(indexBuffer.getShort(i * 2))
                    : Integer.toUnsignedLong(indexBuffer.getInt(i * 4));
                if (index >= vertexCount) throw new IOException("Cache index exceeds vertex count");
            }
            if (version >= 5) {
                int before = in.available();
                checkDependencies(in, source);
                int length = before - in.available();
                if (in.readInt() != length) throw new IOException("Invalid dependency table length");
            }
            if (version >= 3) {
                var actualKey = readKey(in);
                if (expectedKey != null && !expectedKey.equals(actualKey)) throw new IOException("Stale bake key");
                int checksum = (int) crc.getValue();
                if (in.readInt() != checksum) throw new IOException("Cache CRC32C mismatch");
            }
            if (in.read() != -1) throw new IOException("Trailing cache data");
            VertexLayout layout = new VertexLayout(stride, entries);
            long computedLayoutHash = computeLayoutHash(layout);
            if (layoutHash != computedLayoutHash) {
                throw new IOException("Cache layout hash mismatch");
            }
            int computedFlags = 0;
            if (indexType != null && indexCount > 0) {
                computedFlags |= FLAG_INDEXED;
            }
            if (hasMaterialIds(submeshes)) {
                computedFlags |= FLAG_HAS_MATERIAL_IDS;
            }
            if ((flags & SUPPORTED_FLAGS) != computedFlags) {
                throw new IOException("Cache flags do not match payload");
            }

            var indexView = indexType == null ? null : PackedMesh.IndexBufferView.takeOwnership(indexType, indexBuffer, indexCount);
            return PackedMesh.takeOwnership(layout, vertexBuffer, indexView, submeshes, null, null, 0);
        } catch (IllegalArgumentException | IndexOutOfBoundsException ex) {
            throw new IOException("Invalid geometry cache field", ex);
        }
    }

    static List<PackedMesh.SubmeshRange> readSubmeshes(DataInputStream in, int submeshCount, int version, int limit)
        throws IOException {
        long available = in.available() - (version >= 3 ? KEY_BYTES + 4 : 0);
        if (submeshCount < 0 || (long) submeshCount * 9 > available) throw new IOException("Invalid cache submesh count");
        List<PackedMesh.SubmeshRange> submeshes = new ArrayList<>();
        for (int i = 0; i < submeshCount; i++) {
            int first = in.readInt();
            int count = in.readInt();
            if (first < 0 || count < 0 || (long) first + count > limit) {
                throw new IOException("Invalid cache submesh range");
            }
            Object material = switch (in.readUnsignedByte()) {
                case 0 -> null;
                case 1 -> in.readUTF();
                case 2 -> {
                    if (version == 1) {
                        throw new IOException("Invalid legacy material binding");
                    }
                    yield in.readInt();
                }
                default -> throw new IOException("Invalid material binding");
            };
            submeshes.add(new PackedMesh.SubmeshRange(first, count, material));
        }
        return submeshes;
    }

    private static byte[] toArray(ByteBuffer buffer) {
        ByteBuffer copy = buffer.asReadOnlyBuffer();
        copy.position(0);
        byte[] bytes = new byte[copy.remaining()];
        copy.get(bytes);
        return bytes;
    }

    private static int computeFlags(PackedMeshView payload) {
        int flags = 0;
        if (payload.indexType() != null && payload.indexCount() > 0 && payload.indexBytes() != null) {
            flags |= FLAG_INDEXED;
        }
        if (hasMaterialIds(payload.submeshes())) {
            flags |= FLAG_HAS_MATERIAL_IDS;
        }
        return flags;
    }

    private static boolean hasMaterialIds(List<PackedMesh.SubmeshRange> submeshes) {
        for (PackedMesh.SubmeshRange submesh : submeshes) {
            if (submesh.materialId() != null) {
                return true;
            }
        }
        return false;
    }

    // Stable across JVMs and independent of the order of PackSpec.Builder.target calls.
    static long packSpecHash(PackSpec spec) {
        long hash = 1469598103934665603L;
        hash = fnvMix(hash, spec.layoutMode().ordinal());
        hash = fnvMix(hash, spec.alignmentBytes());
        hash = fnvMix(hash, spec.indexPolicy().ordinal());
        hash = fnvMix(hash, spec.normalPacking().ordinal());
        hash = fnvMix(hash, spec.dropUnknownAttributes() ? 1 : 0);
        hash = fnvMix(hash, spec.computeBoundsIfMissing() ? 1 : 0);
        hash = fnvMix(hash, spec.failIfMissingNormals() ? 1 : 0);
        hash = fnvMix(hash, spec.failIfMissingTangents() ? 1 : 0);
        hash = fnvMix(hash, spec.meshletsEnabled() ? 1 : 0);
        hash = fnvMix(hash, spec.maxMeshletVertices());
        hash = fnvMix(hash, spec.maxMeshletTriangles());
        var byKey = Comparator.comparing(AttributeKey::semantic).thenComparingInt(AttributeKey::setIndex);
        for (var entry : spec.targetFormats().entrySet().stream().sorted(Map.Entry.comparingByKey(byKey)).toList()) {
            hash = fnvMix(hash, entry.getKey().semantic().ordinal());
            hash = fnvMix(hash, entry.getKey().setIndex());
            hash = fnvMix(hash, entry.getValue().ordinal());
        }
        return hash;
    }

    private static long computeLayoutHash(VertexLayout layout) {
        long hash = 1469598103934665603L; // FNV-1a 64-bit offset basis
        hash = fnvMix(hash, layout.strideBytes());
        for (VertexLayout.Entry entry : layout.entries().values()) {
            hash = fnvMix(hash, entry.key().semantic().ordinal());
            hash = fnvMix(hash, entry.key().setIndex());
            hash = fnvMix(hash, entry.format().ordinal());
            hash = fnvMix(hash, entry.offsetBytes());
        }
        return hash;
    }

    private static long fnvMix(long hash, int value) {
        long v = value & 0xffffffffL;
        hash ^= v;
        hash *= 1099511628211L;
        return hash;
    }
}
