import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.*;
import org.dynamisengine.meshforge.ops.optimize.*;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;
import java.util.*;

public class Repro1 {
    static VertexSchema pos() {
        return VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
    }

    static void setPos(MeshData m, float[] p) {
        var v = m.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < m.vertexCount(); i++) v.set3f(i, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]);
    }

    public static void main(String[] args) throws Exception {
        String which = args.length > 0 ? args[0] : "all";
        if (which.equals("all") || which.equals("submeshGap")) submeshGap();
        if (which.equals("all") || which.equals("submeshOverlap")) submeshOverlap();
        if (which.equals("all") || which.equals("normalsSeam")) normalsSeam();
        if (which.equals("all") || which.equals("normalsCube")) normalsCube();
        if (which.equals("all") || which.equals("tangentZeroUv")) tangentZeroUv();
        if (which.equals("all") || which.equals("weldChain")) weldChain();
        if (which.equals("all") || which.equals("weldDegenerate")) weldDegenerate();
        if (which.equals("all") || which.equals("unsigned")) unsigned();
        if (which.equals("all") || which.equals("cone")) cone();
        if (which.equals("all") || which.equals("meshletMaterial")) meshletMaterial();
        if (which.equals("all") || which.equals("tangent3")) tangent3();
    }

    // Two triangles; submesh covers only the first one.
    static void submeshGap() {
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), 6, new int[] {0, 1, 2, 3, 4, 5},
            List.of(new Submesh(0, 3, "a")));
        setPos(m, new float[] {0,0,0, 1,0,0, 0,1,0, 5,0,0, 6,0,0, 5,1,0});
        MeshData out = MeshPipeline.run(m, Ops.optimizeVertexCache());
        System.out.println("[submeshGap] optimizeVertexCache indices=" + Arrays.toString(out.indicesOrNull())
            + " vertexCount=" + out.vertexCount() + " submeshes=" + out.submeshes());

        MeshData m2 = new MeshData(Topology.TRIANGLES, pos(), 6, new int[] {0, 1, 2, 3, 4, 5},
            List.of(new Submesh(0, 3, "a")));
        setPos(m2, new float[] {0,0,0, 1,0,0, 0,1,0, 5,0,0, 6,0,0, 5,1,0});
        MeshData out2 = MeshPipeline.run(m2, Ops.clusterizeMeshlets(64, 64));
        System.out.println("[submeshGap] clusterizeMeshlets indices=" + Arrays.toString(out2.indicesOrNull()));
        // validate passes on the gapped input
        MeshPipeline.run(new MeshData(Topology.TRIANGLES, pos(), 6, new int[] {0,1,2,3,4,5}, List.of(new Submesh(0, 3, "a"))), Ops.validate());
        System.out.println("[submeshGap] ValidateOp accepted the gapped submesh list");
    }

    // Two submeshes share the same index range (e.g. same geometry, two materials/passes)
    static void submeshOverlap() {
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), 3, new int[] {0, 1, 2},
            List.of(new Submesh(0, 3, "a"), new Submesh(0, 3, "b")));
        setPos(m, new float[] {0,0,0, 1,0,0, 0,1,0});
        try {
            MeshPipeline.run(m, Ops.validate());
            System.out.println("[submeshOverlap] ValidateOp accepted overlapping submeshes");
        } catch (IllegalStateException ex) {
            System.out.println("[submeshOverlap] " + ex.getMessage());
        }
        try {
            MeshPipeline.run(m, Ops.optimizeVertexCache());
            System.out.println("[submeshOverlap] optimizeVertexCache OK");
        } catch (Throwable t) {
            System.out.println("[submeshOverlap] optimizeVertexCache threw " + t);
        }
    }

    // A ridge with split vertices along the crest (UV seam). Smooth normals should agree on both copies.
    static void normalsSeam() {
        VertexSchema s = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2).build();
        // left slope: verts 0,1 (crest) 2,3 (base); right slope: verts 4,5 (crest copies), 6,7 (base)
        float[] p = {
            0,1,0,  0,1,1,  -1,0,0, -1,0,1,
            0,1,0,  0,1,1,   1,0,0,  1,0,1
        };
        int[] idx = {0, 1, 2, 2, 1, 3,   4, 6, 5, 5, 6, 7};
        MeshData m = new MeshData(Topology.TRIANGLES, s, 8, idx, List.of(new Submesh(0, idx.length, "m")));
        setPos(m, p);
        var uv = m.attribute(AttributeSemantic.UV, 0);
        uv.set2f(0, 0, 0); uv.set2f(1, 0, 1); uv.set2f(2, 1, 0); uv.set2f(3, 1, 1);
        uv.set2f(4, 5, 0); uv.set2f(5, 5, 1); uv.set2f(6, 6, 0); uv.set2f(7, 6, 1);
        MeshData out = Pipelines.realtime(m);
        var n = out.attribute(AttributeSemantic.NORMAL, 0);
        var op = out.attribute(AttributeSemantic.POSITION, 0);
        for (int v = 0; v < out.vertexCount(); v++) {
            if (op.getFloat(v, 1) == 1f) {
                System.out.printf("[normalsSeam] crest vertex %d pos=(%.0f,%.0f,%.0f) normal=(%.3f,%.3f,%.3f)%n", v,
                    op.getFloat(v,0), op.getFloat(v,1), op.getFloat(v,2), n.getFloat(v,0), n.getFloat(v,1), n.getFloat(v,2));
            }
        }
    }

    static void normalsCube() {
        MeshData cube = Meshes.cube(1f);
        MeshData out = MeshPipeline.run(cube, Ops.normals(60f));
        var n = out.attribute(AttributeSemantic.NORMAL, 0);
        for (int v = 0; v < 2; v++) {
            System.out.printf("[normalsCube] normals(60) corner %d normal=(%.3f,%.3f,%.3f)%n", v,
                n.getFloat(v,0), n.getFloat(v,1), n.getFloat(v,2));
        }
    }

    // Mesh has UV0 but all zeros (common placeholder). Tangent fallback (1,0,0) is not orthogonalised.
    static void tangentZeroUv() {
        VertexSchema s = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2).build();
        // triangle in the YZ plane -> normal +X
        MeshData m = new MeshData(Topology.TRIANGLES, s, 3, new int[] {0, 1, 2}, List.of(new Submesh(0, 3, "m")));
        setPos(m, new float[] {0,0,0, 0,1,0, 0,0,1});
        MeshData out = Pipelines.realtime(m);
        var n = out.attribute(AttributeSemantic.NORMAL, 0);
        var t = out.attribute(AttributeSemantic.TANGENT, 0);
        System.out.printf("[tangentZeroUv] n=(%.2f,%.2f,%.2f) t=(%.2f,%.2f,%.2f,%.0f)%n",
            n.getFloat(0,0), n.getFloat(0,1), n.getFloat(0,2), t.getFloat(0,0), t.getFloat(0,1), t.getFloat(0,2), t.getFloat(0,3));
        try {
            MeshPipeline.run(out, Ops.validate());
            System.out.println("[tangentZeroUv] validate OK");
        } catch (Throwable e) {
            System.out.println("[tangentZeroUv] validate on realtime() output threw: " + e.getMessage());
        }
    }

    // eps=0.01, 11 vertices 0.009 apart along X; all get chained into one vertex though ends are 0.09 apart.
    static void weldChain() {
        int n = 11;
        float[] p = new float[(n + 2) * 3];
        for (int i = 0; i < n; i++) { p[i * 3] = i * 0.009f; }
        p[n * 3 + 1] = 1f; p[(n + 1) * 3 + 2] = 1f;
        int[] idx = new int[n * 3];
        for (int i = 0; i < n; i++) { idx[i * 3] = i; idx[i * 3 + 1] = n; idx[i * 3 + 2] = n + 1; }
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), n + 2, idx, List.of());
        setPos(m, p);
        MeshData out = MeshPipeline.run(m, Ops.weld(0.01f));
        System.out.println("[weldChain] weld(0.01) on 11 verts spaced 0.009 (span 0.09): vertexCount "
            + (n + 2) + " -> " + out.vertexCount() + ", indices=" + Arrays.toString(out.indicesOrNull()));
    }

    // Sliver triangle whose short edge is < weld eps survives removeDegenerates (runs first) and is index-degenerate after weld.
    static void weldDegenerate() {
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), 4, new int[] {0, 1, 2, 0, 2, 3},
            List.of(new Submesh(0, 6, "m")));
        setPos(m, new float[] {0,0,0, 5e-7f,0,0, 0,1,0, -1,0,0});
        MeshData out = Pipelines.realtime(m);
        System.out.println("[weldDegenerate] realtime() indices=" + Arrays.toString(out.indicesOrNull()));
    }

    static void unsigned() {
        VertexSchema s = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.COLOR, 0, VertexFormat.U8x4)
            .add(AttributeSemantic.JOINTS, 0, VertexFormat.U16x4).build();
        MeshData m = new MeshData(s, 1);
        m.attribute(AttributeSemantic.COLOR, 0).setInt(0, 0, 200);
        m.attribute(AttributeSemantic.JOINTS, 0).setInt(0, 0, 40000);
        System.out.println("[unsigned] U8x4 setInt(200) -> getInt=" + m.attribute(AttributeSemantic.COLOR, 0).getInt(0, 0)
            + " getFloat=" + m.attribute(AttributeSemantic.COLOR, 0).getFloat(0, 0)
            + "; U16x4 setInt(40000) -> getInt=" + m.attribute(AttributeSemantic.JOINTS, 0).getInt(0, 0));
        VertexSchema h = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, 0, VertexFormat.F16x2).build();
        MeshData hm = new MeshData(h, 1);
        hm.attribute(AttributeSemantic.UV, 0).set2f(0, 0.5f, 0.75f);
        System.out.println("[unsigned] F16x2 set2f(0.5,0.75) -> getFloat=" + hm.attribute(AttributeSemantic.UV, 0).getFloat(0, 0)
            + "," + hm.attribute(AttributeSemantic.UV, 0).getFloat(0, 1));
    }

    static void cone() {
        // flat 2x2 quad grid in XY plane facing +Z
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), 4, new int[] {0, 1, 2, 2, 1, 3}, List.of());
        setPos(m, new float[] {0,0,0, 1,0,0, 0,1,0, 1,1,0});
        List<Meshlet> ms = MeshletClusters.buildMeshlets(m, m.indicesOrNull(), 64, 64);
        Meshlet ml = ms.get(0);
        System.out.printf("[cone] flat meshlet axis=(%.2f,%.2f,%.2f) coneCutoffCos=%.4f%n", ml.coneAxisX(), ml.coneAxisY(), ml.coneAxisZ(), ml.coneCutoffCos());
        float vx = 0.1f, vy = 0f, vz = 1f; float len = (float) Math.sqrt(vx*vx+vy*vy+vz*vz);
        float dot = (vx*ml.coneAxisX() + vy*ml.coneAxisY() + vz*ml.coneAxisZ()) / len;
        System.out.printf("[cone] demo MeshletStats test for front-facing view dir (0.1,0,1): dot=%.4f < cutoff -> rejected=%b%n", dot, dot < ml.coneCutoffCos());
        // a cluster wrapping > 90 deg: tetra-like fan
        MeshData t = new MeshData(Topology.TRIANGLES, pos(), 4, new int[] {0, 1, 2, 0, 2, 3, 0, 3, 1}, List.of());
        setPos(t, new float[] {0,0,1, 1,0,0, -0.5f,0.87f,0, -0.5f,-0.87f,0});
        Meshlet tm = MeshletClusters.buildMeshlets(t, t.indicesOrNull(), 64, 64).get(0);
        System.out.printf("[cone] wide meshlet axis=(%.2f,%.2f,%.2f) coneCutoffCos=%.4f%n", tm.coneAxisX(), tm.coneAxisY(), tm.coneAxisZ(), tm.coneCutoffCos());
    }

    // Packer path: buildMeshlets runs over the whole index buffer, ignoring submesh boundaries.
    static void meshletMaterial() {
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), 6, new int[] {0, 1, 2, 3, 4, 5},
            List.of(new Submesh(0, 3, "matA"), new Submesh(3, 3, "matB")));
        setPos(m, new float[] {0,0,0, 1,0,0, 0,1,0, 5,0,0, 6,0,0, 5,1,0});
        List<Meshlet> ms = MeshletClusters.buildMeshlets(m, m.indicesOrNull(), 64, 124);
        System.out.println("[meshletMaterial] 2 submeshes -> " + ms.size() + " meshlet(s); meshlet0 tris=" + ms.get(0).triangleCount());
    }

    static void tangent3() {
        VertexSchema s = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.TANGENT, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2).build();
        MeshData m = new MeshData(Topology.TRIANGLES, s, 3, new int[] {0, 1, 2}, List.of());
        try {
            MeshPipeline.run(m, Ops.tangents());
            System.out.println("[tangent3] ok");
        } catch (Throwable e) {
            System.out.println("[tangent3] tangents() with F32x3 TANGENT threw " + e);
        }
    }
}
