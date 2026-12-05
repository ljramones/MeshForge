import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.*;
import java.util.*;

public class Repro5 {
    static MeshData make(int[] idx, List<Submesh> subs) {
        VertexSchema s = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        MeshData m = new MeshData(Topology.TRIANGLES, s, 6, idx, subs);
        var p = m.attribute(AttributeSemantic.POSITION, 0);
        float[] xyz = {0,0,0, 1,0,0, 0,1,0, 5,0,0, 6,0,0, 5,1,0};
        for (int i = 0; i < 6; i++) p.set3f(i, xyz[i*3], xyz[i*3+1], xyz[i*3+2]);
        return m;
    }
    public static void main(String[] a) {
        // submesh covers tris 0 and 1 (tri 1 degenerate); tri 2 (3,4,5) lies outside any submesh
        MeshData m = make(new int[] {0,1,2, 0,0,1, 3,4,5}, List.of(new Submesh(0, 6, "a")));
        m = MeshPipeline.run(m, Ops.removeDegenerates());
        System.out.println("[gap] removeDegenerates -> " + Arrays.toString(m.indicesOrNull()));
        MeshData m2 = make(new int[] {0,1,2, 3,4,5}, List.of(new Submesh(0, 3, "a")));
        m2 = MeshPipeline.run(m2, Ops.optimizeMeshletOrder(64, 64));
        System.out.println("[gap] optimizeMeshletOrder -> " + Arrays.toString(m2.indicesOrNull()));
    }
}
