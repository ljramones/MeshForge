import org.dynamisengine.meshforge.loader.*;
import java.io.ByteArrayOutputStream;
import java.nio.file.*;
import java.util.Base64;
public class MeshoptRepro {
    static Path dir;
    static String b64(byte[] b) { return "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(b); }
    static void t(String label, String json) {
        try {
            Path f = Files.writeString(dir.resolve(label + ".gltf"), json);
            var m = new GltfMeshLoader().load(f, MeshLoadOptions.defaults());
            var p = m.attribute(org.dynamisengine.meshforge.core.attr.AttributeSemantic.POSITION, 0);
            System.out.println(label + ": OK verts=" + m.vertexCount() + " v1=(" + p.getFloat(1,0) + "," + p.getFloat(1,1) + "," + p.getFloat(1,2) + ")");
        } catch (Throwable e) { System.out.println(label + ": THROWS " + e.getClass().getName() + ": " + e.getMessage()); }
    }
    // Spec-conformant meshopt ATTRIBUTES (vertex codec v0, header 0xA0) stream for 3 float3 vertices
    // (0,0,0),(1,0,0),(0,1,0): per byte-column a 1-byte group header (bitslog2: 0=zero group, 3=16 raw bytes),
    // zigzag-delta bytes, then a 32-byte tail whose last 12 bytes are the baseline (first) vertex.
    static byte[] realMeshoptVertexStream() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(0xA0);
        int[][] cols = new int[12][];
        cols[2] = new int[]{0x00, 0xFF, 0xFF};
        cols[3] = new int[]{0x00, 0x7E, 0x7D};
        cols[6] = new int[]{0x00, 0x00, 0xFF};
        cols[7] = new int[]{0x00, 0x00, 0x7E};
        for (int k = 0; k < 12; k++) {
            if (cols[k] == null) { o.write(0x00); continue; }
            o.write(0x03);
            byte[] g = new byte[16];
            for (int i = 0; i < cols[k].length; i++) g[i] = (byte) cols[k][i];
            o.writeBytes(g);
        }
        o.writeBytes(new byte[32]);
        return o.toByteArray();
    }
    public static void main(String[] a) throws Exception {
        dir = Path.of(a[0]);
        byte[] real = realMeshoptVertexStream();
        String ext = """
          {"buffer":0,"byteLength":%d,"byteStride":12,"count":3,"mode":"ATTRIBUTES"}""".formatted(real.length);
        // gltfpack-style: EXT_ name, fallback buffer without uri, filter omitted (NONE is the default)
        t("EXT_meshopt-real-stream", """
          {"asset":{"version":"2.0"},"extensionsUsed":["EXT_meshopt_compression"],"extensionsRequired":["EXT_meshopt_compression"],
           "buffers":[{"byteLength":%d,"uri":"%s"},{"byteLength":36,"extensions":{"EXT_meshopt_compression":{"fallback":true}}}],
           "bufferViews":[{"buffer":1,"byteLength":36,"byteStride":12,"extensions":{"EXT_meshopt_compression":%s}}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(real.length, b64(real), ext));
        // Same real stream under the KHR_ name the loader recognises, filter omitted
        t("KHR_meshopt-real-stream-nofilter", """
          {"asset":{"version":"2.0"},
           "buffers":[{"byteLength":%d,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36,"byteStride":12,"extensions":{"KHR_meshopt_compression":%s}}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(real.length, b64(real), ext));
        String extF = ext.replace("\"mode\"", "\"filter\":\"NONE\",\"mode\"");
        t("KHR_meshopt-real-stream-filterNONE", """
          {"asset":{"version":"2.0"},
           "buffers":[{"byteLength":%d,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36,"byteStride":12,"extensions":{"KHR_meshopt_compression":%s}}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}""".formatted(real.length, b64(real), extF));
        // Exercise the retired decoder cases at the supported glTF import boundary.
        for (String[] mf : new String[][]{{"INDICES","NONE"},{"ATTRIBUTES","QUATERNION"},
                {"ATTRIBUTES","EXPONENTIAL"},{"ATTRIBUTES","OCTAHEDRAL"}}) {
            String label = mf[0] + "-" + mf[1];
            t(label, compressedView(extF.replace("ATTRIBUTES", mf[0]).replace("NONE", mf[1]), real));
        }
        t("octa-64", compressedView(extF.replace("NONE","OCTAHEDRAL"), new byte[64]));
        t("octa-32", compressedView(extF.replace("NONE","OCTAHEDRAL"), new byte[32]));
    }

    private static String compressedView(String extension, byte[] input) {
        return """
            {"buffers":[{"byteLength":%d,"uri":"%s"}],
             "bufferViews":[{"byteLength":36,"extensions":{"KHR_meshopt_compression":%s}}],
             "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"}],
             "meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]}
            """.formatted(input.length, b64(input), extension);
    }
}
