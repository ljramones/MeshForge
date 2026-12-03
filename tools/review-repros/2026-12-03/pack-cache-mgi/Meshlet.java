import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import java.util.List;

public class Meshlet {
    public static void main(String[] a) {
        VertexSchema s = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        MeshData m = new MeshData(Topology.TRIANGLES, s, 6, new int[]{0, 1, 2, 1, 2, 3, 2, 3, 4, 3, 4, 5},
            List.of(new Submesh(0, 6, "metal"), new Submesh(6, 6, "glass")));
        for (int i = 0; i < 6; i++) m.attribute(AttributeSemantic.POSITION, 0).set3f(i, i, i % 2, 0);
        PackedMesh p = MeshPacker.pack(m, PackSpec.realtimeWithMeshlets());
        System.out.println("submeshes=" + p.submeshes());
        for (int i = 0; i < p.meshletsOrNull().meshletCount(); i++) {
            var ml = p.meshletsOrNull().meshlet(i);
            System.out.println("meshlet " + i + ": firstIndex=" + ml.firstIndex() + " indexCount=" + ml.indexCount()
                + " submesh=" + ml.submeshIndex() + " u8 indices=" + ml.triangles().length);
        }
        m.clusterMeshlets(3,1);
        var stored = m.meshletPartitionOrNull();
        var reused = MeshPacker.pack(m, PackSpec.realtimeWithMeshlets()).meshletsOrNull();
        System.out.println("op meshlets=" + stored.meshlets().size() + ", packed=" + reused.meshletCount()
            + ", same descriptor=" + (stored.meshlets().getFirst() == reused.meshlet(0)));
    }
}
