package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.runtime.RuntimeGeometryPayload;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.layout.VertexLayout;
import org.dynamisengine.meshforge.pack.spec.PackSpec;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Binary cache reader/writer for runtime geometry payloads.
 */
public final class RuntimeGeometryCacheIO {
    private static final int MAGIC = 0x4D464743; // MFGC
    private static final int VERSION = 2;
    private static final byte ENDIAN_LITTLE = 1;
    private static final int SUPPORTED_FLAGS = 0x3;
    private static final int FLAG_INDEXED = 1 << 0;
    private static final int FLAG_HAS_MATERIAL_IDS = 1 << 1;

    private RuntimeGeometryCacheIO() {
    }

    public static void write(Path path, RuntimeGeometryPayload payload) throws IOException {
        write(path, payload, null);
    }

    static void write(Path path, RuntimeGeometryPayload payload, Long packSpecHash) throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        if (payload == null) {
            throw new NullPointerException("payload");
        }
        Path directory = path.toAbsolutePath().getParent();
        Files.createDirectories(directory);
        Path pending = Files.createTempFile(directory, ".mfgc-", ".tmp");
        try {
            try (DataOutputStream out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(pending)))) {
                writePayload(out, payload, packSpecHash);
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

    private static void writePayload(DataOutputStream out, RuntimeGeometryPayload payload, Long packSpecHash)
        throws IOException {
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

        byte[] vertexBytes = toArray(payload.vertexBytes());
        out.writeInt(vertexBytes.length);
        out.write(vertexBytes);

        byte[] indexBytes = payload.indexBytes() == null ? new byte[0] : toArray(payload.indexBytes());
        out.writeInt(indexBytes.length);
        out.write(indexBytes);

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

    public static RuntimeGeometryPayload read(Path path) throws IOException {
        return read(path, null);
    }

    static RuntimeGeometryPayload read(Path path, Long expectedSpecHash) throws IOException {
        if (path == null) {
            throw new NullPointerException("path");
        }
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            int magic = in.readInt();
            if (magic != MAGIC) {
                throw new IOException("Invalid cache magic");
            }
            int version = in.readInt();
            if (version != 1 && version != VERSION) {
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
            LinkedHashMap<AttributeKey, VertexLayout.Entry> entries = new LinkedHashMap<>(entryCount);
            for (int i = 0; i < entryCount; i++) {
                AttributeSemantic semantic = AttributeSemantic.values()[in.readInt()];
                int setIndex = in.readInt();
                VertexFormat format = VertexFormat.values()[in.readInt()];
                int offset = in.readInt();
                AttributeKey key = new AttributeKey(semantic, setIndex);
                entries.put(key, new VertexLayout.Entry(key, format, offset));
            }

            int vertexByteCount = in.readInt();
            byte[] vertexBytes = in.readNBytes(vertexByteCount);
            if (vertexBytes.length != vertexByteCount) {
                throw new IOException("Unexpected EOF in vertex payload");
            }

            int indexByteCount = in.readInt();
            byte[] indexBytesRaw = in.readNBytes(indexByteCount);
            if (indexBytesRaw.length != indexByteCount) {
                throw new IOException("Unexpected EOF in index payload");
            }

            int submeshCount = in.readInt();
            List<PackedMesh.SubmeshRange> submeshes = new ArrayList<>(submeshCount);
            for (int i = 0; i < submeshCount; i++) {
                int first = in.readInt();
                int count = in.readInt();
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

            PackedMesh.IndexType indexType =
                indexTypeOrdinal < 0 ? null : PackedMesh.IndexType.values()[indexTypeOrdinal];
            ByteBuffer vertexBuffer = ByteBuffer.wrap(vertexBytes).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
            ByteBuffer indexBuffer = indexBytesRaw.length == 0
                ? null
                : ByteBuffer.wrap(indexBytesRaw).asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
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

            return new RuntimeGeometryPayload(
                layout,
                vertexCount,
                vertexBuffer,
                indexType,
                indexCount,
                indexBuffer,
                submeshes
            );
        }
    }

    private static byte[] toArray(ByteBuffer buffer) {
        ByteBuffer copy = buffer.asReadOnlyBuffer();
        copy.position(0);
        byte[] bytes = new byte[copy.remaining()];
        copy.get(bytes);
        return bytes;
    }

    private static int computeFlags(RuntimeGeometryPayload payload) {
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
