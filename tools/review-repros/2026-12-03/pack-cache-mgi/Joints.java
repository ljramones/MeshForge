import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import java.util.List;

public class Joints {
    public static void main(String[] args) {
        MeshData mesh = new MeshData(Topology.TRIANGLES, VertexSchema.standardSkinned(), 3, new int[]{0,1,2}, List.of());
        var joints = new AttributeKey(AttributeSemantic.JOINTS, 0);
        var weights = new AttributeKey(AttributeSemantic.WEIGHTS, 0);
        var uv = new AttributeKey(AttributeSemantic.UV, 0);
        mesh.attribute(joints).setInt(0, 0, 300);
        mesh.attribute(weights).set4f(0, .5f, .25f, .25f, 0);
        for (float u : new float[]{.5f, 7.3215f}) {
            mesh.attribute(uv).set2f(0, u, 1);
            var pack = MeshPacker.pack(mesh, PackSpec.realtime());
            var bytes = pack.vertexBuffer();
            int weightOffset = pack.layout().entry(weights).offsetBytes();
            int sum = 0;
            for (int c = 0; c < 4; c++) sum += Byte.toUnsignedInt(bytes.get(weightOffset + c));
            var joint = pack.layout().entry(joints);
            System.out.printf("u=%s -> %s, joint 300 -> %s (%d), weight sum=%d%n", u,
                pack.layout().entry(uv).format(), joint.format(), Short.toUnsignedInt(bytes.getShort(joint.offsetBytes())), sum);
        }
    }
}
