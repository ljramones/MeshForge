package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class LoaderReviewTest {
    @TempDir Path dir;
    private static final String TRIANGLE = "v 0 0 0\nv 1 0 0\nv 0 1 0\n";
    private static final String VERTICES = "0 0 0\n1 0 0\n0 1 0\n";
    private static final String PLY = "ply\nformat ascii 1.0\nelement vertex 3\nproperty float x\n"
        + "property float y\nproperty float z\nelement face 1\nproperty list uchar int vertex_indices\nend_header\n";

    @Test void sparseOverridesBaseAndMorph() throws Exception {
        byte[] data = new byte[52];
        data[36] = 1;
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putFloat(40, 2f);
        String uri = Base64.getEncoder().encodeToString(data);
        String sparse = """
            "sparse":{"count":1,"indices":{"bufferView":1,"componentType":5121},"values":{"bufferView":2}}
            """;
        String json = """
            {"buffers":[{"uri":"data:application/octet-stream;base64,%s","byteLength":52}],
             "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":1},
             {"buffer":0,"byteOffset":40,"byteLength":12}],
             "accessors":[{"componentType":5126,"count":3,"type":"VEC3","bufferView":0,%s},
                          {"componentType":5126,"count":3,"type":"VEC3",%s}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0},"targets":[{"POSITION":1}]}]}]}
            """.formatted(uri, sparse, sparse);
        var mesh = new GltfMeshLoader().load(Files.writeString(dir.resolve("sparse.gltf"), json));
        assertEquals(2f, mesh.attribute(POSITION, 0).getFloat(1, 0));
        assertArrayEquals(new float[]{0,0,0,2,0,0,0,0,0}, mesh.morphTargets().getFirst().positionDeltas());
    }

    @Test void incompleteFacesFailAndTabbedStlLoads() {
        assertAll(
            () -> assertThrows(IOException.class, () -> OffMeshLoader.load(new StringReader("OFF\n3 1 0\n" + VERTICES + "2 0 1\n"))),
            () -> assertThrows(IOException.class, () -> PlyMeshLoader.load(new StringReader(PLY + VERTICES + "2 0 1\n"))),
            () -> assertEquals(3, StlMeshLoader.load(new StringReader("vertex 0 0 0\nvertex\t1 0 0\nvertex 0 1 0\n")).vertexCount()),
            () -> assertThrows(IOException.class, () -> StlMeshLoader.load(new StringReader("vertex 0 0 0\n")))
        );
    }

    @Test void mergePreservesSetsAndDefaultsWeights() throws Exception {
        var schema = org.dynamisengine.meshforge.core.attr.VertexSchema.builder();
        var format = org.dynamisengine.meshforge.core.attr.VertexFormat.F32x3;
        var plain = new MeshData(schema.add(POSITION, format).build(), 3);
        var decorated = new MeshData(schema.add(UV, 1, org.dynamisengine.meshforge.core.attr.VertexFormat.F32x2)
            .add(WEIGHTS, org.dynamisengine.meshforge.core.attr.VertexFormat.F32x4).build(), 3);
        var merged = GltfPrimitiveMerger.merge(List.of(decorated, plain));
        assertTrue(merged.has(UV, 1));
        assertEquals(1f, merged.attribute(WEIGHTS, 0).getFloat(3, 0));
    }

    @Test void asciiStlLoadsByPath() throws Exception {
        String stl = "solid part\nfacet normal 0 0 1\nouter loop\nvertex 0 0 0\nvertex 1 0 0\nvertex 0 1 0\nendloop\nendfacet\nendsolid part\n";
        assertEquals(3, StlMeshLoader.load(Files.writeString(dir.resolve("part.stl"), stl)).vertexCount());
    }

    @Test void objPreservesCornerAttributesAndMaterials() throws Exception {
        String obj = TRIANGLE + "vt 0 0\nvt 1 0\nvt 0 1\nvn 0 0 1\nusemtl A\n"
            + "f -3/1/1 -2/2/1 \\\n -1/3/1\nusemtl B\nf 1/2/1 2/2/1 3/3/1\n";
        var mesh = FastObjMeshLoader.load(Files.writeString(dir.resolve("corner.obj"), obj));
        assertEquals(4, mesh.vertexCount());
        assertEquals(1f, mesh.attribute(NORMAL, 0).getFloat(0, 2));
        assertEquals(0f, mesh.attribute(UV, 0).getFloat(mesh.indicesOrNull()[0], 0));
        assertEquals(1f, mesh.attribute(UV, 0).getFloat(mesh.indicesOrNull()[3], 0));
        assertEquals("B", mesh.submeshes().get(1).materialId());
    }

    @Test void bothMeshoptExtensionsLoadNativeCompressedPositions() throws Exception {
        String payload = "oAAAATwAAAD//wE8AAAAfn0AAAEMAAAA/wEMAAAAfgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA==";
        for (String extension : List.of("KHR_meshopt_compression", "EXT_meshopt_compression")) {
            var json = """
                {"asset":{"version":"2.0"},"extensionsRequired":["%1$s"],
                 "buffers":[{"byteLength":67,"uri":"data:application/octet-stream;base64,%2$s"},{"byteLength":36}],
                 "bufferViews":[{"buffer":1,"byteLength":36,"extensions":{"%1$s":{
                    "buffer":0,"byteLength":67,"byteStride":12,"count":3,"mode":"ATTRIBUTES"}}}],
                 "accessors":[{"bufferView":0,"count":3,"componentType":5126,"type":"VEC3"}],
                 "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}
                """.formatted(extension,payload);
            var mesh = new GltfMeshLoader().load(Files.writeString(dir.resolve("codec.gltf"),json));
            assertEquals(3,mesh.vertexCount());
            assertEquals(1f,mesh.attribute(POSITION,0).getFloat(1,0));
            assertEquals(1f,mesh.attribute(POSITION,0).getFloat(2,1));
        }
    }

    @Test void defaultSceneUsesWorldTransformsAndStripWinding() throws Exception {
        Files.write(dir.resolve("tri.bin"), new byte[]{0,0,0, 0, 127,0,0, 0, 0,127,0, 0, 127,127,0, 0});
        String json = """
            {"extensionsRequired":["KHR_mesh_quantization"],"buffers":[{"uri":"tri.bin","byteLength":16}],
             "bufferViews":[{"buffer":0,"byteLength":16,"byteStride":4}],
             "accessors":[{"bufferView":0,"componentType":5120,"normalized":true,"count":4,"type":"VEC3"}],
             "meshes":[{"primitives":[{"mode":5,"attributes":{"POSITION":0}}]}],
             "nodes":[{"translation":[4,0,0],"children":[1]},{"mesh":0,"scale":[-1,1,1]}],
             "scenes":[{"nodes":[0]}],"scene":0}
            """;
        Path file = Files.writeString(dir.resolve("strip.gltf"), json);
        var local = new GltfMeshLoader().loadMeshes(file, null).getFirst();
        var world = MeshLoaders.defaults().load(file);
        assertEquals(1f, local.attribute(POSITION, 0).getFloat(1,0));
        assertEquals(3f, world.attribute(POSITION, 0).getFloat(1,0));
        assertArrayEquals(new int[]{0,2,1,2,3,1}, world.indicesOrNull());
    }

    @Test void concavePolygonPreservesWinding() throws Exception {
        String off = "OFF\n4 1 0\n0 0 0\n2 1 0\n0 2 0\n1 1 0\n4 0 1 2 3\n";
        var mesh = OffMeshLoader.load(new StringReader(off));
        var p = mesh.attribute(POSITION, 0);
        var ix = mesh.indicesOrNull();
        for (int i = 0; i < 6; i += 3) {
            int a = ix[i], b = ix[i+1], c = ix[i+2];
            assertTrue((p.getFloat(b,0)-p.getFloat(a,0)) * (p.getFloat(c,1)-p.getFloat(a,1))
                > (p.getFloat(b,1)-p.getFloat(a,1)) * (p.getFloat(c,0)-p.getFloat(a,0)));
        }
    }

    @Test void plyUsesDeclaredPropertyOrder() throws Exception {
        String ply = PLY.replace("property float x", "property uchar quality\nproperty float x")
            + "8 0 0 0\n8 1 0 0\n8 0 1 0\n3 0 1 2\n";
        assertEquals(1f, PlyMeshLoader.load(new StringReader(ply)).attribute(POSITION, 0).getFloat(1,0));
    }

    @Test void prefixedOffWithInlineCounts() throws Exception {
        var mesh = OffMeshLoader.load(new StringReader("NOFF 3 1 0\n0 0 0 0 0 1\n1 0 0 0 0 1\n0 1 0 0 0 1\n3 0 1 2\n"));
        assertEquals(1f, mesh.attribute(NORMAL, 0).getFloat(0,2));
    }

    @Test void longObjDecimalUsesFullPrecision() throws Exception {
        String obj = TRIANGLE.replace("v 0 0 0", "v 0.33333333333333333333333 0 0") + "f 1 2 3\n";
        var mesh = FastObjMeshLoader.load(Files.writeString(dir.resolve("decimal.obj"), obj));
        assertEquals(1f/3f, mesh.attribute(POSITION,0).getFloat(0,0));
    }

    @Test void loaderLimitsHaveDocumentedDefaults() throws Exception {
        var limits = MeshLoadOptions.defaults();
        assertEquals(50_000_000, limits.maxVertices());
        assertEquals(150_000_000, limits.maxIndices());
        assertEquals(2L << 30, limits.maxDecodedBytes());
    }

    @Test void binaryPlyHonorsEndianAndFaceFirst() throws Exception {
        for (var order : List.of(ByteOrder.LITTLE_ENDIAN, ByteOrder.BIG_ENDIAN)) {
            String format = order == ByteOrder.LITTLE_ENDIAN ? "binary_little_endian" : "binary_big_endian";
            String header = "ply\nformat " + format + " 1.0\nelement face 1\nproperty uchar flags\n"
                + "property list uchar int vertex_indices\nelement vertex 3\nproperty float y\nproperty float x\nproperty float z\nend_header\n";
            var body = ByteBuffer.allocate(header.length()+50).order(order);
            body.put(header.getBytes(java.nio.charset.StandardCharsets.US_ASCII)).put((byte)7).put((byte)3).putInt(0).putInt(1).putInt(2);
            for (float v : new float[]{0,0,0,0,1,0,1,0,0}) body.putFloat(v);
            var mesh = MeshLoaders.defaults().load(Files.write(dir.resolve("triangle.ply"), body.array()));
            assertEquals(1f, mesh.attribute(POSITION,0).getFloat(1,0));
            assertArrayEquals(new int[]{0,1,2}, mesh.indicesOrNull());
        }
    }

    @Test void registryIdentityRequiresTheCallerToVersionCustomBindings() {
        var builder = MeshLoaders.builder().register("obj", MeshLoaderFactory.obj());
        assertEquals("meshforge.defaults/5", MeshLoaders.defaults().cacheIdentity());
        assertEquals("custom/1", builder.build("custom/1").cacheIdentity());
        assertNotEquals(builder.build("custom/1").cacheIdentity(), builder.build("custom/2").cacheIdentity());
        assertThrows(IllegalArgumentException.class, () -> builder.build(""));
    }

    @Test void dispatcherNamesFileOnLoaderFailure() {
        var registry = MeshLoaders.builder().register("test", p -> { throw new IllegalArgumentException("invalid"); }).build("test/1");
        var ex = assertThrows(IOException.class, () -> registry.load(dir.resolve("fixture.test")));
        assertTrue(ex.getMessage().contains("fixture.test"));
    }
}
