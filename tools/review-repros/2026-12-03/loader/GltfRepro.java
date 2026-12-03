import org.dynamisengine.meshforge.loader.*;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import java.nio.*;
import java.nio.file.*;
import java.util.Base64;
public class GltfRepro {
    static Path dir;
    static String b64(byte[] b) { return "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(b); }
    static byte[] floats(float... v) { ByteBuffer bb = ByteBuffer.allocate(v.length * 4).order(ByteOrder.LITTLE_ENDIAN); for (float f : v) bb.putFloat(f); return bb.array(); }
    static void t(String label, String json) {
        try {
            Path f = Files.writeString(dir.resolve(label + ".gltf"), json);
            var m = new GltfMeshLoader().load(f, MeshLoadOptions.defaults());
            var p = m.attribute(AttributeSemantic.POSITION, 0);
            System.out.println(label + ": OK verts=" + m.vertexCount() + " v1=(" + p.getFloat(1,0) + "," + p.getFloat(1,1) + "," + p.getFloat(1,2) + ")");
        } catch (Throwable e) { System.out.println(label + ": THROWS " + e.getClass().getName() + ": " + String.valueOf(e.getMessage()).lines().findFirst().orElse("")); }
    }
    public static void main(String[] a) throws Exception {
        dir = Path.of(a[0]);
        byte[] pos = floats(0,0,0, 1,0,0, 0,1,0);
        String P = b64(pos);
        // 1. external .bin buffer (the most common .gltf layout)
        Files.write(dir.resolve("tri.bin"), pos);
        t("external-bin", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"tri.bin"}],
           "bufferViews":[{"buffer":0,"byteLength":36}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""");
        // 2. normalized UNSIGNED_SHORT TEXCOORD_0 (allowed by core glTF 2.0)
        ByteBuffer uv = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN); for (int i = 0; i < 6; i++) uv.putShort((short) 0xFFFF);
        byte[] both = new byte[48]; System.arraycopy(pos, 0, both, 0, 36); System.arraycopy(uv.array(), 0, both, 36, 12);
        t("u16-norm-texcoord", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":48,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":12}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                        {"bufferView":1,"componentType":5123,"normalized":true,"count":3,"type":"VEC2"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":1}}]}]}""".formatted(b64(both)));
        // 3. KHR_mesh_quantization: SHORT positions
        ByteBuffer q = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        short[] qs = {0,0,0,0, 1,0,0,0, 0,1,0,0}; for (short s : qs) q.putShort(s);
        t("khr-quantized-short-pos", """
          {"asset":{"version":"2.0"},"extensionsUsed":["KHR_mesh_quantization"],"extensionsRequired":["KHR_mesh_quantization"],
           "buffers":[{"byteLength":24,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":24,"byteStride":8}],
           "accessors":[{"bufferView":0,"componentType":5122,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(b64(q.array())));
        // 4. Sparse accessor on top of a bufferView: vertex 1 overridden to (5,5,5). Loader silently ignores 'sparse'.
        byte[] sp = new byte[36 + 4 + 12]; System.arraycopy(pos, 0, sp, 0, 36);
        ByteBuffer.wrap(sp).order(ByteOrder.LITTLE_ENDIAN).putInt(36, 1).putFloat(40, 5f).putFloat(44, 5f).putFloat(48, 5f);
        t("sparse-ignored", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":52,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":4},{"buffer":0,"byteOffset":40,"byteLength":12}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3",
              "sparse":{"count":1,"indices":{"bufferView":1,"componentType":5125},"values":{"bufferView":2}}}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(b64(sp)));
        // 5. accessor with no bufferView (spec: zero-initialised) -> rejected
        t("no-bufferView", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0},"targets":[{"POSITION":1}]}]}]}""".formatted(P));
        // 6. bufferView missing "buffer" -> NPE (auto-unboxing)
        t("view-missing-buffer", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"%s"}],
           "bufferViews":[{"byteLength":36}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(P));
        // 7. bufferView.extensions is an array -> ClassCastException
        t("extensions-array", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36,"extensions":[]}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(P));
        // 8. int overflow in byteOffset + byteLength
        t("view-overflow-aioobe", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteOffset":2147483000,"byteLength":1000}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(P));
        t("view-overflow-oom", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteOffset":100,"byteLength":2147483600}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(P));
        // 9. meshopt decompression bomb: 1-byte payload, declared byteLength 2e9
        t("meshopt-bomb", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":1,"uri":"data:application/octet-stream;base64,AA=="}],
           "bufferViews":[{"byteLength":2000000000,"extensions":{"KHR_meshopt_compression":{"buffer":0,"byteLength":1,"byteStride":12,"count":3,"mode":"ATTRIBUTES"}}}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""");
        // 10. deep JSON nesting
        t("deep-nesting", "{\"asset\":{\"version\":\"2.0\"},\"extras\":" + "[".repeat(200_000) + "]".repeat(200_000) + "}");
        // 11. TRIANGLE_STRIP primitive
        t("strip", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0},"mode":5}]}]}""".formatted(P));
        // 12. two meshes (typical scene) through the registry path
        t("two-meshes", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":36,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]},{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(P));
        // 13. single primitive, 4 indices (not a multiple of 3) is accepted
        byte[] pi = new byte[36 + 8]; System.arraycopy(pos, 0, pi, 0, 36);
        t("index-count-not-mult3", """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":44,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":8}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},{"bufferView":1,"componentType":5123,"count":4,"type":"SCALAR"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1}]}]}""".formatted(b64(pi)));
        // 14. float-typed index accessor (invalid) -> reported?
    }
}
