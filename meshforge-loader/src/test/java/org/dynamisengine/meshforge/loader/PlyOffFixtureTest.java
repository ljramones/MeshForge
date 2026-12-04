package org.dynamisengine.meshforge.loader;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class PlyOffFixtureTest {
    private static final Path ROOT = Path.of("../fixtures");
    private static final float[] POSITIONS = {0,0,0, 2,0,0, 2,2,0, 1,1,0, 0,2,0};
    private static final float[] NORMALS = {0,0,1, 0,0,1, 0,0,1, 0,0,1, 0,0,1};
    private static final float[] UVS = {0,1, 1,1, 1,0, .5f,.5f, 0,0};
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
    @CsvSource({"s,t", "u,v", "texture_u,texture_v", "texture_s,texture_t"})
    void mapsCompleteUvPairsAndTypedColors(String u, String v, @TempDir Path dir) throws Exception {
        String source = """
            ply
            format ascii 1.0
            element vertex 2
            property double %s
            property float blue
            property int confidence
            property float x
            property list uchar int neighbors
            property ushort red
            property float y
            property char green
            property float %s
            property uint alpha
            property float z
            end_header
            .25 1.5 42 0 2 0 1 32768 2 -10 .75 2147483648 3
            -.5 -.25 7 4 0 65535 5 127 2 4294967295 6
            """.formatted(v, u);
        var mesh = MeshLoaders.defaults().load(Files.writeString(dir.resolve("aliases.ply"), source));
        assertEquals(VertexFormat.F32x2, mesh.attribute(UV, 0).format());
        assertArrayEquals(new float[]{.75f, .75f, 2, 1.5f}, mesh.attribute(UV, 0).rawFloatArrayOrNull());
        assertEquals(VertexFormat.F32x4, mesh.attribute(COLOR, 0).format());
        assertArrayEquals(new float[]{32768f / 65535, 0, 1.5f, .5f, 1, 1, -.25f, 1},
            mesh.attribute(COLOR, 0).rawFloatArrayOrNull());
        assertArrayEquals(new float[]{0, 2, 3, 4, 5, 6}, mesh.attribute(POSITION, 0).rawFloatArrayOrNull());
    }

    @Test
    void ignoresUnpairedChannelsAndChoosesOneCompleteUvPair(@TempDir Path dir) throws Exception {
        String source = """
            ply
            format ascii 1.0
            element vertex 1
            property float x
            property float y
            property float z
            property float red
            property float s
            property float texture_v
            property float v
            property float u
            end_header
            0 0 0 .2 .3 .4 .5 .6
            """;
        var mesh = MeshLoaders.defaults().load(Files.writeString(dir.resolve("incomplete.ply"), source));
        assertFalse(mesh.has(COLOR, 0));
        assertArrayEquals(new float[]{.6f, .5f}, mesh.attribute(UV, 0).rawFloatArrayOrNull());
    }

    @Test
    void budgetsDecodedUvAndColorChannels() {
        // Five 48-byte vertices and fifteen 4-byte indices need 300 bytes.
        var file = ROOT.resolve("ply/small/ascii-st.ply");
        var options = MeshLoadOptions.builder().maxDecodedBytes(299).build();
        assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file, options));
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
