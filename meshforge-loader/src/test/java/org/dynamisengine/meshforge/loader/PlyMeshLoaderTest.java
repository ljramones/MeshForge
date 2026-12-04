package org.dynamisengine.meshforge.loader;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PlyMeshLoaderTest {
    @Test
    void loadsAsciiPlyAndTriangulatesFace() throws Exception {
        String ply = """
            ply
            format ascii 1.0
            element vertex 4
            property float x
            property float y
            property float z
            element face 1
            property list uchar int vertex_indices
            end_header
            0 0 0
            1 0 0
            1 1 0
            0 1 0
            4 0 1 2 3
            """;

        var mesh = PlyMeshLoader.load(new StringReader(ply));
        assertEquals(4, mesh.vertexCount());
        assertNotNull(mesh.indicesOrNull());
        assertEquals(6, mesh.indicesOrNull().length);
    }

    @Test
    void failsWhenFaceIndexIsOutOfBounds() {
        String ply = """
            ply
            format ascii 1.0
            element vertex 3
            property float x
            property float y
            property float z
            element face 1
            property list uchar int vertex_indices
            end_header
            0 0 0
            1 0 0
            0 1 0
            3 0 1 3
            """;

        assertThrows(IOException.class, () -> PlyMeshLoader.load(new StringReader(ply)));
    }
    @Test
    void rejectsVertexCountBeyondLimit(@org.junit.jupiter.api.io.TempDir java.nio.file.Path dir) throws IOException {
        var file = java.nio.file.Files.writeString(dir.resolve("small.ply"), "ply\nformat ascii 1.0\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\nend_header\n" + "0 0 0\n1 0 0\n0 1 0\n");
        var limit = MeshLoadOptions.builder().maxVertices(2).build();
        LoaderLimits.rejectsPromptly((int)java.nio.file.Files.size(file), "geometry limits",
            () -> MeshLoaders.defaults().load(file, limit));
        LoaderLimits.rejectsPromptly(0, "geometry limits",
            () -> MeshLoadOptions.defaults().geometry(700_000_000, 0, 12));
    }
}
