import org.dynamisengine.vectrix.gpu.Half;
import org.dynamisengine.vectrix.gpu.OctaNormal;
import org.dynamisengine.vectrix.gpu.PackedNorm;
import org.dynamisengine.vectrix.core.Vector3f;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import java.util.Random;

public class Quant {
    static void packOcta(float[] xyz, int n, int[] result) {
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, n, null, java.util.List.of());
        System.arraycopy(xyz, 0, mesh.attribute(AttributeSemantic.NORMAL, 0).rawFloatArrayOrNull(), 0, 3*n);
        var packed = MeshPacker.pack(mesh, PackSpec.realtimeWithOctaNormals());
        var bytes = packed.vertexBuffer();
        int start = packed.layout().entry(new AttributeKey(AttributeSemantic.NORMAL, 0)).offsetBytes();
        for (int i = 0; i < n; i++) result[i] = bytes.getInt(start + i*packed.layout().strideBytes());
    }

    public static void main(String[] a) {
        // 1. Half.pack exhaustive vs JDK Float.floatToFloat16 (IEEE RNE)
        long mism = 0, nanMism = 0; int firstBad = 0; boolean seen = false;
        for (long l = 0; l <= 0xFFFFFFFFL; l++) {
            int bits = (int) l;
            float f = Float.intBitsToFloat(bits);
            short mine = Half.pack(f);
            short ref = Float.floatToFloat16(f);
            if (mine != ref) {
                if (Float.isNaN(f) && ((mine & 0x7C00) == 0x7C00) && (mine & 0x3FF) != 0) { nanMism++; continue; }
                mism++;
                if (!seen) { seen = true; firstBad = bits; }
            }
        }
        System.out.println("Half.pack non-NaN mismatches vs Float.floatToFloat16: " + mism
            + (seen ? " first=0x" + Integer.toHexString(firstBad) : "") + " (NaN payload-only diffs=" + nanMism + ")");

        // 2. Octa edge cases
        Vector3f d = new Vector3f();
        float[][] cases = {{0,0,1},{0,0,-1},{-0f,0,-1},{0,-0f,-1},{1,0,0},{-1,0,0},{0,0,0},{Float.NaN,0,1},{0.5f,0.5f,-0.7071f},{-0.5f,-0.5f,-0.7071f},{-0f,-0f,-1}};
        for (float[] c : cases) {
            int p = OctaNormal.encodeSnorm16(c[0], c[1], c[2]);
            OctaNormal.decodeSnorm16(p, d);
            System.out.printf("octa (%s,%s,%s) -> 0x%08x -> (%.5f,%.5f,%.5f)%n", c[0], c[1], c[2], p, d.x, d.y, d.z);
        }

        // 3. Octa max error over random unit normals
        Random r = new Random(1);
        double maxErrDeg = 0;
        for (int i = 0; i < 2_000_000; i++) {
            double x = r.nextGaussian(), y = r.nextGaussian(), z = r.nextGaussian();
            double n = Math.sqrt(x*x+y*y+z*z);
            float fx = (float)(x/n), fy = (float)(y/n), fz = (float)(z/n);
            OctaNormal.decodeSnorm16(OctaNormal.encodeSnorm16(fx, fy, fz), d);
            double dot = Math.min(1, fx*d.x + fy*d.y + fz*d.z);
            maxErrDeg = Math.max(maxErrDeg, Math.toDegrees(Math.acos(dot)));
        }
        System.out.printf("octa16 max angular error over 2M unit normals: %.5f deg%n", maxErrDeg);

        // 4. MeshPacker octa packer vs scalar OctaNormal on many normals, incl. unnormalized magnitudes
        int n = 4_000_000;
        float[] xyz = new float[n * 3];
        Random rr = new Random(7);
        for (int i = 0; i < n; i++) {
            float scale = (float) Math.pow(10, rr.nextInt(41) - 20); // 1e-20..1e20
            if (i < n / 2) scale = 1f;
            xyz[3*i] = (float) rr.nextGaussian() * scale;
            xyz[3*i+1] = (float) rr.nextGaussian() * scale;
            xyz[3*i+2] = (float) rr.nextGaussian() * scale;
        }
        int[] simd = new int[n];
        packOcta(xyz, n, simd);
        int diffUnit = 0, diffScaled = 0, firstIdx = -1;
        for (int i = 0; i < n; i++) {
            int s = OctaNormal.encodeSnorm16(xyz[3*i], xyz[3*i+1], xyz[3*i+2]);
            if (s != simd[i]) {
                if (i < n/2) diffUnit++; else { diffScaled++; if (firstIdx < 0) firstIdx = i; }
            }
        }
        System.out.println("MeshPacker octa != scalar octa: unit-ish normals=" + diffUnit + "/" + (n/2)
            + ", scaled(1e-20..1e20)=" + diffScaled + "/" + (n/2));
        if (firstIdx >= 0) {
            int i = firstIdx;
            OctaNormal.decodeSnorm16(simd[i], d);
            Vector3f d2 = new Vector3f();
            OctaNormal.decodeSnorm16(OctaNormal.encodeSnorm16(xyz[3*i], xyz[3*i+1], xyz[3*i+2]), d2);
            System.out.printf("  e.g. in=(%g,%g,%g) packed->(%.4f,%.4f,%.4f) scalar->(%.4f,%.4f,%.4f)%n",
                xyz[3*i], xyz[3*i+1], xyz[3*i+2], d.x, d.y, d.z, d2.x, d2.y, d2.z);
        }
        float[] big = {3e19f, 4e19f, 0f, 0f,0f,0f,0f,0f,0f,0f,0f,0f};
        int[] o = new int[4];
        packOcta(big, 4, o);
        OctaNormal.decodeSnorm16(o[0], d);
        System.out.printf("  MeshPacker normal (3e19,4e19,0) decodes to (%.3f,%.3f,%.3f); scalar gives 0x%08x vs packed 0x%08x%n",
            d.x, d.y, d.z, OctaNormal.encodeSnorm16(3e19f, 4e19f, 0f), o[0]);

        // 5. Skin weights UNORM8 sum
        float[][] w = {{0.5f,0.25f,0.25f,0},{0.7f,0.1f,0.1f,0.1f},{0.4f,0.3f,0.3f,0f}};
        for (float[] ww : w) {
            int p = PackedNorm.packUnorm8x4(ww[0], ww[1], ww[2], ww[3]);
            int sum = (p & 0xFF) + ((p >>> 8) & 0xFF) + ((p >>> 16) & 0xFF) + ((p >>> 24) & 0xFF);
            System.out.printf("weights (%s,%s,%s,%s) -> UNORM8 sum=%d (glTF requires 255)%n", ww[0], ww[1], ww[2], ww[3], sum);
        }

        // 6. UV half precision
        for (float u : new float[]{0.9999f, 0.73215f, 7.3215f, 33.3333f, 100.3f, 2049.5f}) {
            float back = Half.unpack(Half.pack(u));
            System.out.printf("UV %.5f -> half -> %.5f  (err=%.5f; = %.2f texels @4096)%n", u, back, Math.abs(back-u), Math.abs(back-u)*4096);
        }

        // 7. snorm8 rounding symmetry
        System.out.println("snorm8(+0.5/127)=" + PackedNorm.packSnorm8(0.5f/127f) + " snorm8(-0.5/127)=" + (byte)PackedNorm.packSnorm8(-0.5f/127f)
            + " snorm8(+1.5/127)=" + PackedNorm.packSnorm8(1.5f/127f) + " snorm8(-1.5/127)=" + (byte)PackedNorm.packSnorm8(-1.5f/127f));
    }
}
