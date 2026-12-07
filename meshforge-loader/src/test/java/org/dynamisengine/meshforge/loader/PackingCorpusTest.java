package org.dynamisengine.meshforge.loader;

import java.nio.file.Path;
import java.util.List;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.pack.buffer.PackedMeshView;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.packer.PackProfile;
import org.dynamisengine.meshforge.pack.packer.RuntimeMeshPacker;
import org.dynamisengine.meshforge.pack.packer.RuntimePackWorkspace;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** Owned packer goldens, including the A3 meshlet descriptors, first-use remap and triangle streams. */
class PackingCorpusTest {
    @Test
    void ownedPlannedAndBorrowedPathsMatchTheReference() throws Exception {
        check(Path.of("../fixtures/baseline/stanford-bunny.obj"),
            2246802929L, 2246802929L, 2246802929L, 2246802929L, 482437482L);
        check(Path.of("../fixtures/sponza/sponza.obj"),
            3047767870L, 348098104L, 500668456L, 1741646302L, 64436717L);
        check(Path.of("../fixtures/khronos/SimpleSkin/SimpleSkin.gltf"),
            2480133578L, 3198314135L, 1369600714L, 3198314135L, 503240854L);
    }

    @Test
    void externalBrainStemMatchesTheReference() throws Exception {
        String brainStem = System.getProperty("meshforge.test.brainStem");
        assumeTrue(brainStem != null && !brainStem.isBlank(),
            "Supply the licensed BrainStem fixture with -Dmeshforge.test.brainStem=<path>");
        check(Path.of(brainStem),
            2014168657L, 3053203572L, 2676687232L, 3129040956L, 2716681310L);
    }

    private static void check(Path file, long... goldens) throws Exception {
        var mesh = MeshLoaders.defaults().load(file);
        var workspace = new RuntimePackWorkspace();
        int i = 0;
        for (var spec : List.of(PackSpec.debug(), PackSpec.realtime(), PackSpec.realtimeMinimal(),
                                PackSpec.realtimeWithOctaNormals(), PackSpec.realtimeWithMeshlets())) {
            var owned = MeshPacker.pack(mesh, spec);
            var crc = new CRC32C();
            crc.update(owned.vertexBuffer());
            crc.update(owned.indexBytes());
            if (owned.hasMeshlets()) {
                crc.update(owned.meshletDescriptorBufferOrNull());
                crc.update(MeshletBuffers.packVertices(owned.meshletsOrNull()));
                crc.update(MeshletBuffers.packTriangles(owned.meshletsOrNull()));
            }
            assertEquals(goldens[i++], crc.getValue(), file.toString());
            same(owned, MeshPacker.pack(mesh, spec, new PackProfile()));
            same(owned, RuntimeMeshPacker.packInto(mesh, spec, workspace));
            var timer = new MeshPacker.RuntimePackProfile();
            same(owned, RuntimeMeshPacker.packIntoProfiled(mesh, spec, workspace, timer));
            var plan = RuntimeMeshPacker.buildRuntimePlan(mesh, spec);
            same(owned, RuntimeMeshPacker.packPlannedInto(plan, workspace));
            same(owned, RuntimeMeshPacker.packPlannedIntoProfiled(plan, workspace, timer));
        }
    }

    private static void same(PackedMeshView expected, PackedMeshView result) {
        assertEquals(expected.layout().entries(), result.layout().entries());
        assertEquals(expected.layout().strideBytes(), result.layout().strideBytes());
        assertEquals(expected.vertexBuffer(), result.vertexBuffer());
        assertEquals(expected.indexBytes(), result.indexBytes());
        assertEquals(expected.indexType(), result.indexType());
        assertEquals(expected.indexCount(), result.indexCount());
        assertEquals(expected.submeshes(), result.submeshes());
        assertEquals(expected.meshletDescriptorBufferOrNull(), result.meshletDescriptorBufferOrNull());
        assertEquals(expected.meshletDescriptorStrideBytes(), result.meshletDescriptorStrideBytes());
        if (expected.hasMeshlets()) assertEquals(expected.meshletsOrNull().asList(), result.meshletsOrNull().asList());
        else assertNull(result.meshletsOrNull());
    }
}
