import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.optimize.CacheMetrics;
import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.dynamisengine.meshforge.ops.optimize.OptimizeVertexCacheOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.meshoptimizer.MeshoptMeshlet;
import org.lwjgl.util.meshoptimizer.MeshoptOverdrawStatistics;
import org.lwjgl.util.meshoptimizer.MeshoptVertexCacheStatistics;
import org.lwjgl.util.meshoptimizer.MeshoptVertexFetchStatistics;
import static org.lwjgl.util.meshoptimizer.MeshOptimizer.*;

/** Rough side-by-side of MeshForge and meshoptimizer on the same meshes. Not JMH: median of N runs after warmup. */
public class Compare {
    static final int WARM = Integer.getInteger("meshopt.warmups", 3);
    static final int RUNS = 7, MAX_V = 64, MAX_T = 124;

    interface Job { void run() throws Exception; }

    static double medianMs(Job job) throws Exception {
        return medianMs(() -> {}, job);
    }

    static double medianMs(Job setup, Job job) throws Exception {
        for (int i = 0; i < WARM; i++) { setup.run(); job.run(); }
        double[] t = new double[RUNS];
        for (int i = 0; i < RUNS; i++) {
            setup.run();
            long s = System.nanoTime();
            job.run();
            t[i] = (System.nanoTime() - s) / 1e6;
        }
        Arrays.sort(t);
        return t[RUNS / 2];
    }

    static IntBuffer ib(int[] a) { return MemoryUtil.memAllocInt(a.length).put(a).flip(); }
    static FloatBuffer fb(float[] a) { return MemoryUtil.memAllocFloat(a.length).put(a).flip(); }

    /** meshoptimizer analyzers on (indices, positions). vertex size for fetch = 32 bytes (pos+normal+uv-ish). */
    static String analyze(int[] idx, float[] pos, int vc) {
        IntBuffer i = ib(idx);
        FloatBuffer p = fb(pos);
        try (var vcs = MeshoptVertexCacheStatistics.calloc();
             var vfs = MeshoptVertexFetchStatistics.calloc();
             var ods = MeshoptOverdrawStatistics.calloc()) {
            meshopt_analyzeVertexCache(i, vc, 16, 0, 0, vcs);
            meshopt_analyzeVertexFetch(i, vc, 32, vfs);
            meshopt_analyzeOverdraw(i, p, vc, 12, ods);
            return String.format("acmr(fifo16)=%.3f atvr=%.3f  mfAcmr(lru32)=%.3f  overfetch=%.3f  overdraw=%.3f",
                vcs.acmr(), vcs.atvr(), CacheMetrics.acmr(idx, 32), vfs.overfetch(), ods.overdraw());
        } finally {
            MemoryUtil.memFree(i);
            MemoryUtil.memFree(p);
        }
    }

    static float[] positions(MeshData m) {
        float[] raw = m.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
        return Arrays.copyOf(raw, m.vertexCount() * 3);
    }

    /** meshoptimizer pipeline: vertex cache (per submesh range) -> overdraw (optional) -> vertex fetch remap. */
    record MoResult(int[] idx, float[] pos, int vc) {}

    static MoResult meshopt(int[] src, float[] pos, int vc, List<Submesh> subs, boolean overdraw) {
        int[] out = src.clone();
        List<int[]> ranges = subs.isEmpty() ? List.of(new int[] {0, src.length})
            : subs.stream().map(s -> new int[] {s.firstIndex(), s.indexCount()}).toList();
        FloatBuffer p = fb(pos);
        for (int[] r : ranges) {
            IntBuffer in = MemoryUtil.memAllocInt(r[1]).put(src, r[0], r[1]).flip();
            IntBuffer dst = MemoryUtil.memAllocInt(r[1]);
            meshopt_optimizeVertexCache(dst, in, vc);
            if (overdraw) {
                IntBuffer dst2 = MemoryUtil.memAllocInt(r[1]);
                meshopt_optimizeOverdraw(dst2, dst, p, vc, 12, 1.05f);
                MemoryUtil.memFree(dst);
                dst = dst2;
            }
            dst.get(0, out, r[0], r[1]);
            MemoryUtil.memFree(in);
            MemoryUtil.memFree(dst);
        }
        MemoryUtil.memFree(p);
        IntBuffer all = ib(out);
        IntBuffer remap = MemoryUtil.memAllocInt(vc);
        int unique = (int) meshopt_optimizeVertexFetchRemap(remap, all);
        int[] rm = new int[vc];
        remap.get(0, rm);
        MemoryUtil.memFree(all);
        MemoryUtil.memFree(remap);
        float[] np = new float[unique * 3];
        for (int v = 0; v < vc; v++) {
            int n = rm[v];
            if (n >= 0 && n < unique) System.arraycopy(pos, v * 3, np, n * 3, 3);
        }
        int[] ni = new int[out.length];
        for (int k = 0; k < out.length; k++) ni[k] = rm[out[k]];
        return new MoResult(ni, np, unique);
    }

