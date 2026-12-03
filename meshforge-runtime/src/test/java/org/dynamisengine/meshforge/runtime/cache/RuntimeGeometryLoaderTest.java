package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RuntimeGeometryLoaderTest {

    @Test
    void rebuildsForOlderSourceAndDifferentRegistry(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        loader.load(source);
        Files.setLastModifiedTime(source, FileTime.from(Instant.now().minusSeconds(500)));
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, loader.load(source).source());
        var other = new RuntimeGeometryLoader(MeshLoaders.defaultsLegacy(), Packers.realtime());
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
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtimeFast());

        RuntimeGeometryLoader.Result first = loader.load(source);
        RuntimeGeometryLoader.Result second = loader.load(source);

        assertEquals(RuntimeGeometryLoader.Source.REBUILT, first.source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, second.source());
        assertTrue(Files.isRegularFile(RuntimeGeometryCachePolicy.sidecarPathFor(source)));
    }

    @Test
    void loadOrBuildRebuildsWhenSourceIsNewer(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtimeFast());

        loader.load(source);
        Files.setLastModifiedTime(source, FileTime.from(Instant.now().plusSeconds(2)));

        RuntimeGeometryLoader.Result refreshed = loader.load(source);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, refreshed.source());
    }

    @Test
    void loadOrBuildHonorsForceRebuild(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtimeFast());

        loader.load(source);
        RuntimeGeometryLoader.Result forced = loader.load(source, true);

        assertEquals(RuntimeGeometryLoader.Source.REBUILT, forced.source());
    }

    @Test
    void prebuildCreatesThenReusesCache(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtimeFast());

        RuntimeGeometryLoader.PrebuildResult first = loader.prebuild(source);
        RuntimeGeometryLoader.PrebuildResult second = loader.prebuild(source);

        assertEquals(RuntimeGeometryLoader.PrebuildStatus.BUILT, first.status());
        assertEquals(RuntimeGeometryLoader.PrebuildStatus.REUSED, second.status());
        assertTrue(Files.isRegularFile(first.cacheFile()));
    }

    @Test
    void prebuildRebuildsWhenSourceIsNewer(@TempDir Path dir) throws Exception {
        Path source = writeMinimalObj(dir.resolve("triangle.obj"));
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtimeFast());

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
        var payload = loader.load(source).payload();
        Path cache = RuntimeGeometryCachePolicy.sidecarPathFor(source);
        RuntimeGeometryCacheIO.write(cache, payload);
        // An unkeyed v2 file differs from v1 by its version and one absent-hash marker.
        byte[] v2 = Files.readAllBytes(cache);
        byte[] v1 = new byte[v2.length - 1];
        System.arraycopy(v2, 0, v1, 0, 21);
        System.arraycopy(v2, 22, v1, 21, v1.length - 21);
        java.nio.ByteBuffer.wrap(v1).putInt(4, 1);
        Files.write(cache, v1);
        assertEquals(payload.indexCount(), RuntimeGeometryCacheIO.read(cache).indexCount());
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, loader.load(source).source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, loader.load(source).source());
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
