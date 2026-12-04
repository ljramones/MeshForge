package org.dynamisengine.meshforge.loader;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class OffMeshLoaderTest {
    @Test
    void loadsOffAndTriangulatesPolygonFace() throws Exception {
        String off = """
            OFF
            4 1 0
            0 0 0
            1 0 0
            1 1 0
            0 1 0
            4 0 1 2 3
            """;

        var mesh = OffMeshLoader.load(new StringReader(off));
        assertEquals(4, mesh.vertexCount());
        assertNotNull(mesh.indicesOrNull());
        assertEquals(6, mesh.indicesOrNull().length);
    }

    @Test
    void failsWhenFaceIndexIsOutOfBounds() {
        String off = """
            OFF
            3 1 0
            0 0 0
            1 0 0
            0 1 0
            3 0 1 3
            """;

        assertThrows(IOException.class, () -> OffMeshLoader.load(new StringReader(off)));
    }
    @Test
    void combinedPrefixesDecodeHomogeneousPositionColorNormalAndUv() throws IOException {
        var mesh = OffMeshLoader.load(new StringReader("STCN4nOFF 3 1 0 0\n2 4 6 2 0 0 1 255 128 0 255 0.25 0.75\n"));
        var p = org.dynamisengine.meshforge.core.attr.AttributeSemantic.POSITION;
        var c = org.dynamisengine.meshforge.core.attr.AttributeSemantic.COLOR;
        var uv = org.dynamisengine.meshforge.core.attr.AttributeSemantic.UV;
        assertEquals(3f, mesh.attribute(p,0).getFloat(0,2));
        assertEquals(128/255f, mesh.attribute(c,0).getFloat(0,1));
        assertEquals(0.25f, mesh.attribute(uv,0).getFloat(0,1));
    }

    @Test
    void rejectsVertexCountBeyondLimit(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws IOException {
        var file = java.nio.file.Files.writeString(dir.resolve("small.off"), "OFF 3 0 0\n" + "0 0 0\n1 0 0\n0 1 0\n");
        var limit = MeshLoadOptions.builder().maxVertices(2).build();
        LoaderLimits.rejectsPromptly((int)java.nio.file.Files.size(file), "geometry limits",
            () -> MeshLoaders.defaults().load(file, limit));
        LoaderLimits.rejectsPromptly(0, "geometry limits",
            () -> MeshLoadOptions.defaults().geometry(700_000_000, 0, 12));
    }
}
