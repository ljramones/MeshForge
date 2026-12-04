package org.dynamisengine.meshforge.loader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class PlyOffFixtureTest {
    private static final Path ROOT = Path.of("../fixtures");
    private static final float[] POSITIONS = {0,0,0, 2,0,0, 2,2,0, 1,1,0, 0,2,0};
    private static final float[] NORMALS = {0,0,1, 0,0,1, 0,0,1, 0,0,1, 0,0,1};
    private static final float[] UVS = {0,0, 1,0, 1,1, .5f,.5f, 0,1};
    private static final float[] COLORS = {1,0,0,1, 0,1,0,1, 0,0,1,1, 1,1,0,1, 1,0,1,1};

    @ParameterizedTest
    @ValueSource(strings = {"ascii-st.ply", "little-uv.ply", "big-st.ply"})
    void readsAttributedPly(String name) throws Exception {
        var mesh = MeshLoaders.defaults().load(ROOT.resolve("ply/small").resolve(name));
        assertEquals(5, mesh.vertexCount());
        assertEquals(15, mesh.indicesOrNull().length); // quad and concave pentagon
        assertArrayEquals(POSITIONS, mesh.attribute(POSITION, 0).rawFloatArrayOrNull());
        assertArrayEquals(NORMALS, mesh.attribute(NORMAL, 0).rawFloatArrayOrNull());
        assertArrayEquals(UVS, mesh.attribute(UV, 0).rawFloatArrayOrNull());
        assertArrayEquals(COLORS, mesh.attribute(COLOR, 0).rawFloatArrayOrNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"OFF", "COFF", "NOFF"})
    void readsOffVariant(String type) throws Exception {
        var mesh = MeshLoaders.defaults().load(ROOT.resolve("off/small").resolve(type + ".off"));
        assertEquals(5, mesh.vertexCount());
        assertEquals(15, mesh.indicesOrNull().length);
        assertArrayEquals(POSITIONS, mesh.attribute(POSITION, 0).rawFloatArrayOrNull());
        assertEquals(type.equals("NOFF"), mesh.has(NORMAL, 0));
        assertEquals(type.equals("COFF"), mesh.has(COLOR, 0));
        if (mesh.has(NORMAL, 0)) assertArrayEquals(NORMALS, mesh.attribute(NORMAL, 0).rawFloatArrayOrNull());
        if (mesh.has(COLOR, 0)) assertArrayEquals(COLORS, mesh.attribute(COLOR, 0).rawFloatArrayOrNull());
    }

    @ParameterizedTest
    @ValueSource(strings = {"ply/broken/truncated-body.ply", "off/broken/invalid-index.off", "off/broken/missing-vertex.off"})
    void namesMalformedFixture(String relative) {
        Path file = ROOT.resolve(relative);
        assertTrue(Files.isRegularFile(file));
        var failure = assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file));
        assertTrue(failure.getMessage().contains(file.getFileName().toString()), failure::getMessage);
    }
}