    static String mfMeshlets(MeshData m) {
        List<Meshlet> ms = MeshletClusters.buildMeshlets(m, m.indicesOrNull(), MAX_V, MAX_T);
        double tris = ms.stream().mapToInt(Meshlet::triangleCount).average().orElse(0);
        double verts = ms.stream().mapToInt(Meshlet::uniqueVertexCount).average().orElse(0);
        return String.format("count=%d avgTris=%.1f/%d avgVerts=%.1f/%d", ms.size(), tris, MAX_T, verts, MAX_V);
    }

    static String moMeshlets(int[] idx, float[] pos, int vc) {
        long bound = meshopt_buildMeshletsBound(idx.length, MAX_V, MAX_T);
        MeshoptMeshlet.Buffer mb = MeshoptMeshlet.calloc((int) bound);
        IntBuffer mv = MemoryUtil.memAllocInt((int) (bound * MAX_V));
        ByteBuffer mt = MemoryUtil.memAlloc((int) (bound * MAX_T * 3));
        IntBuffer i = ib(idx);
        FloatBuffer p = fb(pos);
        long n = meshopt_buildMeshlets(mb, mv, mt, i, p, vc, 12, MAX_V, MAX_T, 0.0f);
        double tris = 0, verts = 0;
        for (int k = 0; k < n; k++) { tris += mb.get(k).triangle_count(); verts += mb.get(k).vertex_count(); }
        MemoryUtil.memFree(mv); MemoryUtil.memFree(mt); MemoryUtil.memFree(i); MemoryUtil.memFree(p); mb.free();
        return String.format("count=%d avgTris=%.1f/%d avgVerts=%.1f/%d", n, tris / n, MAX_T, verts / n, MAX_V);
    }

    public static void main(String[] args) throws Exception {
        for (String file : args) {
            MeshData src = MeshLoaders.defaults().load(Path.of(file));
            int[] idx = src.indicesOrNull();
            int vc = src.vertexCount();
            float[] pos = positions(src);
            System.out.printf("%n=== %s  verts=%,d  tris=%,d  submeshes=%d%n",
                Path.of(file).getFileName(), vc, idx.length / 3, src.submeshes().size());
            System.out.println("  as loaded        : " + analyze(idx, pos, vc));

            // MeshForge: full op (reorders triangles + vertices, computes its own metrics) and algorithm alone.
            MeshData[] mfHolder = new MeshData[1];
            double mfOpMs = medianMs(() -> mfHolder[0] = MeshPipeline.runOwned(src, Ops.optimizeVertexCache()));
            double mfAlgoMs = medianMs(() -> OptimizeVertexCacheOp.optimizeOrder(idx, vc, 32));
            MeshData mf = mfHolder[0];
            System.out.println("  MeshForge cache  : " + analyze(mf.indicesOrNull(), positions(mf), mf.vertexCount()));

            MoResult[] moHolder = new MoResult[1];
            double moMs = medianMs(() -> moHolder[0] = meshopt(idx, pos, vc, src.submeshes(), false));
            System.out.println("  meshopt cache    : " + analyze(moHolder[0].idx(), moHolder[0].pos(), moHolder[0].vc()));
            MoResult[] moOd = new MoResult[1];
            double moOdMs = medianMs(() -> moOd[0] = meshopt(idx, pos, vc, src.submeshes(), true));
            System.out.println("  meshopt +overdraw: " + analyze(moOd[0].idx(), moOd[0].pos(), moOd[0].vc()));
            System.out.printf("  time (ms, median): MeshForge op=%.1f (algorithm only=%.1f) | meshopt cache+fetch=%.1f | +overdraw=%.1f%n",
                mfOpMs, mfAlgoMs, moMs, moOdMs);

            double clusterMs = medianMs(() -> src.setIndices(idx), () -> MeshPipeline.runOwned(src, Ops.clusterizeMeshlets(MAX_V, MAX_T)));
            System.out.printf("  MeshForge cluster op on original input: %d meshlets (%.1f ms)%n",
                src.meshletPartitionOrNull().meshlets().size(), clusterMs);
            double mfMlMs = medianMs(() -> MeshletClusters.buildMeshlets(mf, mf.indicesOrNull(), MAX_V, MAX_T));
            double moMlMs = medianMs(() -> moMeshlets(moHolder[0].idx(), moHolder[0].pos(), moHolder[0].vc()));
            System.out.printf("  meshlets MeshForge: %s  (%.1f ms)%n", mfMeshlets(mf), mfMlMs);
            System.out.printf("  meshlets meshopt  : %s  (%.1f ms)%n", moMeshlets(moHolder[0].idx(), moHolder[0].pos(), moHolder[0].vc()), moMlMs);

            // Use the same cache-ordered index and position arrays for the B2 builder comparison.
            float[] sharedPositions = positions(mf);
            double sharedNativeMs = medianMs(() -> moMeshlets(mf.indicesOrNull(), sharedPositions, mf.vertexCount()));
            System.out.printf("  meshlets on MeshForge cache order: MeshForge=%.3f ms | meshopt=%.3f ms%n",
                mfMlMs, sharedNativeMs);
        }
    }
}
