import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import java.util.List;
public class Joints {
    public static void main(String[] a) {
        MeshData m = new MeshData(Topology.TRIANGLES, VertexSchema.standardSkinned(), 3, new int[]{0,1,2}, List.of());
        m.attribute(AttributeSemantic.JOINTS, 0).setInt(0, 0, 300);
        m.attribute(AttributeSemantic.WEIGHTS, 0).set4f(0, 1, 0, 0, 0);
        try { MeshPacker.pack(m, PackSpec.realtime()); System.out.println("ok"); }
        catch (Throwable t) { System.out.println("realtime pack, joint 300 -> " + t); }
    }
}
