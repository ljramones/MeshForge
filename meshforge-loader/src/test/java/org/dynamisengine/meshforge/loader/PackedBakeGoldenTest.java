package org.dynamisengine.meshforge.loader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;

class PackedBakeGoldenTest {
    @Test
    void packedObjMatchesBakeVersion() throws Exception {
        Path source = Path.of(getClass().getResource("/meshes/golden-bake.obj").toURI());
        var packed = MeshPacker.pack(Pipelines.realtime(MeshLoaders.defaults().load(source)), Packers.realtime());
        var crc = new CRC32C();
        crc.update(packed.vertexBuffer());
        crc.update(packed.indexBytes());
        for (var draw : packed.submeshes()) {
            String fields = draw.firstIndex() + "/" + draw.indexCount() + "/" + draw.materialId() + "\n";
            crc.update(fields.getBytes(StandardCharsets.UTF_8));
        }
        assertEquals(12, Pipelines.BAKE_VERSION, "record a packed golden for each bake version");
        assertEquals(3224727095L, crc.getValue(), "packed geometry CRC32C for bake 12");
    }

    @Test
    void realtimeBakeWeldsDuplicateVertices(@TempDir Path dir) throws Exception {
        Path obj = dir.resolve("duplicates.obj");
        Files.writeString(obj, "v 0 0 0\nv 1 0 0\nv 0 1 0\nv 0 0 0\nf 1 2 3\nf 4 2 3\n");
        var packed = MeshPacker.pack(Pipelines.realtime(MeshLoaders.defaults().load(obj)), Packers.realtime());
        assertEquals(3, packed.vertexCount());
    }
}
