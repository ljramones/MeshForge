package org.dynamisengine.meshforge.runtime.cache;

import com.sun.management.ThreadMXBean;
import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.runtime.MeshForgeGpuBridge;
import org.dynamisengine.meshforge.runtime.RuntimeGeometryPayload;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RuntimeGeometryCacheIOTest {
    @Test
    void checksVertexIndexAndSubmeshRangesInLegacyPayload(@TempDir Path dir) throws Exception {
        byte[] original = Files.readAllBytes(Path.of(getClass().getResource("/compatibility/cube-v2.mfgc").toURI()));
        var fields = ByteBuffer.wrap(original);
        int vertexLength = 42 + 16 * fields.getInt(38);
        int indexLength = vertexLength + 4 + fields.getInt(vertexLength);
        int indexData = indexLength + 4;
        int firstSubmesh = indexData + fields.getInt(indexLength) + 4;
        Path cache = dir.resolve("legacy.mfgc");
        byte[] badVertices = original.clone();
        ByteBuffer.wrap(badVertices).putInt(22, fields.getInt(22) + 1);
        Files.write(cache, badVertices);
        assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(cache));
        byte[] badIndex = original.clone();
        ByteBuffer.wrap(badIndex).order(ByteOrder.LITTLE_ENDIAN).putShort(indexData, (short) 99);
        Files.write(cache, badIndex);
        assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(cache));
        byte[] badRange = original.clone();
        ByteBuffer.wrap(badRange).putInt(firstSubmesh, fields.getInt(26) + 1);
        Files.write(cache, badRange);
        assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(cache));
    }

    @Test
    void readsReleasedV2AndWritesV4(@TempDir Path dir) throws Exception {
        Path old = Path.of(getClass().getResource("/compatibility/cube-v2.mfgc").toURI());
        var payload = RuntimeGeometryCacheIO.read(old);
        assertEquals(36, payload.indexCount());
        Path current = dir.resolve("current.mfgc");
        RuntimeGeometryCacheIO.write(current, payload);
        assertEquals(4, ByteBuffer.wrap(Files.readAllBytes(current)).getInt(4));
    }

    @Test
    void rewritesOddLengthV3IndicesWithV4Padding(@TempDir Path dir) throws Exception {
        // Written by c11c730 using the golden OBJ and the public standalone writer.
        var old = Path.of(getClass().getResource("/compatibility/triangle-v3.mfgc").toURI());
        var legacy = RuntimeGeometryCacheIO.read(old);
        assertEquals(3, legacy.indexCount());
        assertEquals(6, legacy.indexBytes().remaining());
        var path = dir.resolve("triangle.mfgc");
        RuntimeGeometryCacheIO.write(path, legacy);
        var upgraded = RuntimeGeometryCacheIO.read(path);
        assertEquals(legacy.vertexBytes(), upgraded.vertexBytes());
        assertEquals(legacy.submeshes(), upgraded.submeshes());
        assertEquals(8, upgraded.indexBytes().remaining());
        assertEquals(legacy.indexBytes(), upgraded.indexBytes().slice(0, 6));
        assertEquals(0, upgraded.indexBytes().getShort(6));
    }

    @Test
    void rejectsSubmeshCountBeyondPayload(@TempDir Path dir) throws Exception {
        var payload = MeshForgeGpuBridge.payloadFromPackedMesh(MeshPacker.pack(Meshes.cube(1), Packers.realtime()));
        Path path = dir.resolve("cube.mfgc");
        RuntimeGeometryCacheIO.write(path, payload);
        // The v2 prefix is shared with v3 and v4. Locate the submesh table by walking its lengths.
        try (RandomAccessFile file = new RandomAccessFile(path.toFile(), "rw")) {
            file.seek(38); // unkeyed header, vertex/index counts, index type and stride
            int entries = file.readInt();
            file.seek(file.getFilePointer() + 16L * entries);
            int vertices = file.readInt();
            file.seek(file.getFilePointer() + vertices);
            int indices = file.readInt();
            file.seek(file.getFilePointer() + indices);
            file.writeInt(-1);
        }
        assertTimeoutPreemptively(Duration.ofSeconds(3),
            () -> assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(path)));
        byte[] table = new byte[9];
        var input = new java.io.DataInputStream(new java.io.ByteArrayInputStream(table));
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
            boolean measure = bean != null && bean.isThreadAllocatedMemoryEnabled();
            long before = measure ? bean.getCurrentThreadAllocatedBytes() : 0;
            assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.readSubmeshes(input, 0x7FFFFFF0, 2, 3));
            if (measure) {
                long allocated = bean.getCurrentThreadAllocatedBytes() - before;
                assertTrue(allocated < (1L << 20) + table.length, "allocated " + allocated);
                System.out.println("Cache submesh count rejection allocated " + allocated + " bytes");
            }
        });
    }

    @Test
    void cacheIsReadableByOtherUsers(@TempDir Path dir) throws Exception {
        Assumptions.assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Path path = dir.resolve("mesh.mfgc");
        var payload = MeshForgeGpuBridge.payloadFromPackedMesh(MeshPacker.pack(Meshes.cube(1), Packers.realtime()));
        RuntimeGeometryCacheIO.write(path, payload);
        var permissions = Files.getPosixFilePermissions(path);
        Path control = Files.createFile(dir.resolve("permissions-control"),
            PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-r--r--")));
        assertEquals(Files.getPosixFilePermissions(control), permissions);
    }

    @Test
    void roundTripsPayload() throws Exception {
        MeshData mesh = Meshes.cube(1.0f);
        PackedMesh packed = MeshPacker.pack(mesh, Packers.realtime());
        RuntimeGeometryPayload payload = MeshForgeGpuBridge.payloadFromPackedMesh(packed);

        Path tmp = Files.createTempFile("meshforge-runtime-geo-", ".mfgc");
        RuntimeGeometryCacheIO.write(tmp, payload);
        RuntimeGeometryPayload loaded = RuntimeGeometryCacheIO.read(tmp);

        assertEquals(payload.vertexCount(), loaded.vertexCount());
        assertEquals(payload.indexCount(), loaded.indexCount());
        assertEquals(payload.layout().strideBytes(), loaded.layout().strideBytes());
        assertEquals(payload.submeshes().size(), loaded.submeshes().size());
        assertNotNull(loaded.vertexBytes());
    }

    @Test
    void preservesIntegerMaterialSlotsAndByteOrderOnCacheHits(@TempDir Path dir) throws Exception {
        MeshData mesh = Meshes.cube(1);
        mesh.setSubmeshes(List.of(new Submesh(0, 18, 1), new Submesh(18, 18, 0)));
        var payload = MeshForgeGpuBridge.payloadFromPackedMesh(MeshPacker.pack(mesh, Packers.realtime()));
        Path path = dir.resolve("slots.mfgc");
        RuntimeGeometryCacheIO.write(path, payload);
        var cached = RuntimeGeometryCacheIO.read(path);
        assertEquals(payload.submeshes(), cached.submeshes());
        assertEquals(ByteOrder.LITTLE_ENDIAN, cached.vertexBytes().order());
        assertEquals(ByteOrder.LITTLE_ENDIAN, cached.indexBytes().order());
    }

    @Test
    void rejectsUnsupportedVersion() throws Exception {
        MeshData mesh = Meshes.cube(1.0f);
        PackedMesh packed = MeshPacker.pack(mesh, Packers.realtime());
        RuntimeGeometryPayload payload = MeshForgeGpuBridge.payloadFromPackedMesh(packed);
        Path tmp = Files.createTempFile("meshforge-runtime-geo-version-", ".mfgc");
        RuntimeGeometryCacheIO.write(tmp, payload);

        try (RandomAccessFile raf = new RandomAccessFile(tmp.toFile(), "rw")) {
            raf.seek(4); // version field
            raf.writeInt(999);
        }

        assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(tmp));
    }

    @Test
    void rejectsUnsupportedFlags() throws Exception {
        MeshData mesh = Meshes.cube(1.0f);
        PackedMesh packed = MeshPacker.pack(mesh, Packers.realtime());
        RuntimeGeometryPayload payload = MeshForgeGpuBridge.payloadFromPackedMesh(packed);
        Path tmp = Files.createTempFile("meshforge-runtime-geo-flags-", ".mfgc");
        RuntimeGeometryCacheIO.write(tmp, payload);

        try (RandomAccessFile raf = new RandomAccessFile(tmp.toFile(), "rw")) {
            raf.seek(9); // flags field (magic[4] + version[4] + endian[1])
            raf.writeInt(0x40);
        }

        assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(tmp));
    }

    @Test
    void rejectsLayoutHashMismatch() throws Exception {
        MeshData mesh = Meshes.cube(1.0f);
        PackedMesh packed = MeshPacker.pack(mesh, Packers.realtime());
        RuntimeGeometryPayload payload = MeshForgeGpuBridge.payloadFromPackedMesh(packed);
        Path tmp = Files.createTempFile("meshforge-runtime-geo-lhash-", ".mfgc");
        RuntimeGeometryCacheIO.write(tmp, payload);

        try (RandomAccessFile raf = new RandomAccessFile(tmp.toFile(), "rw")) {
            raf.seek(13); // layoutHash starts after magic/version/endian/flags
            raf.writeLong(0xDEADBEEFL);
        }

        assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(tmp));
    }

    @Test
    void rejectsTruncatedPayload() throws Exception {
        MeshData mesh = Meshes.cube(1.0f);
        PackedMesh packed = MeshPacker.pack(mesh, Packers.realtime());
        RuntimeGeometryPayload payload = MeshForgeGpuBridge.payloadFromPackedMesh(packed);
        Path tmp = Files.createTempFile("meshforge-runtime-geo-trunc-", ".mfgc");
        RuntimeGeometryCacheIO.write(tmp, payload);

        byte[] bytes = Files.readAllBytes(tmp);
        byte[] truncated = new byte[Math.max(1, bytes.length / 2)];
        System.arraycopy(bytes, 0, truncated, 0, truncated.length);
        Files.write(tmp, truncated);

        assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(tmp));
    }
}
