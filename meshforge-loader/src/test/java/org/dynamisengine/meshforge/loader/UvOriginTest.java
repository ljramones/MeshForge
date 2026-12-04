package org.dynamisengine.meshforge.loader;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.POSITION;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.UV;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

class UvOriginTest {
    private static final Path FIXTURES = Path.of("../fixtures/uv-origin");

    @ParameterizedTest
    @ValueSource(strings = {"obj", "ply", "off"})
    void texturedQuadMatchesGltfAtEveryCorner(String extension) throws Exception {
        var loaders = MeshLoaders.defaults();
        var gltf = loaders.load(FIXTURES.resolve("quad.gltf"));
        var mesh = loaders.load(FIXTURES.resolve("quad." + extension));
        assertArrayEquals(gltf.indicesOrNull(), mesh.indicesOrNull());
        assertArrayEquals(gltf.attribute(POSITION, 0).rawFloatArrayOrNull(),
            mesh.attribute(POSITION, 0).rawFloatArrayOrNull());

        // Vertices start at the bottom left and proceed counterclockwise.
        float[] topLeftUvs = {0, 1, 1, 1, 1, 0, 0, 0};
        assertArrayEquals(topLeftUvs, gltf.attribute(UV, 0).rawFloatArrayOrNull());
        assertArrayEquals(topLeftUvs, mesh.attribute(UV, 0).rawFloatArrayOrNull());
    }

    @Test
    void objUsesDefaultVAndPreservesTiling(@TempDir Path dir) throws Exception {
        var file = Files.writeString(dir.resolve("tiled.obj"), """
            v 0 0 0
            v 1 0 0
            v 0 1 0
            vt .25
            vt 2 -.25
            vt -1 1.5
            f 1/1 2/2 3/3
            """);
        var mesh = MeshLoaders.defaults().load(file);
        assertArrayEquals(new float[]{.25f, 1, 2, 1.25f, -1, -.5f},
            mesh.attribute(UV, 0).rawFloatArrayOrNull());
    }
}
