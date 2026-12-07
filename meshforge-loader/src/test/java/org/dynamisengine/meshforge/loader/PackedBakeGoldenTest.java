package org.dynamisengine.meshforge.loader;

import java.lang.foreign.Arena;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PackedBakeGoldenTest {
    @Test
    void packedObjMatchesBakeVersion() throws Exception {
        Path source = Path.of(getClass().getResource("/meshes/golden-bake.obj").toURI());
        assertEquals(16, Pipelines.BAKE_VERSION, "record a packed golden for each bake version");
        assertEquals(0xc0356e37L, packedCrc(source), "packed geometry CRC32C for bake 16");
    }

    @ParameterizedTest
    @CsvSource({"sponza,697013197", "holodeck,1366518667"})
    void packedRealtimeSceneIncludesMikkSplitsAndRepair(String name, long expected) throws Exception {
        assertEquals(expected, packedCrc(Path.of("../fixtures", name, name + ".obj")));
    }

    @ParameterizedTest
    @CsvSource({"SimpleSkin/SimpleSkin.gltf,376085263", "RiggedSimple/RiggedSimple.glb,3002910768"})
    void packedBakeIncludesFourInfluenceSkin(String fixture, long expected) throws Exception {
        assertEquals(expected, packedCrc(Path.of("../fixtures/khronos", fixture)));
    }

    private static long packedCrc(Path source) throws Exception {
        var mesh = Pipelines.realtime(MeshLoaders.defaults().load(source));
        var spec = Packers.realtime();
        long golden = crc(MeshPacker.pack(mesh, spec));
        try (var arena = Arena.ofConfined()) {
            var destination = arena.allocate(MeshPacker.packedByteSize(mesh, spec));
            assertEquals(golden, crc(MeshPacker.packInto(mesh, spec, destination)), source.toString());
        }
        return golden;
    }

    private static long crc(PackedMeshView packed) {
        var crc = new CRC32C();
        crc.update(packed.vertexBuffer());
        crc.update(packed.indexBytes());
        for (var draw : packed.submeshes()) {
            String fields = draw.firstIndex() + "/" + draw.indexCount() + "/" + draw.materialId() + "\n";
            crc.update(fields.getBytes(StandardCharsets.UTF_8));
        }
        return crc.getValue();
    }

    @Test
    void realtimeBakeWeldsDuplicateVertices(@TempDir Path dir) throws Exception {
        Path obj = dir.resolve("duplicates.obj");
        Files.writeString(obj, "v 0 0 0\nv 1 0 0\nv 0 1 0\nv 0 0 0\nf 1 2 3\nf 4 2 3\n");
        var packed = MeshPacker.pack(Pipelines.realtime(MeshLoaders.defaults().load(obj)), Packers.realtime());
        assertEquals(3, packed.vertexCount());
    }
}
