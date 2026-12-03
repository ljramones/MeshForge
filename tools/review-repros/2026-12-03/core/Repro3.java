import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.*;
import java.util.*;

public class Repro3 {
    static void setPos(MeshData m, float[] p) {
        var v = m.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < m.vertexCount(); i++) v.set3f(i, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]);
    }

    static void dump(String label, MeshData out) {
        var n = out.attribute(AttributeSemantic.NORMAL, 0);
        var op = out.attribute(AttributeSemantic.POSITION, 0);
        StringBuilder sb = new StringBuilder("[" + label + "] crest normals:");
        for (int v = 0; v < out.vertexCount(); v++) {
            if (Math.abs(op.getFloat(v, 1) - 0.2f) < 1e-6f && op.getFloat(v, 2) == 0f) {
                sb.append(String.format(" v%d=(%.3f,%.3f,%.3f)", v, n.getFloat(v, 0), n.getFloat(v, 1), n.getFloat(v, 2)));
            }
        }
        System.out.println(sb);
    }

    public static void main(String[] args) {
        // Gentle ridge (~23 deg dihedral, well under the 60 deg threshold) along Z at x=0.
        float[] p = {
            0, 0.2f, 0,  0, 0.2f, 1,  -1, 0, 0,  -1, 0, 1,
            0, 0.2f, 0,  0, 0.2f, 1,   1, 0, 0,   1, 0, 1
        };
        int[] idx = {0, 2, 1, 1, 2, 3,   4, 5, 6, 5, 7, 6};

        // (a) position-only: weld merges crest copies -> smooth
        VertexSchema ps = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        MeshData a = new MeshData(Topology.TRIANGLES, ps, 8, idx, List.of(new Submesh(0, idx.length, "m")));
        setPos(a, p);
        dump("no UV seam, realtime()", Pipelines.realtime(a));

        // (b) same geometry, UV seam on the crest: crest vertices stay split -> faceted
        VertexSchema s = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2).build();
        MeshData b = new MeshData(Topology.TRIANGLES, s, 8, idx, List.of(new Submesh(0, idx.length, "m")));
        setPos(b, p);
        var uv = b.attribute(AttributeSemantic.UV, 0);
        uv.set2f(0, 0, 0); uv.set2f(1, 0, 1); uv.set2f(2, 1, 0); uv.set2f(3, 1, 1);
        uv.set2f(4, 5, 0); uv.set2f(5, 5, 1); uv.set2f(6, 6, 0); uv.set2f(7, 6, 1);
        dump("UV seam on crest, realtime()", Pipelines.realtime(b));
    }
}
