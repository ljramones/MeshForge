import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.optimize.CacheMetrics;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.util.meshoptimizer.MeshOptimizer.*;

/** Weld (MeshForge epsilon weld vs meshoptimizer exact remap) then vertex cache, on a triangle soup. */
public class WeldCompare {
    interface Job { void run() throws Exception; }

    static double medianMs(Job job, int warm, int runs) throws Exception {
        for (int i = 0; i < warm; i++) job.run();
        double[] t = new double[runs];
        for (int i = 0; i < runs; i++) { long s = System.nanoTime(); job.run(); t[i] = (System.nanoTime() - s) / 1e6; }
        Arrays.sort(t);
        return t[runs / 2];
    }

    public static void main(String[] args) throws Exception {
        MeshData src = MeshLoaders.defaults().load(Path.of(args[0]));
        int vc = src.vertexCount();
        int[] idx = src.indicesOrNull();
        float[] pos = Arrays.copyOf(src.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull(), vc * 3);
        System.out.printf("input verts=%,d tris=%,d%n", vc, idx.length / 3);

        MeshData[] welded = new MeshData[1];
        double mfWeld = medianMs(() -> welded[0] = MeshPipeline.runOwned(src, Ops.weld(1e-6f)), 2, 5);
        MeshData[] cached = new MeshData[1];
        double mfCache = medianMs(() -> cached[0] = MeshPipeline.runOwned(welded[0], Ops.optimizeVertexCache()), 1, 3);
        System.out.printf("MeshForge weld(1e-6): verts=%,d  %.1f ms | then vertex cache: acmr(lru32)=%.3f  %.1f ms%n",
            welded[0].vertexCount(), mfWeld, CacheMetrics.acmr(cached[0].indicesOrNull(), 32), mfCache);

        IntBuffer ib = MemoryUtil.memAllocInt(idx.length).put(idx).flip();
        ByteBuffer vb = MemoryUtil.memAlloc(vc * 12);
        vb.asFloatBuffer().put(pos);
        IntBuffer remap = MemoryUtil.memAllocInt(vc);
        long[] unique = new long[1];
        double moWeld = medianMs(() -> {
            unique[0] = meshopt_generateVertexRemap(remap, ib, idx.length, vb, vc, 12);
        }, 2, 5);
        IntBuffer newIdx = MemoryUtil.memAllocInt(idx.length);
        meshopt_remapIndexBuffer(newIdx, ib, idx.length, remap);
        IntBuffer opt = MemoryUtil.memAllocInt(idx.length);
        double moCache = medianMs(() -> meshopt_optimizeVertexCache(opt, newIdx, unique[0]), 2, 5);
        int[] o = new int[idx.length];
        opt.get(0, o);
        System.out.printf("meshopt exact remap : verts=%,d  %.1f ms | then vertex cache: acmr(lru32)=%.3f  %.1f ms%n",
            unique[0], moWeld, CacheMetrics.acmr(o, 32), moCache);
    }
}
