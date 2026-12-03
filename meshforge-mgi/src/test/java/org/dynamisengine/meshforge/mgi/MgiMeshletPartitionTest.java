package org.dynamisengine.meshforge.mgi;

import org.dynamisengine.meshforge.api.Meshes;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class MgiMeshletPartitionTest {
    @Test
    void clusteredMeshRoundTripsThroughByteTrianglesAndExtendedBounds() throws Exception {
        var mesh = Meshes.cube(1);
        mesh.clusterMeshlets(3, 1);
        var codec = new MgiMeshDataCodec();
        byte[] bytes = codec.write(mesh);
        var file = new MgiReader().read(bytes);
        assertEquals(MgiVersion.V1_2, file.header().version());
        var partition = mesh.meshletPartitionOrNull();
        for (var entry : file.chunks()) {
            if (entry.type() == MgiChunkType.MESHLET_TRIANGLES.id()) {
                assertEquals(mesh.indicesOrNull().length, entry.lengthBytes());
            }
            if (entry.type() == MgiChunkType.MESHLET_BOUNDS.id()) {
                assertEquals(17 * Float.BYTES * partition.meshlets().size(), entry.lengthBytes());
            }
        }
        var decoded = codec.readForRuntime(bytes);
        var restored = decoded.meshData().meshletPartitionOrNull();
        assertNotNull(restored);
        assertEquals(partition.meshlets().size(), restored.meshlets().size());
        for (int i = 0; i < partition.meshlets().size(); i++) {
            var original = partition.meshlets().get(i);
            var actual = restored.meshlets().get(i);
            assertEquals(original.cullBounds(), actual.cullBounds());
            assertEquals(original.submeshIndex(), actual.submeshIndex());
            assertArrayEquals(original.triangles(), actual.triangles());
            assertArrayEquals(original.vertices(), actual.vertices());
        }
        assertArrayEquals(bytes, codec.write(decoded.meshData()));
    }

    @Test
    void readsLegacyIntegerMeshletTrianglesAndSuppliesConservativeBounds() throws Exception {
        var path = Path.of(getClass().getResource("/compatibility/triangle-meshlet-1.1.mgi").toURI());
        var decoded = new MgiMeshDataCodec().readForRuntime(Files.readAllBytes(path));
        var m = decoded.meshData().meshletPartitionOrNull().meshlets().getFirst();
        assertArrayEquals(new byte[]{0,1,2}, m.triangles());
        assertEquals(1, m.cullBounds().cutoff());
        assertFalse(m.cullBounds().rejectsCamera(0,0,-1));
        assertTrue(m.cullBounds().radius() >= Math.sqrt(.5) - 1e-6);
    }
}
