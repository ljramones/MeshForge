package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32C;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GoldenBakeTest {
    @Test
    void runtimeBakeWeldsDuplicateVertices(@TempDir Path dir) throws Exception {
        var source = dir.resolve("duplicates.obj");
        Files.writeString(source, "v 0 0 0\nv 1 0 0\nv 0 1 0\nv 0 0 0\nf 1 2 3\nf 4 2 3\n");
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtime());
        assertEquals(3, loader.load(source).payload().vertexCount());
    }

    @Test
    void goldenObjMatchesBakeVersion(@TempDir Path dir) throws Exception {
        Path source = dir.resolve("golden-bake.obj");
        Files.copy(Path.of(getClass().getResource("/meshes/golden-bake.obj").toURI()), source);
        var loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtime());
        var result = loader.load(source);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, result.source());
        assertEquals(RuntimeGeometryLoader.Source.CACHE, loader.load(source).source());

        // Standalone encoding removes source timestamp, registry and source path variability.
        Path standalone = dir.resolve("standalone.mfgc");
        RuntimeGeometryCacheIO.write(standalone, result.payload());
        byte[] encoded = Files.readAllBytes(standalone);
        CRC32C crc = new CRC32C();
        // Include the wire enum dictionaries, even formats absent from this particular OBJ.
        for (Enum<?>[] dictionary : new Enum<?>[][]{
            AttributeSemantic.values(), VertexFormat.values(), PackedMesh.IndexType.values()}) {
            for (Enum<?> value : dictionary) {
                crc.update(value.name().getBytes(StandardCharsets.UTF_8));
                crc.update(0);
            }
        }
        // Skip magic, version, endian byte, empty dependency table and length, provenance footer and file CRC.
        crc.update(encoded, 9, encoded.length - 9 - 44);
        assertEquals(RuntimeGeometryLoader.BAKE_VERSION, RuntimeGeometryLoader.GOLDEN_BAKE_CRC32C.size());
        assertEquals(RuntimeGeometryLoader.GOLDEN_BAKE_CRC32C.getLast().longValue(), crc.getValue(), "golden CRC32C for bake " + RuntimeGeometryLoader.BAKE_VERSION);
    }
}
