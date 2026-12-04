import org.dynamisengine.meshforge.loader.*;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import java.nio.file.*;
public class ObjRepro {
    static void run(String label, Path dir, String obj) throws Exception {
        Path f = Files.writeString(dir.resolve(label + ".obj"), obj);
        for (int which = 0; which < 2; which++) {
            String name = which == 0 ? "fast" : "registry";
            try {
                var m = which == 0 ? FastObjMeshLoader.load(f) : MeshLoaders.defaults().load(f);
                StringBuilder sb = new StringBuilder();
                sb.append("verts=").append(m.vertexCount()).append(" idx=").append(java.util.Arrays.toString(m.indicesOrNull()));
                sb.append(" hasUV=").append(m.has(AttributeSemantic.UV, 0)).append(" hasN=").append(m.has(AttributeSemantic.NORMAL, 0));
                sb.append(" submeshes=").append(m.submeshes().size());
                var p = m.attribute(AttributeSemantic.POSITION, 0);
                sb.append(" v0=(").append(p.getFloat(0,0)).append(",").append(p.getFloat(0,1)).append(",").append(p.getFloat(0,2)).append(")");
                System.out.println(label + " [" + name + "] " + sb);
            } catch (Throwable t) {
                System.out.println(label + " [" + name + "] THROWS " + t);
            }
        }
    }
    public static void main(String[] a) throws Exception {
        Path dir = Path.of(a[0]);
        run("negidx", dir, "v 0 0 0\nv 1 0 0\nv 0 1 0\nf -3 -2 -1\n");
        run("uvnormal", dir, "v 0 0 0\nv 1 0 0\nv 0 1 0\nvt 0 0\nvt 1 0\nvt 0 1\nvn 0 0 1\nusemtl A\nf 1/1/1 2/2/1 3/3/1\nusemtl B\nf 3/3/1 2/2/1 1/1/1\n");
        run("contin", dir, "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 \\\n 3\n");
        run("longfrac", dir, "v 0.33333333333333333333333 1.0000000000000000000001 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n");
        run("nan", dir, "v nan 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n");
        // concave quad (arrow head): fan from v1 creates a triangle outside the polygon with flipped winding
        run("concave", dir, "v 0 0 0\nv 2 1 0\nv 0 2 0\nv 1 1 0\nf 1 2 3 4\n");
        long t0 = System.nanoTime();
        run("hugeexp", dir, "v 1e2000000000 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n");
        System.out.println("hugeexp fast+registry ms=" + (System.nanoTime() - t0) / 1_000_000);
    }
}
