import java.nio.*;
import java.nio.file.Path;
import java.util.*;
import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.meshoptimizer.*;
import static org.lwjgl.util.meshoptimizer.MeshOptimizer.*;

/** Same random cameras for both libraries: fraction of (camera, meshlet) tests rejected by the backface cone. */
public class ConeCompare {
    record Cone(double ax, double ay, double az, double x, double y, double z, double cutoff) {
        boolean rejects(double px, double py, double pz) {
            double dx = ax - px, dy = ay - py, dz = az - pz, l = Math.sqrt(dx*dx+dy*dy+dz*dz);
            return cutoff < 1 && l > 0 && dx*x + dy*y + dz*z >= cutoff * l;
        }
    }
    static double rate(List<Cone> cones, double cx, double cy, double cz, double R) {
        Random rnd = new Random(42); long hit = 0; int n = 200_000;
        for (int k = 0; k < n; k++) {
            double ux = rnd.nextGaussian(), uy = rnd.nextGaussian(), uz = rnd.nextGaussian(), ul = Math.sqrt(ux*ux+uy*uy+uz*uz);
            double d = R * (1.5 + 3.5 * rnd.nextDouble());    // outside the mesh, typical view distances
            if (cones.get(rnd.nextInt(cones.size())).rejects(cx+ux/ul*d, cy+uy/ul*d, cz+uz/ul*d)) hit++;
        }
        return 100.0 * hit / n;
    }
    public static void main(String[] args) throws Exception {
        for (String f : args) {
            MeshData m = MeshPipeline.run(MeshLoaders.defaultsFast().load(Path.of(f)), Ops.optimizeVertexCache());
            int[] ix = m.indicesOrNull(); int vc = m.vertexCount();
            var pv = m.attribute(AttributeSemantic.POSITION, 0); int comps = pv.format().components();
            float[] raw = pv.rawFloatArrayOrNull(); float[] pos = new float[vc * 3];
            for (int i = 0; i < vc; i++) System.arraycopy(raw, i * comps, pos, i * 3, 3);
            double minX=1e30,minY=1e30,minZ=1e30,maxX=-1e30,maxY=-1e30,maxZ=-1e30;
            for (int i = 0; i < vc; i++) { minX=Math.min(minX,pos[i*3]); maxX=Math.max(maxX,pos[i*3]); minY=Math.min(minY,pos[i*3+1]); maxY=Math.max(maxY,pos[i*3+1]); minZ=Math.min(minZ,pos[i*3+2]); maxZ=Math.max(maxZ,pos[i*3+2]); }
            double cx=(minX+maxX)/2, cy=(minY+maxY)/2, cz=(minZ+maxZ)/2, R=Math.sqrt((maxX-minX)*(maxX-minX)+(maxY-minY)*(maxY-minY)+(maxZ-minZ)*(maxZ-minZ))/2;

            MeshData c = MeshPipeline.run(m, Ops.clusterizeMeshlets(64, 124));
            List<Cone> mf = new ArrayList<>();
            for (Meshlet x : c.meshletPartitionOrNull().meshlets()) { var b = x.cullBounds(); mf.add(new Cone(b.apexX(), b.apexY(), b.apexZ(), b.axisX(), b.axisY(), b.axisZ(), b.cutoff())); }
            String line = String.format("%-18s MeshForge: %5d meshlets, cone-culled %5.1f%%", Path.of(f).getFileName(), mf.size(), rate(mf, cx, cy, cz, R));

            for (float coneWeight : new float[] {0f, 0.25f}) {
                IntBuffer ib = MemoryUtil.memAllocInt(ix.length).put(ix).flip();
                FloatBuffer pb = MemoryUtil.memAllocFloat(pos.length).put(pos).flip();
                long bound = meshopt_buildMeshletsBound(ix.length, 64, 124);
                var mb = MeshoptMeshlet.calloc((int) bound);
                IntBuffer mv = MemoryUtil.memAllocInt((int) (bound * 64));
                ByteBuffer mt = MemoryUtil.memAlloc((int) (bound * 124 * 3));
                long n = meshopt_buildMeshlets(mb, mv, mt, ib, pb, vc, 12, 64, 124, coneWeight);
                List<Cone> mo = new ArrayList<>();
                try (var bounds = MeshoptBounds.calloc()) {
                    for (int k = 0; k < n; k++) {
                        var x = mb.get(k);
                        IntBuffer v = MemoryUtil.memSlice(mv, x.vertex_offset(), x.vertex_count());
                        ByteBuffer t = MemoryUtil.memSlice(mt, x.triangle_offset(), x.triangle_count() * 3);
                        meshopt_computeMeshletBounds(v, t, pb, vc, 12, bounds);
                        mo.add(new Cone(bounds.cone_apex(0), bounds.cone_apex(1), bounds.cone_apex(2), bounds.cone_axis(0), bounds.cone_axis(1), bounds.cone_axis(2), bounds.cone_cutoff()));
                    }
                }
                line += String.format(" | meshopt(cone_weight %.2f): %5d meshlets, cone-culled %5.1f%%", coneWeight, n, rate(mo, cx, cy, cz, R));
                MemoryUtil.memFree(ib); MemoryUtil.memFree(pb); MemoryUtil.memFree(mv); MemoryUtil.memFree(mt); mb.free();
            }
            System.out.println(line);
        }
    }
}
