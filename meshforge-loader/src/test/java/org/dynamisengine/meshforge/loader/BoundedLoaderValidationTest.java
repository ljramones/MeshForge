package org.dynamisengine.meshforge.loader;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import static org.junit.jupiter.api.Assertions.*;

class BoundedLoaderValidationTest {
    @TempDir Path dir;

    private void rejects(String stem, String json, String message) throws IOException {
        var file = Files.writeString(dir.resolve(stem + ".gltf"), json);
        assertTimeoutPreemptively(Duration.ofSeconds(3), () -> {
            var failure = assertThrows(IOException.class, () -> new GltfMeshLoader().load(file));
            assertTrue(failure.getMessage().contains(file.toString()), failure::getMessage);
            assertTrue(failure.getMessage().contains(message), failure::getMessage);
        });
    }

    @Test void shortViewReportsSource() throws IOException {
        rejects("view", """
            {"buffers":[{"byteLength":3,"uri":"data:application/octet-stream;base64,AAAA"}],
             "bufferViews":[{"buffer":0,"byteLength":4}],"accessors":[{"bufferView":0,"componentType":5121,"type":"VEC3","count":3}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}
            """, "bufferView range");
    }

    @Test void compressionOnTinyViewReportsSource() throws IOException {
        rejects("view-codec", """
            {"bufferViews":[{"byteLength":12,"extensions":{"KHR_meshopt_compression":{}}}]}
            """, "meshopt compression is not supported yet");
    }

    @Test void requiredCompressionReportsSource() throws IOException {
        rejects("required-codec", "{\"extensionsRequired\":[\"EXT_meshopt_compression\"]}", "meshopt compression is not supported yet");
    }

    @Test void metadataAtFirstDisallowedDepthReportsSource() throws IOException {
        rejects("depth", "{\"extras\":" + "[".repeat(64) + "0" + "]".repeat(64) + "}", "JSON nesting exceeds 64");
    }

    @Test void validOffHonorsExplicitVertexLimit() throws Exception {
        rejectsThirdVertex("small.off", "OFF\n3 0 0\n0 0 0\n1 0 0\n0 1 0\n");
    }

    @Test void validPlyHonorsExplicitVertexLimit() throws Exception {
        rejectsThirdVertex("small.ply", "ply\nformat ascii 1.0\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\nend_header\n0 0 0\n1 0 0\n0 1 0\n");
    }

    private void rejectsThirdVertex(String name, String contents) throws Exception {
        var file = Files.writeString(dir.resolve(name), contents);
        assertEquals(3, MeshLoaders.defaults().load(file).vertexCount());
        var builder = MeshLoadOptions.builder(); builder.getClass().getMethod("maxVertices", int.class).invoke(builder, 2); var limit = builder.build();
        assertTimeoutPreemptively(Duration.ofSeconds(3),
            () -> assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file, limit)));
    }
}
