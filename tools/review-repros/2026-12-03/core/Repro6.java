import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.*;
import java.util.*;

public class Repro6 {
    public static void main(String[] a) {
        // Plane in XY (normal +Z) mirrored in U about x=0. Vertices on x=0 are shared (same UV on both halves).
        VertexSchema s = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2).build();
        // 0:(0,0) 1:(0,1) on the mirror line; 2:(1,0) 3:(1,1) right; 4:(-1,0) 5:(-1,1) left
        MeshData m = new MeshData(Topology.TRIANGLES, s, 6,
            new int[] {0,2,1, 1,2,3,   0,1,4, 4,1,5}, List.of());
        var p = m.attribute(AttributeSemantic.POSITION, 0);
        var n = m.attribute(AttributeSemantic.NORMAL, 0);
        var uv = m.attribute(AttributeSemantic.UV, 0);
        float[][] P = {{0,0},{0,1},{1,0},{1,1},{-1,0},{-1,1}};
        float[][] UV = {{0,0},{0,1},{1,0},{1,1},{1,0},{1,1}}; // left half mirrors U
        for (int i = 0; i < 6; i++) { float c=0.8660254f, sn=0.5f; p.set3f(i, c*P[i][0]-sn*P[i][1], sn*P[i][0]+c*P[i][1], 0); n.set3f(i, 0, 0, 1); uv.set2f(i, UV[i][0], UV[i][1]); }
        m = MeshPipeline.run(m, Ops.tangents());
        var t = m.attribute(AttributeSemantic.TANGENT, 0);
        for (int i = 0; i < m.vertexCount(); i++) System.out.printf("[mirror] v%d tangent=(%.2f,%.2f,%.2f) w=%.0f%n", i, t.getFloat(i,0), t.getFloat(i,1), t.getFloat(i,2), t.getFloat(i,3));
    }
}
