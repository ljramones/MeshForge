import org.dynamisengine.meshforge.loader.*;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import java.nio.*;
import java.nio.file.*;
import java.util.Base64;
public class MergeRepro {
    public static void main(String[] a) throws Exception {
        ByteBuffer bb = ByteBuffer.allocate(36 + 12 + 48).order(ByteOrder.LITTLE_ENDIAN);
        for (float f : new float[]{0,0,0, 1,0,0, 0,1,0}) bb.putFloat(f);
        for (int i = 0; i < 12; i++) bb.put((byte) 0);              // JOINTS_0 u8x4
        for (int i = 0; i < 3; i++) { bb.putFloat(1); bb.putFloat(0); bb.putFloat(0); bb.putFloat(0); } // WEIGHTS_0
        String uri = "data:application/octet-stream;base64," + Base64.getEncoder().encodeToString(bb.array());
        String json = """
          {"asset":{"version":"2.0"},"buffers":[{"byteLength":96,"uri":"%s"}],
           "bufferViews":[{"buffer":0,"byteLength":36},{"buffer":0,"byteOffset":36,"byteLength":12},{"buffer":0,"byteOffset":48,"byteLength":48}],
           "accessors":[{"bufferView":0,"componentType":5126,"count":3,"type":"VEC3"},
                        {"bufferView":1,"componentType":5121,"count":3,"type":"VEC4"},
                        {"bufferView":2,"componentType":5126,"count":3,"type":"VEC4"}],
           "skins":[{"joints":[0]}],"nodes":[{"mesh":0,"skin":0}],
           "meshes":[{"primitives":[{"attributes":{"POSITION":0,"JOINTS_0":1,"WEIGHTS_0":2}},{"attributes":{"POSITION":0}}]}]}""".formatted(uri);
        Path f = Files.writeString(Path.of(a[0]).resolve("merge.gltf"), json);
        var m = new GltfMeshLoader().load(f, MeshLoadOptions.defaults());
        var w = m.attribute(AttributeSemantic.WEIGHTS, 0);
        System.out.println("verts=" + m.vertexCount() + " prim0 v0 weights=(" + w.getFloat(0,0) + "," + w.getFloat(0,1) + ") prim1 v3 weights=(" + w.getFloat(3,0) + "," + w.getFloat(3,1) + "," + w.getFloat(3,2) + "," + w.getFloat(3,3) + ")");
    }
}
