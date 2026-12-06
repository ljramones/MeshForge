package org.dynamisengine.meshforge.loader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.*;

class ArchiveImportTest {
    @ParameterizedTest
    @ValueSource(strings = {"uv-origin/quad.obj", "off/small/COFF.off", "ply/small/ascii-st.ply",
        "ply/small/little-uv.ply", "ply/small/big-st.ply", "stl/medium/suzanne.stl",
        "khronos/Box/Box.gltf", "khronos/AnimatedMorphCube/AnimatedMorphCube.glb"})
    void allSourcesGiveIdenticalMeshes(String fixture) throws IOException {
        Path path = Path.of("../fixtures", fixture);
        var options = MeshLoadOptions.builder().resourceResolver(uri -> Files.newInputStream(path.resolveSibling(uri))).build();
        var loaders = MeshLoaders.defaults();
        var baseline = loaders.load(path);
        byte[] bytes = Files.readAllBytes(path);
        var window = ByteBuffer.allocateDirect(bytes.length + 8);
        window.position(4).put(bytes).flip().position(4);
        ByteBuffer input = window.asReadOnlyBuffer();
        compare(baseline, loaders.load(fixture, input, options));
        assertEquals(4, input.position());
        compare(baseline, loaders.load(fixture, new ByteArrayInputStream(bytes), options));
    }

    private static void compare(MeshData expected, MeshData actual) {
        assertEquals(expected.vertexCount(), actual.vertexCount());
        assertEquals(expected.topology(), actual.topology());
        assertEquals(expected.attributeFormats(), actual.attributeFormats());
        assertArrayEquals(expected.indicesOrNull(), actual.indicesOrNull());
        assertEquals(expected.submeshes(), actual.submeshes());
        for (var entry : expected.schema().entries()) {
            var a = expected.attribute(entry.getKey());
            var b = actual.attribute(entry.getKey());
            assertArrayEquals(a.rawFloatArrayOrNull(), b.rawFloatArrayOrNull());
            assertArrayEquals(a.rawIntArrayOrNull(), b.rawIntArrayOrNull());
        }
        assertEquals(expected.morphTargets().size(), actual.morphTargets().size());
        for (int i = 0; i < expected.morphTargets().size(); i++) {
            var a = expected.morphTargets().get(i);
            var b = actual.morphTargets().get(i);
            assertEquals(a.name(), b.name());
            assertArrayEquals(a.positionDeltas(), b.positionDeltas());
            assertArrayEquals(a.normalDeltas(), b.normalDeltas());
            assertArrayEquals(a.tangentDeltas(), b.tangentDeltas());
        }
    }
}
