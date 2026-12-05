package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.mgi.MgiValidationException;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RuntimeGeometryLoaderTest {

    @Test
    void triangleWithoutIndicesHasDrawablePayload(@TempDir Path dir) throws Exception {
        var fixture = Path.of("../fixtures/khronos/TriangleWithoutIndices");
        var file = Files.copy(fixture.resolve("TriangleWithoutIndices.gltf"), dir.resolve("triangle.gltf"));
        Files.copy(fixture.resolve("TriangleWithoutIndices.bin"), dir.resolve("TriangleWithoutIndices.bin"));
        var payload = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime()).load(file).payload();
        assertEquals(3, payload.indexCount());
        org.junit.jupiter.api.Assertions.assertNotNull(payload.indexBytes());
        assertEquals(1, payload.submeshes().size());
        assertEquals(3, payload.submeshes().getFirst().indexCount());
    }

    @Test
    void externalBufferEditInvalidatesSidecar(@TempDir Path dir) throws Exception {
        Path fixture = Path.of("../fixtures/khronos/Box");
        Path file = Files.copy(fixture.resolve("Box.gltf"), dir.resolve("Box.gltf"));
        Path bin = Files.copy(fixture.resolve("Box0.bin"), dir.resolve("Box0.bin"));
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        var baked = loader.load(file);
        assertEquals(RuntimeGeometryLoader.Source.CACHE, loader.load(file).source());
        var data = Files.readAllBytes(bin);
        // Accessor 2 starts 288 bytes into bufferView 1 (the view begins at byte zero).
        var bytes = java.nio.ByteBuffer.wrap(data).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int positionOffset = 288;
        bytes.putFloat(positionOffset, bytes.getFloat(positionOffset) + 0.125f);
        var stamp = Files.getLastModifiedTime(bin);
        Files.write(bin, data);
        Files.setLastModifiedTime(bin, java.nio.file.attribute.FileTime.from(stamp.toInstant().minusSeconds(5)));
        assertTrue(RuntimeGeometryCachePolicy.shouldRebuild(file, RuntimeGeometryCachePolicy.sidecarPathFor(file), false));
        var next = loader.load(file);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, next.source());
        org.junit.jupiter.api.Assertions.assertNotEquals(baked.payload().vertexBuffer(), next.payload().vertexBuffer());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, loader.load(file).source());
        org.junit.jupiter.api.Assertions.assertFalse(RuntimeGeometryCachePolicy.shouldRebuild(file, RuntimeGeometryCachePolicy.sidecarPathFor(file), false));
        Files.delete(bin);
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class, () -> loader.load(file));
    }

    @Test
    void equivalentCustomRegistriesReusePersistedBake(@TempDir Path dir) throws Exception {
        var file = writeMinimalObj(dir.resolve("asset.obj"));
        var first = MeshLoaders.builder().register("obj", org.dynamisengine.meshforge.loader.MeshLoaderFactory.obj())
            .register("gltf", new org.dynamisengine.meshforge.loader.GltfMeshLoader()).build("custom/1");
        var reopened = MeshLoaders.builder().register("gltf", new org.dynamisengine.meshforge.loader.GltfMeshLoader())
            .register("obj", org.dynamisengine.meshforge.loader.MeshLoaderFactory.obj()).build("custom/1");
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, new RuntimeGeometryLoader(first, Packers.realtimeFast()).load(file).source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, new RuntimeGeometryLoader(reopened, Packers.realtimeFast()).load(file).source());
    }

    @Test
    void rebuildsForOlderSourceAndDifferentRegistry(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        loader.load(source);
        Files.setLastModifiedTime(source, FileTime.from(Instant.now().minusSeconds(500)));
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, loader.load(source).source());
        var other = new RuntimeGeometryLoader(MeshLoaders.builder().register("obj", org.dynamisengine.meshforge.loader.MeshLoaderFactory.obj()).build("different/1"), Packers.realtime());
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, other.load(source).source());
    }

    @Test
    void cacheWriteFailureStillReturnsGeometry(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        // A regular file as the parent makes the destination unwritable even as root.
        var result = loader.load(source, source.resolve("cache"), false);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, result.source());
        assertEquals(3, result.payload().indexCount());
    }

    @Test
    void loadOrBuildUsesCacheOnSecondCall(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtimeFast());

        RuntimeGeometryLoader.Result first = loader.load(source);
        RuntimeGeometryLoader.Result second = loader.load(source);

        assertEquals(RuntimeGeometryLoader.Source.REBUILT, first.source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, second.source());
        assertTrue(Files.isRegularFile(RuntimeGeometryCachePolicy.sidecarPathFor(source)));
    }

    @Test
    void loadOrBuildRebuildsWhenSourceIsNewer(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtimeFast());

        loader.load(source);
        Files.setLastModifiedTime(source, FileTime.from(Instant.now().plusSeconds(2)));

        RuntimeGeometryLoader.Result refreshed = loader.load(source);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, refreshed.source());
    }

    @Test
    void loadOrBuildHonorsForceRebuild(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtimeFast());

        loader.load(source);
        RuntimeGeometryLoader.Result forced = loader.load(source, true);

        assertEquals(RuntimeGeometryLoader.Source.REBUILT, forced.source());
    }

    @Test
    void prebuildCreatesThenReusesCache(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtimeFast());

        RuntimeGeometryLoader.PrebuildResult first = loader.prebuild(source);
        RuntimeGeometryLoader.PrebuildResult second = loader.prebuild(source);

        assertEquals(RuntimeGeometryLoader.PrebuildStatus.BUILT, first.status());
        assertEquals(RuntimeGeometryLoader.PrebuildStatus.REUSED, second.status());
        assertTrue(Files.isRegularFile(first.cacheFile()));
    }

    @Test
    void prebuildRebuildsWhenSourceIsNewer(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtimeFast());

        loader.prebuild(source);
        Files.setLastModifiedTime(source, FileTime.from(Instant.now().plusSeconds(2)));
        RuntimeGeometryLoader.PrebuildResult refreshed = loader.prebuild(source);

        assertEquals(RuntimeGeometryLoader.PrebuildStatus.BUILT, refreshed.status());
    }

    @Test
    void invalidatesDifferentPackSpecsIncludingIndexPolicy(@TempDir Path dir) throws Exception {
        var source = writeMinimalObj(dir.resolve("triangle.obj"));
        var loaders = MeshLoaders.defaults();
        var minimal = new RuntimeGeometryLoader(loaders, Packers.realtimeMinimal());
        minimal.prebuild(source);
        var lit = new RuntimeGeometryLoader(loaders, Packers.realtime());
        assertEquals(RuntimeGeometryLoader.PrebuildStatus.BUILT, lit.prebuild(source).status());
        var result = lit.load(source);
        assertEquals(RuntimeGeometryLoader.Source.CACHE, result.source());
        assertTrue(result.payload().layout().entries().containsKey(new AttributeKey(AttributeSemantic.NORMAL, 0)));
        PackSpec.Builder builder = PackSpec.builder()
            .target(AttributeSemantic.NORMAL, 0, VertexFormat.SNORM8x4)
            .target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3);
        new RuntimeGeometryLoader(loaders, builder.build()).prebuild(source);
        var forced = new RuntimeGeometryLoader(loaders, builder.indexPolicy(PackSpec.IndexPolicy.FORCE_32).build());
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, forced.load(source).source());
        PackSpec equivalent = PackSpec.builder()
            .target(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .target(AttributeSemantic.NORMAL, 0, VertexFormat.SNORM8x4)
            .indexPolicy(PackSpec.IndexPolicy.FORCE_32)
            .build();
        var reused = new RuntimeGeometryLoader(loaders, equivalent).load(source);
        assertEquals(RuntimeGeometryLoader.Source.CACHE, reused.source());
        assertEquals(PackedMesh.IndexType.UINT32, reused.payload().indexType());
    }

    @Test
    void legacyPayloadCanBeReadAndIsRebuiltForRequestedSpec(@TempDir Path dir) throws Exception {
        var source = writeMinimalObj(dir.resolve("triangle.obj"));
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        loader.load(source);
        Path cache = RuntimeGeometryCachePolicy.sidecarPathFor(source);
        // An unkeyed v2 file differs from v1 by its version and one absent-hash marker.
        byte[] v2 = Files.readAllBytes(Path.of(getClass().getResource("/compatibility/cube-v2.mfgc").toURI()));
        byte[] v1 = new byte[v2.length - 1];
        System.arraycopy(v2, 0, v1, 0, 21);
        System.arraycopy(v2, 22, v1, 21, v1.length - 21);
        ByteBuffer.wrap(v1).putInt(4, 1);
        Files.write(cache, v1);
        assertEquals(36, RuntimeGeometryCacheIO.read(cache).indexCount());
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, loader.load(source).source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, loader.load(source).source());
    }

    @Test
    void rebuildsOnSizeChangeWithIdenticalMtimeAndOnChecksumFailure(@TempDir Path dir) throws Exception {
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        Path source = writeMinimalObj(dir.resolve("source.obj"));
        FileTime original = Files.getLastModifiedTime(source);
        loader.load(source);
        Files.writeString(source, "# size changed\n", StandardOpenOption.APPEND);
        Files.setLastModifiedTime(source, original);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, loader.load(source).source());
        Path cache = RuntimeGeometryCachePolicy.sidecarPathFor(source);
        byte[] encoded = Files.readAllBytes(cache);
        encoded[encoded.length - 1] ^= 1;
        Files.write(cache, encoded);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, loader.load(source).source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, loader.load(source).source());
    }

    @Test
    void rebuildsOnMgiValidationFailureAtCacheReadBoundary(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("mesh.obj"));
        var normal = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        normal.prebuild(source);
        var rejected = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime(), (path, spec, key, sourcePath) -> {
            throw new MgiValidationException("invalid cached geometry");
        });
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, rejected.load(source).source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, normal.load(source).source());
    }

    @Test
    void rejectsObsoleteBakeAndPipelineEvenWithValidChecksum(@TempDir Path dir) throws Exception {
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        Path source = writeMinimalObj(dir.resolve("source.obj"));
        loader.load(source);
        Path cache = RuntimeGeometryCachePolicy.sidecarPathFor(source);
        for (int distanceFromEnd : new int[]{16, 12}) {
            byte[] bytes = Files.readAllBytes(cache);
            bytes[bytes.length - distanceFromEnd] ^= 1;
            var crc = new java.util.zip.CRC32C();
            crc.update(bytes, 0, bytes.length - 4);
            ByteBuffer.wrap(bytes).putInt(bytes.length - 4, (int) crc.getValue());
            Files.write(cache, bytes);
            assertEquals(RuntimeGeometryLoader.Source.REBUILT, loader.load(source).source());
            assertEquals(RuntimeGeometryLoader.Source.CACHE, loader.load(source).source());
        }
    }

    private static Path writeMinimalObj(Path path) throws IOException {
        String data = """
            v 0 0 0
            v 1 0 0
            v 0 1 0
            f 1 2 3
            """;
        Files.writeString(path, data);
        return path;
    }
}
