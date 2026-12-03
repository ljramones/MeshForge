import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.*;
import org.dynamisengine.meshforge.ops.optimize.*;
import java.util.*;

public class Repro2 {
    static VertexSchema pos() {
        return VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
    }

    // grid of (n+1)^2 vertices, 2n^2 triangles, offset by `offset`, spacing `step`
    static MeshData grid(int n, float offset, float step, List<Submesh> subs) {
        int vc = (n + 1) * (n + 1);
        int[] idx = new int[n * n * 6];
        int k = 0;
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int a = y * (n + 1) + x, b = a + 1, c = a + (n + 1), d = c + 1;
            idx[k++] = a; idx[k++] = b; idx[k++] = c;
            idx[k++] = c; idx[k++] = b; idx[k++] = d;
        }
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), vc, idx, subs == null ? List.of(new Submesh(0, idx.length, "m")) : subs);
        var p = m.attribute(AttributeSemantic.POSITION, 0);
        for (int y = 0; y <= n; y++) for (int x = 0; x <= n; x++) p.set3f(y * (n + 1) + x, offset + x * step, offset + y * step, 0);
        return m;
    }

    static long time(Runnable r) { long t = System.nanoTime(); r.run(); return (System.nanoTime() - t) / 1_000_000; }

    public static void main(String[] args) {
        String which = args.length > 0 ? args[0] : "all";
        if (which.equals("all") || which.equals("weld")) {
            for (int warm = 0; warm < 2; warm++) {
                for (int n : new int[] {100, 200}) {
                    MeshData near = grid(n, 1f, 0.001f, null);
                    MeshData far = grid(n, 3000f, 0.25f, null); // 3000..3050 units; coords/1e-6 overflow int
                    long tNear = time(() -> MeshPipeline.run(near, Ops.weld(1e-6f)));
                    long tFar = time(() -> MeshPipeline.run(far, Ops.weld(1e-6f)));
                    if (warm == 1) System.out.printf("[weld] verts=%d  coords~1: %d ms   coords~3000: %d ms%n", near.vertexCount(), tNear, tFar);
                }
            }
        }
        if (which.equals("nonfiniteWeld")) {
            for (float value : new float[]{Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
                MeshData m = grid(245, 1, .001f, null);
                m.attribute(AttributeSemantic.POSITION,0).set3f(0,value,0,0);
                long ms = time(() -> MeshPipeline.run(m, Ops.weld(1e-6f)));
                System.out.printf("[standalone weld] vertices=%d value=%s elapsed=%d ms%n", m.vertexCount(), value, ms);
            }
        }
        if (which.equals("all") || which.equals("cluster")) {
            for (int n : new int[] {50, 100, 200}) {
                MeshData m = grid(n, 0f, 1f, List.of());
                int tris = m.indicesOrNull().length / 3;
                long t = time(() -> MeshPipeline.run(m, Ops.clusterizeMeshlets(64, 124)));
                System.out.printf("[cluster] tris=%d clusterizeMeshlets: %d ms%n", tris, t);
            }
        }
        if (which.equals("all") || which.equals("vcache")) {
            int n = 300; // 90601 verts, 180000 tris
            MeshData one = grid(n, 0f, 1f, null);
            int idxLen = one.indicesOrNull().length;
            int subCount = 600;
            int per = (idxLen / 3 / subCount) * 3;
            List<Submesh> subs = new ArrayList<>();
            for (int s = 0; s < subCount; s++) {
                int first = s * per;
                int count = (s == subCount - 1) ? idxLen - first : per;
                subs.add(new Submesh(first, count, "m" + s));
            }
            MeshData many = grid(n, 0f, 1f, subs);
            time(() -> MeshPipeline.run(grid(n, 0f, 1f, null), Ops.optimizeVertexCache()));
            long t1 = time(() -> MeshPipeline.run(one, Ops.optimizeVertexCache()));
            long t2 = time(() -> MeshPipeline.run(many, Ops.optimizeVertexCache()));
            System.out.printf("[vcache] verts=%d tris=%d: 1 submesh %d ms, %d submeshes %d ms%n", one.vertexCount(), idxLen / 3, t1, subCount, t2);
        }
    }
}
