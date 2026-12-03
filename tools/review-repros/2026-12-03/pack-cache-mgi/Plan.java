import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.packer.*;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import java.util.List;

public class Plan {
    public static void main(String[] a) {
        VertexSchema s = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        MeshData m = new MeshData(Topology.TRIANGLES, s, 4, new int[]{0, 1, 2, 0, 2, 3}, List.of(new Submesh(0, 6, "a")));
        RuntimePackPlan plan = RuntimeMeshPacker.buildRuntimePlan(m, PackSpec.realtime());
        m.setIndices(new int[]{0, 1, 2});
        m.setSubmeshes(List.of(new Submesh(0, 3, "a")));
        m.attribute(AttributeSemantic.POSITION, 0).set3f(0, 9, 9, 9);
        RuntimePackWorkspace ws = new RuntimePackWorkspace();
        RuntimeMeshPacker.packPlannedInto(plan, ws);
        System.out.println("after mesh edit: plan packs indexCount=" + ws.indexCount() + " (mesh has " + m.indicesOrNull().length
            + "), submesh0.count=" + ws.submeshIndexCount(0) + ", pos0.x=" + ws.vertexBuffer().getFloat(0));
    }
}
