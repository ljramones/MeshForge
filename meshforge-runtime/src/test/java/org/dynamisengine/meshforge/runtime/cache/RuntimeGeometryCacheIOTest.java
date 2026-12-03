package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.runtime.MeshForgeGpuBridge;
import org.dynamisengine.meshforge.runtime.RuntimeGeometryPayload;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

final class RuntimeGeometryCacheIOTest {
    @Test
    void readsReleasedV2AndWritesV3(@TempDir Path dir) throws Exception {
        Path old = Path.of(getClass().getResource("/compatibility/cube-v2.mfgc").toURI());
        var payload = RuntimeGeometryCacheIO.read(old);
        assertEquals(36, payload.indexCount());
        Path current = dir.resolve("current.mfgc");
        RuntimeGeometryCacheIO.write(current, payload);
        assertEquals(3, java.nio.ByteBuffer.wrap(Files.readAllBytes(current)).getInt(4));
    }

    @Test
    void rejectsSubmeshCountBeyondPayload(@TempDir Path dir) throws Exception {
        var payload = MeshForgeGpuBridge.payloadFromPackedMesh(MeshPacker.pack(Meshes.cube(1), Packers.realtime()));
        Path path = dir.resolve("cube.mfgc");
        RuntimeGeometryCacheIO.write(path, payload);
        // The v2 prefix is shared with v3. Locate the submesh table by walking its lengths.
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
        org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(java.time.Duration.ofSeconds(3),
            () -> assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.read(path)));
    }

    @Test
    void cacheIsReadableByOtherUsers(@TempDir Path dir) throws Exception {
        org.junit.jupiter.api.Assumptions.assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        Path path = dir.resolve("mesh.mfgc");
        var payload = MeshForgeGpuBridge.payloadFromPackedMesh(MeshPacker.pack(Meshes.cube(1), Packers.realtime()));
        RuntimeGeometryCacheIO.write(path, payload);
        var permissions = Files.getPosixFilePermissions(path);
        org.junit.jupiter.api.Assertions.assertTrue(permissions.contains(java.nio.file.attribute.PosixFilePermission.OTHERS_READ));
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
