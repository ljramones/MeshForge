import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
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
    static K legacy(Class<?> type, String method) throws ReflectiveOperationException {
        var handle = MethodHandles.publicLookup().findStatic(type, method,
            MethodType.methodType(void.class, float[].class, int.class, int[].class));
        return (x, n, out) -> {
            try { handle.invokeExact(x, n, out); }
            catch (Throwable ex) { throw new AssertionError(ex); }
        };
    }

    public static void main(String[] a) throws ReflectiveOperationException {
        int n = 1_000_000;
        float[] x = new float[n * 3];
        Random r = new Random(3);
        for (int i = 0; i < n; i++) {
            double gx = r.nextGaussian(), gy = r.nextGaussian(), gz = r.nextGaussian(), l = Math.sqrt(gx*gx+gy*gy+gz*gz);
            x[3*i] = (float)(gx/l); x[3*i+1] = (float)(gy/l); x[3*i+2] = (float)(gz/l);
        }
        int[] o = new int[n];
        System.out.printf("Scalar kernels, one million normals: octa %.3f ms, snorm8 %.3f ms%n",
            time(Bench::scalarOcta, x, n, o), time(Bench::scalarSnorm, x, n, o));
        try {
            var legacy = Class.forName("org.dynamisengine.meshforge.pack.simd.SimdNormalPacker");
            System.out.printf("Historical SIMD kernels: octa %.3f ms, snorm8 %.3f ms%n",
                time(legacy(legacy, "packOctaNormals"), x, n, o), time(legacy(legacy, "packSnorm8Normals"), x, n, o));
        } catch (ClassNotFoundException removed) {
            System.out.println("The SIMD kernels were removed in Phase 5. Pack.java checks both current packers.");
        }
    }
}
