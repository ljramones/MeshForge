import org.dynamisengine.meshforge.pack.simd.SimdNormalPacker;
import org.dynamisengine.vectrix.gpu.OctaNormal;
import org.dynamisengine.vectrix.gpu.PackedNorm;
import java.util.Random;

public class Bench {
    static void scalarOcta(float[] xyz, int n, int[] out) {
        for (int i = 0, p = 0; i < n; i++, p += 3) out[i] = OctaNormal.encodeSnorm16(xyz[p], xyz[p + 1], xyz[p + 2]);
    }
    static void scalarSnorm(float[] xyz, int n, int[] out) {
        for (int i = 0, p = 0; i < n; i++, p += 3) out[i] = PackedNorm.packSnorm8x4(xyz[p], xyz[p + 1], xyz[p + 2], 0f);
    }
    interface K { void run(float[] x, int n, int[] o); }
    static double time(K k, float[] x, int n, int[] o) {
        for (int w = 0; w < 30; w++) k.run(x, n, o);
        long best = Long.MAX_VALUE;
        for (int r = 0; r < 40; r++) { long t = System.nanoTime(); k.run(x, n, o); best = Math.min(best, System.nanoTime() - t); }
        return best / 1e6;
    }
    public static void main(String[] a) {
        int n = 1_000_000;
        float[] x = new float[n * 3];
        Random r = new Random(3);
        for (int i = 0; i < n; i++) {
            double gx = r.nextGaussian(), gy = r.nextGaussian(), gz = r.nextGaussian(), l = Math.sqrt(gx*gx+gy*gy+gz*gz);
            x[3*i] = (float)(gx/l); x[3*i+1] = (float)(gy/l); x[3*i+2] = (float)(gz/l);
        }
        int[] o = new int[n];
        for (int round = 0; round < 2; round++) {
            System.out.printf("octa  : SIMD %.3f ms  scalar %.3f ms%n", time(SimdNormalPacker::packOctaNormals, x, n, o), time(Bench::scalarOcta, x, n, o));
            System.out.printf("snorm8: SIMD %.3f ms  scalar %.3f ms%n", time(SimdNormalPacker::packSnorm8Normals, x, n, o), time(Bench::scalarSnorm, x, n, o));
        }
    }
}
