package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import org.dynamisengine.meshforge.core.mesh.Submesh;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GltfMeshLoaderTest {
    private static final int GLB_MAGIC = 0x46546C67;
    private static final int GLB_VERSION_2 = 2;
    private static final int GLB_CHUNK_JSON = 0x4E4F534A;
    private static final int GLB_CHUNK_BIN = 0x004E4942;

    @Test
    void mergesPrimitivesWithLocalIndicesMaterialsAndMorphs(@TempDir Path dir) throws Exception {
        String primitives = """
            {"primitives": [
              {"attributes":{"POSITION":0,"NORMAL":2}, "indices":1, "material":1, "targets":[{"POSITION":0}]},
              {"attributes":{"POSITION":0}, "material":0, "targets":[{"POSITION":0,"NORMAL":2}]},
              {"attributes":{"POSITION":0}, "indices":1, "targets":[{"POSITION":0}]}
            ]}
            """;
        var mesh = MeshLoaders.defaults().load(writePrimitiveFixture(dir, primitives));
        assertEquals(9, mesh.vertexCount());
        assertArrayEquals(new int[] {2,0,1, 3,4,5, 6,7,8}, mesh.indicesOrNull());
        assertEquals(List.of(new Submesh(0,3,1), new Submesh(3,3,0), new Submesh(6,3,"default")), mesh.submeshes());
        assertEquals(1f, mesh.attribute(AttributeSemantic.NORMAL, 0).getFloat(0, 1)); // authored +Y
        assertEquals(1f, mesh.attribute(AttributeSemantic.NORMAL, 0).getFloat(6, 2)); // flat +Z
        // The last primitive was expanded in corner order 2,0,1.
        assertEquals(1f, mesh.attribute(AttributeSemantic.POSITION, 0).getFloat(6, 1));
        var morph = mesh.morphTargets().getFirst();
        assertEquals(1f, morph.positionDeltas()[6 * 3 + 1]);
        assertEquals(0f, morph.normalDeltas()[1]);
        assertEquals(1f, morph.normalDeltas()[3 * 3 + 1]);
    }

    @Test
    void multipleMeshDefinitionsHaveAnExplicitLocalSpaceApi(@TempDir Path dir) throws Exception {
        String definitions = """
            {"primitives":[{"attributes":{"POSITION":0}, "indices":1, "material":1}]},
            {"primitives":[{"attributes":{"POSITION":0}, "material":0}]}
            """;
        Path file = writePrimitiveFixture(dir, definitions);
        assertEquals(6, MeshLoaders.defaults().load(file).vertexCount());
        var meshes = new GltfMeshLoader().loadMeshes(file, MeshLoadOptions.defaults());
        assertEquals(2, meshes.size());
        assertEquals(List.of(new Submesh(0,3,1)), meshes.getFirst().submeshes());
        assertEquals(List.of(new Submesh(0,3,0)), meshes.getLast().submeshes());
        assertArrayEquals(new int[] {0,1,2}, meshes.getLast().indicesOrNull());
    }

    @Test
    void rejectsNestingBeyondLimit(@TempDir Path dir) throws IOException {
        String mesh = """
            {"accessors":[{"componentType":5126,"count":3,"type":"VEC3"}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"extras":%s}
            """;
        var file = dir.resolve("nested.gltf");
        Files.writeString(file, mesh.formatted("[".repeat(63) + "0" + "]".repeat(63)));
        assertEquals(3, MeshLoaders.defaults().load(file).vertexCount());
        Files.writeString(file, mesh.formatted("[".repeat(64) + "0" + "]".repeat(64)));
        LoaderLimits.rejectsPromptly((int)Files.size(file), "JSON nesting exceeds 64", () -> MeshLoaders.defaults().load(file));
    }

    @Test
    void repeatedAttributesShareVerticesAcrossMaterialRanges(@TempDir Path dir) throws IOException {
        String primitive = """
            {"attributes":{"POSITION":0,"COLOR_1":2},"indices":1,"material":%d}
            """;
        var file = writePrimitiveFixture(dir, "{\"primitives\":[" + primitive.formatted(0) + "," + primitive.formatted(1) + "]}");
        // 3 vertices × 28 bytes plus two three-index draws. Shared accessors are decoded once.
        var mesh = MeshLoaders.defaults().load(file, MeshLoadOptions.builder().maxDecodedBytes(108).build());
        assertEquals(3, mesh.vertexCount());
        assertEquals(1f, mesh.attribute(AttributeSemantic.COLOR, 1).getFloat(0, 3));
        assertArrayEquals(new int[]{2,0,1,2,0,1}, mesh.indicesOrNull());
        assertEquals(List.of(new Submesh(0,3,0), new Submesh(3,3,1)), mesh.submeshes());
    }

    @Test
    void uncompressedGlbKeepsTriangleFanAndSkipsLines(@TempDir Path dir) throws IOException {
        String json = """
            {"buffers":[{"byteLength":48}],"bufferViews":[{"buffer":0,"byteLength":48}],
            "accessors":[{"bufferView":0,"count":4,"componentType":5126,"type":"VEC3"}],
            "meshes":[{"primitives":[{"mode":1,"attributes":{"POSITION":0}},{"mode":6,"attributes":{"POSITION":0}}]}]}
            """;
        var file = Files.write(dir.resolve("fan.glb"), buildGlb(json, floatVec3Bytes(0,0,0,1,0,0,1,1,0,0,1,0)));
        assertArrayEquals(new int[]{0,1,2,0,2,3}, MeshLoaders.defaults().load(file).indicesOrNull());
    }

    @Test
    void sceneMatrixTransformsNormalsTangentsAndMorphs(@TempDir Path dir) throws IOException {
        byte[] data = new byte[3 * 40];
        var buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < 3; i++) {
            buffer.putFloat(i == 1 ? 1 : 0).putFloat(i == 2 ? 1 : 0).putFloat(0);
            buffer.putFloat(1).putFloat(1).putFloat(0);
            buffer.putFloat(1).putFloat(-1).putFloat(0).putFloat(1);
        }
        String json = """
            {"buffers":[{"uri":"data:application/octet-stream;base64,%s","byteLength":120}],
             "bufferViews":[{"buffer":0,"byteLength":120,"byteStride":40}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                          {"bufferView":0,"byteOffset":12,"componentType":5126,"count":3,"type":"VEC3"},
                          {"bufferView":0,"byteOffset":24,"componentType":5126,"count":3,"type":"VEC4"}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"TANGENT":2},"targets":[{"POSITION":0}]}]}],
             "nodes":[{"mesh":0},{"mesh":0,"matrix":[-2,0,0,0, 0,1,0,0, 0,0,1,0, 8,0,0,1]}],
             "scenes":[{"nodes":[0]},{"nodes":[1]}],"scene":1}
            """.formatted(Base64.getEncoder().encodeToString(data));
        var mesh = MeshLoaders.defaults().load(Files.writeString(dir.resolve("reflected.gltf"), json));
        var normal = mesh.attribute(AttributeSemantic.NORMAL,0);
        var tangent = mesh.attribute(AttributeSemantic.TANGENT,0);
        assertEquals(-1 / Math.sqrt(5), normal.getFloat(0,0), 1e-6);
        assertEquals(2 / Math.sqrt(5), normal.getFloat(0,1), 1e-6);
        assertEquals(-2 / Math.sqrt(5), tangent.getFloat(0,0), 1e-6);
        assertEquals(-1f, tangent.getFloat(0,3));
        assertArrayEquals(new int[]{0,2,1}, mesh.indicesOrNull());
        assertEquals(6f, mesh.attribute(AttributeSemantic.POSITION,0).getFloat(1,0));
        assertEquals(-2f, mesh.morphTargets().getFirst().positionDeltas()[3]);
    }

    @Test
    void sceneKeepsIndependentMorphsWhenDefinitionsDiffer(@TempDir Path dir) throws IOException {
        var file = writePrimitiveFixture(dir, """
            {"primitives":[{"attributes":{"POSITION":0},"targets":[{"POSITION":0}]}]},
            {"primitives":[{"attributes":{"POSITION":0}}]}
            """);
        var mesh = MeshLoaders.defaults().load(file);
        assertEquals(6, mesh.vertexCount());
        assertEquals(1, mesh.morphTargets().size());
        var delta = mesh.morphTargets().getFirst().positionDeltas();
        assertEquals(1f, delta[3]);
        for (int i = 9; i < 18; i++) assertEquals(0f, delta[i]);
    }

    @Test
    void externalBufferMustResolveInsideAssetDirectory(@TempDir Path dir) throws IOException {
        var folder = Files.createDirectory(dir.resolve("asset"));
        var sibling = Files.write(dir.resolve("shared.bin"), new byte[36]);
        Files.createSymbolicLink(folder.resolve("buffer.bin"), sibling);
        var file = Files.writeString(folder.resolve("model.gltf"), """
            {"buffers":[{"uri":"buffer.bin","byteLength":36}],
            "bufferViews":[{"buffer":0,"byteLength":36}],
            "accessors":[{"bufferView":0,"componentType":5126,"type":"VEC3","count":3}],
            "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}
            """);
        var ex = assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file));
        assertTrue(ex.getMessage().contains(file.toString()));
        assertTrue(ex.getMessage().contains("outside asset directory"));
    }

    private static Path writePrimitiveFixture(Path dir, String definitions) throws IOException {
        byte[] positions = floatVec3Bytes(0,0,0, 1,0,0, 0,1,0);
        byte[] normals = floatVec3Bytes(0,1,0, 0,1,0, 0,1,0);
        byte[] bytes = concat(concat(positions, u32Bytes(2,0,1)), normals);
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bytes);
        String json = """
            {"asset":{"version":"2.0"}, "materials":[{},{}],
             "buffers":[{"byteLength":%d,"uri":"%s"}],
             "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":12},
                            {"buffer":0,"byteOffset":48,"byteLength":36}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3","min":[0,0,0],"max":[1,1,0]},
                          {"bufferView":1,"componentType":5125,"count":3,"type":"SCALAR"},
                          {"bufferView":2,"componentType":5126,"count":3,"type":"VEC3"}],
             "meshes":[%s]}
            """.formatted(bytes.length, uri, definitions);
        return Files.writeString(dir.resolve("primitives.gltf"), json);
    }

    @Test
    void loadsSkinnedAttributesAndNormalizesWeights(@TempDir Path tempDir) throws Exception {
        byte[] positions = floatVec3Bytes(0f, 0f, 0f, 1f, 0f, 0f);
        byte[] joints = u8Vec4Bytes(
            0, 1, 2, 3,
            3, 2, 1, 0
        );
        byte[] weights = floatVec4Bytes(
            2f, 1f, 1f, 0f,
            0f, 0f, 0f, 0f
        );
        byte[] bin = concat(positions, concat(joints, weights));
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bin);
        int jointsOffset = positions.length;
        int weightsOffset = positions.length + joints.length;

        String gltf = """
            {
              "asset": {"version":"2.0"},
              "buffers": [{"byteLength": %d, "uri": "%s"}],
              "bufferViews": [
                {"buffer": 0, "byteOffset": 0, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d}
              ],
              "accessors": [
                {"bufferView": 0, "componentType": 5126, "count": 2, "type": "VEC3"},
                {"bufferView": 1, "componentType": 5121, "count": 2, "type": "VEC4"},
                {"bufferView": 2, "componentType": 5126, "count": 2, "type": "VEC4"},
                {"componentType":5121,"count":3,"type":"SCALAR"}
              ],
              "skins": [{"joints": [0,1,2,3]}],
              "meshes": [{
                "primitives": [{
                  "attributes": {"POSITION": 0, "JOINTS_0": 1, "WEIGHTS_0": 2},
                  "indices": 3, "skin": 0
                }]
              }]
            }
            """.formatted(bin.length, uri, positions.length, jointsOffset, joints.length, weightsOffset, weights.length);

        Path file = tempDir.resolve("skinned.gltf");
        Files.writeString(file, gltf, StandardCharsets.UTF_8);

        MeshData mesh = MeshLoaders.defaults().load(file, MeshLoadOptions.defaults());
        assertTrue(mesh.has(AttributeSemantic.JOINTS, 0));
        assertTrue(mesh.has(AttributeSemantic.WEIGHTS, 0));

        var jointsView = mesh.attribute(AttributeSemantic.JOINTS, 0);
        assertEquals(3, jointsView.getInt(0, 3));
        assertEquals(3, jointsView.getInt(1, 0));

        var weightsView = mesh.attribute(AttributeSemantic.WEIGHTS, 0);
        float w0 = weightsView.getFloat(0, 0);
        float w1 = weightsView.getFloat(0, 1);
        float w2 = weightsView.getFloat(0, 2);
        float w3 = weightsView.getFloat(0, 3);
        assertEquals(1.0f, w0 + w1 + w2 + w3, 1.0e-6f);
        assertEquals(0.5f, w0, 1.0e-6f);
        assertEquals(0.25f, w1, 1.0e-6f);
        assertEquals(0.25f, w2, 1.0e-6f);
        assertEquals(0.0f, w3, 1.0e-6f);
        assertEquals(1.0f, weightsView.getFloat(1, 0), 1.0e-6f);
    }

    @Test
    void normalizesAcrossAllSkinSetsAndZeroFillsAbsentSecondarySets(@TempDir Path dir) throws Exception {
        byte[] position = floatVec3Bytes(0,0,0, 1,0,0, 0,1,0);
        byte[] joints = u8Vec4Bytes(0,1,2,3, 0,1,2,3, 0,1,2,3);
        byte[] first = floatVec4Bytes(1,1,0,0, 1,0,0,0, 0,0,0,0);
        byte[] second = floatVec4Bytes(6,0,0,0, 0,0,0,0, 0,0,0,0);
        byte[] bin = concat(concat(position, joints), concat(first, second));
        var file = Files.writeString(dir.resolve("sets.gltf"), """
            {"asset":{"version":"2.0"},"buffers":[{"byteLength":144,"uri":"data:application/octet-stream;base64,%s"}],
             "bufferViews":[{"buffer":0,"byteLength":144}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                          {"bufferView":0,"byteOffset":36,"componentType":5121,"count":3,"type":"VEC4"},
                          {"bufferView":0,"byteOffset":48,"componentType":5126,"count":3,"type":"VEC4"},
                          {"bufferView":0,"byteOffset":96,"componentType":5126,"count":3,"type":"VEC4"}],
             "skins":[{"joints":[0,1,2,3]}],"meshes":[{"primitives":[
               {"skin":0,"attributes":{"POSITION":0,"WEIGHTS_1":3,"JOINTS_1":1,"JOINTS_0":1,"WEIGHTS_0":2}},
               {"skin":0,"attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2}}]}]}
            """.formatted(Base64.getEncoder().encodeToString(bin)));
        var mesh = MeshLoaders.defaults().load(file);
        var primary = mesh.attribute(AttributeSemantic.WEIGHTS, 0);
        var secondary = mesh.attribute(AttributeSemantic.WEIGHTS, 1);
        assertEquals(.125f, primary.getFloat(0, 0));
        assertEquals(.75f, secondary.getFloat(0, 0));
        assertEquals(1f, primary.getFloat(2, 0));
        for (int v = 1; v < 6; v++) assertEquals(0, secondary.getFloat(v, 0));
    }

    @Test
    void rejectsJointIndicesOutsideSkinJointCount(@TempDir Path tempDir) throws Exception {
        byte[] positions = floatVec3Bytes(0f, 0f, 0f);
        byte[] joints = u8Vec4Bytes(0, 1, 2, 4);
        byte[] weights = floatVec4Bytes(1f, 0f, 0f, 0f);
        byte[] bin = concat(positions, concat(joints, weights));
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bin);
        int jointsOffset = positions.length;
        int weightsOffset = positions.length + joints.length;

        String gltf = """
            {
              "asset": {"version":"2.0"},
              "buffers": [{"byteLength": %d, "uri": "%s"}],
              "bufferViews": [
                {"buffer": 0, "byteOffset": 0, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d}
              ],
              "accessors": [
                {"bufferView": 0, "componentType": 5126, "count": 1, "type": "VEC3"},
                {"bufferView": 1, "componentType": 5121, "count": 1, "type": "VEC4"},
                {"bufferView": 2, "componentType": 5126, "count": 1, "type": "VEC4"},
                {"componentType":5121, "count":3, "type":"SCALAR"}
              ],
              "skins": [{"joints": [0,1,2,3]}],
              "meshes": [{
                "primitives": [{
                  "attributes": {"POSITION": 0, "JOINTS_0": 1, "WEIGHTS_0": 2},
                  "indices":3, "skin": 0
                }]
              }]
            }
            """.formatted(bin.length, uri, positions.length, jointsOffset, joints.length, weightsOffset, weights.length);

        Path file = tempDir.resolve("skinned-invalid.gltf");
        Files.writeString(file, gltf, StandardCharsets.UTF_8);

        IOException ex = assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file, MeshLoadOptions.defaults()));
        assertTrue(ex.getMessage().contains("JOINTS_0 value out of range"));
    }

    @Test
    void validatesAgainstReferencedSkinNotFirstSkin(@TempDir Path tempDir) throws Exception {
        byte[] positions = floatVec3Bytes(0f, 0f, 0f);
        byte[] joints = u8Vec4Bytes(3, 0, 0, 0); // valid for skin 0 (4 joints), invalid for skin 1 (2 joints)
        byte[] weights = floatVec4Bytes(1f, 0f, 0f, 0f);
        byte[] bin = concat(positions, concat(joints, weights));
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bin);
        int jointsOffset = positions.length;
        int weightsOffset = positions.length + joints.length;

        String gltf = """
            {
              "asset": {"version":"2.0"},
              "buffers": [{"byteLength": %d, "uri": "%s"}],
              "bufferViews": [
                {"buffer": 0, "byteOffset": 0, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d}
              ],
              "accessors": [
                {"bufferView": 0, "componentType": 5126, "count": 1, "type": "VEC3"},
                {"bufferView": 1, "componentType": 5121, "count": 1, "type": "VEC4"},
                {"bufferView": 2, "componentType": 5126, "count": 1, "type": "VEC4"},
                {"componentType":5121, "count":3, "type":"SCALAR"}
              ],
              "skins": [
                {"joints": [0,1,2,3]},
                {"joints": [0,1]}
              ],
              "meshes": [{
                "primitives": [{
                  "attributes": {"POSITION": 0, "JOINTS_0": 1, "WEIGHTS_0": 2},
                  "indices":3, "skin": 1
                }]
              }]
            }
            """.formatted(bin.length, uri, positions.length, jointsOffset, joints.length, weightsOffset, weights.length);

        Path file = tempDir.resolve("skin-ref-1.gltf");
        Files.writeString(file, gltf, StandardCharsets.UTF_8);

        IOException ex = assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file, MeshLoadOptions.defaults()));
        assertTrue(ex.getMessage().contains("JOINTS_0 value out of range"));
    }

    @Test
    void rejectsJointsWhenNoSkinReferenceIsResolvable(@TempDir Path tempDir) throws Exception {
        byte[] positions = floatVec3Bytes(0f, 0f, 0f);
        byte[] joints = u8Vec4Bytes(0, 0, 0, 0);
        byte[] weights = floatVec4Bytes(1f, 0f, 0f, 0f);
        byte[] bin = concat(positions, concat(joints, weights));
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bin);
        int jointsOffset = positions.length;
        int weightsOffset = positions.length + joints.length;

        String gltf = """
            {
              "asset": {"version":"2.0"},
              "buffers": [{"byteLength": %d, "uri": "%s"}],
              "bufferViews": [
                {"buffer": 0, "byteOffset": 0, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d}
              ],
              "accessors": [
                {"bufferView": 0, "componentType": 5126, "count": 1, "type": "VEC3"},
                {"bufferView": 1, "componentType": 5121, "count": 1, "type": "VEC4"},
                {"bufferView": 2, "componentType": 5126, "count": 1, "type": "VEC4"},
                {"componentType":5121, "count":3, "type":"SCALAR"}
              ],
              "skins": [{"joints": [0,1,2,3]}],
              "meshes": [{
                "primitives": [{
                  "indices":3, "attributes": {"POSITION": 0, "JOINTS_0": 1, "WEIGHTS_0": 2}
                }]
              }]
            }
            """.formatted(bin.length, uri, positions.length, jointsOffset, joints.length, weightsOffset, weights.length);

        Path file = tempDir.resolve("no-skin-ref.gltf");
        Files.writeString(file, gltf, StandardCharsets.UTF_8);

        IOException ex = assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file, MeshLoadOptions.defaults()));
        assertTrue(ex.getMessage().contains("no skin reference could be resolved"));
    }

    @Test
    void loadsTwoMorphTargetsWithNamesAndOptionalChannels(@TempDir Path tempDir) throws Exception {
        byte[] positions = floatVec3Bytes(0f, 0f, 0f, 1f, 0f, 0f);
        byte[] t0Pos = floatVec3Bytes(0.1f, 0f, 0f, 0f, 0.1f, 0f);
        byte[] t0Nrm = floatVec3Bytes(0f, 0f, 1f, 0f, 0f, 1f);
        byte[] t1Pos = floatVec3Bytes(-0.1f, 0f, 0f, 0f, -0.1f, 0f);
        byte[] bin = concat(positions, concat(t0Pos, concat(t0Nrm, t1Pos)));
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bin);

        int off0 = 0;
        int off1 = positions.length;
        int off2 = positions.length + t0Pos.length;
        int off3 = positions.length + t0Pos.length + t0Nrm.length;

        String gltf = """
            {
              "asset": {"version":"2.0"},
              "buffers": [{"byteLength": %d, "uri": "%s"}],
              "bufferViews": [
                {"buffer": 0, "byteOffset": %d, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d}
              ],
              "accessors": [
                {"bufferView": 0, "componentType": 5126, "count": 2, "type": "VEC3"},
                {"bufferView": 1, "componentType": 5126, "count": 2, "type": "VEC3"},
                {"bufferView": 2, "componentType": 5126, "count": 2, "type": "VEC3"},
                {"bufferView": 3, "componentType": 5126, "count": 2, "type": "VEC3"},
                {"componentType":5121,"count":3,"type":"SCALAR"}
              ],
              "meshes": [{
                "extras": {"targetNames": ["Smile", "Blink"]},
                "primitives": [{
                  "attributes": {"POSITION": 0},
                  "indices":4, "targets": [
                    {"POSITION": 1, "NORMAL": 2},
                    {"POSITION": 3}
                  ]
                }]
              }]
            }
            """.formatted(
            bin.length, uri,
            off0, positions.length,
            off1, t0Pos.length,
            off2, t0Nrm.length,
            off3, t1Pos.length
        );

        Path file = tempDir.resolve("morphs.gltf");
        Files.writeString(file, gltf, StandardCharsets.UTF_8);

        MeshData mesh = MeshLoaders.defaults().load(file, MeshLoadOptions.defaults());
        assertEquals(2, mesh.morphTargets().size());

        MorphTarget smile = mesh.morphTargets().get(0);
        MorphTarget blink = mesh.morphTargets().get(1);
        assertEquals("Smile", smile.name());
        assertEquals("Blink", blink.name());
        assertEquals(6, smile.positionDeltas().length);
        assertNotNull(smile.normalDeltas());
        assertNull(smile.tangentDeltas());
        assertEquals(6, blink.positionDeltas().length);
        assertNull(blink.normalDeltas());
        assertNull(blink.tangentDeltas());
    }

    @Test
    void meshWithNoMorphTargetsLoadsUnchanged(@TempDir Path tempDir) throws Exception {
        byte[] positions = floatVec3Bytes(0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f, 0f);
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(positions);
        String gltf = """
            {
              "asset": {"version":"2.0"},
              "buffers": [{"byteLength": %d, "uri": "%s"}],
              "bufferViews": [{"buffer": 0, "byteOffset": 0, "byteLength": %d}],
              "accessors": [{"bufferView": 0, "componentType": 5126, "count": 3, "type": "VEC3"}],
              "meshes": [{"primitives": [{"attributes": {"POSITION": 0}}]}]
            }
            """.formatted(positions.length, uri, positions.length);
        Path file = tempDir.resolve("no-morphs.gltf");
        Files.writeString(file, gltf, StandardCharsets.UTF_8);

        MeshData mesh = MeshLoaders.defaults().load(file, MeshLoadOptions.defaults());
        assertTrue(mesh.morphTargets().isEmpty());
    }

    @Test
    void rejectsMorphTargetWithInvalidAccessorType(@TempDir Path tempDir) throws Exception {
        byte[] positions = floatVec3Bytes(0f, 0f, 0f);
        byte[] invalidDelta = u32Bytes(1); // SCALAR/UINT instead of VEC3/FLOAT
        byte[] bin = concat(positions, invalidDelta);
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bin);
        int deltaOffset = positions.length;
        String gltf = """
            {
              "asset": {"version":"2.0"},
              "buffers": [{"byteLength": %d, "uri": "%s"}],
              "bufferViews": [
                {"buffer": 0, "byteOffset": 0, "byteLength": %d},
                {"buffer": 0, "byteOffset": %d, "byteLength": %d}
              ],
              "accessors": [
                {"bufferView": 0, "componentType": 5126, "count": 1, "type": "VEC3"},
                {"bufferView": 1, "componentType": 5125, "count": 1, "type": "SCALAR"},
                {"componentType":5121,"count":3,"type":"SCALAR"}
              ],
              "meshes": [{
                "primitives": [{
                  "attributes": {"POSITION": 0},
                  "indices":2, "targets": [{"POSITION": 1}]
                }]
              }]
            }
            """.formatted(bin.length, uri, positions.length, deltaOffset, invalidDelta.length);
        Path file = tempDir.resolve("bad-morph.gltf");
        Files.writeString(file, gltf, StandardCharsets.UTF_8);

        IOException ex = assertThrows(IOException.class, () -> MeshLoaders.defaults().load(file, MeshLoadOptions.defaults()));
        assertTrue(ex.getMessage().contains("must be VEC3/FLOAT"));
    }

    private static byte[] floatVec3Bytes(float... values) {
        ByteBuffer bb = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) {
            bb.putFloat(value);
        }
        return bb.array();
    }

    private static byte[] floatVec4Bytes(float... values) {
        ByteBuffer bb = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (float value : values) {
            bb.putFloat(value);
        }
        return bb.array();
    }

    private static byte[] u8Vec4Bytes(int... values) {
        byte[] out = new byte[values.length];
        for (int i = 0; i < values.length; i++) {
            out[i] = (byte) (values[i] & 0xFF);
        }
        return out;
    }

    private static byte[] u32Bytes(int... values) {
        ByteBuffer bb = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int value : values) {
            bb.putInt(value);
        }
        return bb.array();
    }

    private static byte[] concat(byte[] a, byte[] b) {
        byte[] out = new byte[a.length + b.length];
        System.arraycopy(a, 0, out, 0, a.length);
        System.arraycopy(b, 0, out, a.length, b.length);
        return out;
    }

    private static byte[] buildGlb(String json, byte[] binPayload) {
        byte[] jsonBytes = json.getBytes(StandardCharsets.UTF_8);
        int jsonPadded = align4(jsonBytes.length);
        int binPadded = align4(binPayload.length);
        int totalLength = 12 + 8 + jsonPadded + 8 + binPadded;

        ByteBuffer bb = ByteBuffer.allocate(totalLength).order(ByteOrder.LITTLE_ENDIAN);
        bb.putInt(GLB_MAGIC);
        bb.putInt(GLB_VERSION_2);
        bb.putInt(totalLength);

        bb.putInt(jsonPadded);
        bb.putInt(GLB_CHUNK_JSON);
        bb.put(jsonBytes);
        while ((bb.position() & 3) != 0) {
            bb.put((byte) 0x20);
        }

        bb.putInt(binPadded);
        bb.putInt(GLB_CHUNK_BIN);
        bb.put(binPayload);
        while ((bb.position() & 3) != 0) {
            bb.put((byte) 0);
        }
        return bb.array();
    }

    private static int align4(int n) {
        return (n + 3) & ~3;
    }
}
