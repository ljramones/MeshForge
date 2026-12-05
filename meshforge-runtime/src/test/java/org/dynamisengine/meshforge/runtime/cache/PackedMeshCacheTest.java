package org.dynamisengine.meshforge.runtime.cache;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.runtime.MeshForgeGpuBridge;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PackedMeshCacheTest {
    @Test
    void emptyIndexBindingSurvivesCacheAndUploadInspection(@TempDir Path dir) throws IOException {
        var cube = Meshes.cube(1f);
        var empty = new MeshData(cube.topology(), cube.schema(), cube.vertexCount(), new int[0], List.of());
        var path = dir.resolve("empty.mfgc");
        RuntimeGeometryCacheIO.write(path, MeshPacker.pack(empty, Packers.realtime()));
        assertEquals(1, java.nio.ByteBuffer.wrap(Files.readAllBytes(path)).getInt(9) & 1);
        var saved = RuntimeGeometryCacheIO.read(path);
        assertEquals(PackedMesh.IndexType.UINT16, saved.indexType());
        assertEquals(0, saved.indexBytes().remaining());
        assertEquals(0, MeshForgeGpuBridge.buildUploadPlan(saved).indexBinding().indexCount());
    }

    @Test
    void meshletLoadsCannotReuseASidecarThatDropsTheMeshlets(@TempDir Path dir) throws IOException {
        var obj = Path.of("src/test/resources/meshes/golden-bake.obj");
        var path = dir.resolve("bake.mfgc");
        var ordinary = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtime());
        ordinary.prebuild(obj, path, false);
        byte[] original = Files.readAllBytes(path);
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaults(), Packers.realtimeWithMeshlets());
        for (int i = 0; i < 2; i++) {
            var result = loader.load(obj, path, false);
            assertEquals(RuntimeGeometryLoader.Source.REBUILT, result.source());
            assertTrue(result.payload().hasMeshlets());
            assertThrows(IOException.class, () -> RuntimeGeometryCacheIO.write(path, result.payload()));
        }
        assertThrows(IOException.class, () -> loader.prebuild(obj, path, false));
        assertArrayEquals(original, Files.readAllBytes(path));
    }
}
