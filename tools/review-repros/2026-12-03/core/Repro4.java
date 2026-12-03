import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.*;
import org.dynamisengine.meshforge.ops.optimize.*;
import java.util.*;

public class Repro4 {
    static VertexSchema pos() {
        return VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
    }

    static MeshData quadWithDegenerate(boolean duplicateVertex) {
        int vc = duplicateVertex ? 5 : 4;
        MeshData m = new MeshData(Topology.TRIANGLES, pos(), vc, new int[] {0, 1, 2, 2, 1, 3, 0, 0, 1},
            List.of(new Submesh(0, 9, "m")));
        var p = m.attribute(AttributeSemantic.POSITION, 0);
        p.set3f(0, 0, 0, 0); p.set3f(1, 1, 0, 0); p.set3f(2, 0, 1, 0); p.set3f(3, 1, 1, 0);
        if (duplicateVertex) { p.set3f(4, 0, 0, 0); m.setIndices(new int[] {4, 1, 2, 2, 1, 3, 0, 0, 1}); }
        return m;
    }

    public static void main(String[] args) {
        for (boolean dup : new boolean[] {false, true}) {
            MeshData in = quadWithDegenerate(dup);
            MeshData out = Pipelines.realtime(in);
            System.out.printf("[mutation] weldFindsDuplicates=%b: same instance returned=%b, caller's input now has NORMAL=%b, input indices=%s%n",
                dup, out == in, in.has(AttributeSemantic.NORMAL, 0), Arrays.toString(in.indicesOrNull()));
        }

        // ACMR bookkeeping cost inside OptimizeVertexCacheOp.apply
        int n = 300;
        int[] idx = new int[n * n * 6];
        int k = 0;
        for (int y = 0; y < n; y++) for (int x = 0; x < n; x++) {
            int a = y * (n + 1) + x, b = a + 1, c = a + (n + 1), d = c + 1;
            idx[k++] = a; idx[k++] = b; idx[k++] = c; idx[k++] = c; idx[k++] = b; idx[k++] = d;
        }
        for (int w = 0; w < 3; w++) {
            long t0 = System.nanoTime();
            OptimizeVertexCacheOp.optimizeOrder(idx, (n + 1) * (n + 1), 32);
            long t1 = System.nanoTime();
            CacheMetrics.acmr(idx, 32); CacheMetrics.acmr(idx, 32);
            long t2 = System.nanoTime();
            if (w == 2) System.out.printf("[vcache] 180k tris: optimizeOrder %d ms, the two ACMR diagnostics apply() also runs: %d ms%n",
                (t1 - t0) / 1_000_000, (t2 - t1) / 1_000_000);
        }
    }
}
