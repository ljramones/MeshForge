import org.dynamisengine.meshforge.loader.*;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import java.io.StringReader;
public class PlyOffRepro {
    interface L { org.dynamisengine.meshforge.core.mesh.MeshData run() throws Exception; }
    static void t(String label, L l) {
        try {
            var m = l.run();
            var p = m.attribute(AttributeSemantic.POSITION, 0);
            System.out.println(label + ": verts=" + m.vertexCount() + " idx=" + java.util.Arrays.toString(m.indicesOrNull())
                + (m.vertexCount() > 1 ? " v1=(" + p.getFloat(1,0) + "," + p.getFloat(1,1) + "," + p.getFloat(1,2) + ")" : ""));
        } catch (Throwable e) { System.out.println(label + ": THROWS " + e); }
    }
    public static void main(String[] a) {
        t("ply-huge-count", () -> PlyMeshLoader.load(new StringReader("ply\nformat ascii 1.0\nelement vertex 700000000\nproperty float x\nproperty float y\nproperty float z\nend_header\n")));
        t("off-huge-count", () -> OffMeshLoader.load(new StringReader("OFF\n700000000 0 0\n")));
        t("COFF", () -> OffMeshLoader.load(new StringReader("COFF\n3 1 0\n0 0 0 255 0 0 255\n1 0 0 255 0 0 255\n0 1 0 255 0 0 255\n3 0 1 2\n")));
        t("NOFF", () -> OffMeshLoader.load(new StringReader("NOFF\n3 1 0\n0 0 0 0 0 1\n1 0 0 0 0 1\n0 1 0 0 0 1\n3 0 1 2\n")));
        t("OFF-counts-same-line", () -> OffMeshLoader.load(new StringReader("OFF 3 1 0\n0 0 0\n1 0 0\n0 1 0\n3 0 1 2\n")));
        // PLY with normals declared before positions (legal; property order is defined by header)
        t("ply-prop-order", () -> PlyMeshLoader.load(new StringReader("ply\nformat ascii 1.0\nelement vertex 3\nproperty float nx\nproperty float ny\nproperty float nz\nproperty float x\nproperty float y\nproperty float z\nelement face 1\nproperty list uchar int vertex_indices\nend_header\n0 0 1 0 0 0\n0 0 1 1 0 0\n0 0 1 0 1 0\n3 0 1 2\n")));
        // PLY with face element declared before vertex element (legal)
        t("ply-elem-order", () -> PlyMeshLoader.load(new StringReader("ply\nformat ascii 1.0\nelement face 1\nproperty list uchar int vertex_indices\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\nend_header\n3 0 1 2\n0 0 0\n1 0 0\n0 1 0\n")));
        // PLY face with a scalar property before the index list
        t("ply-face-prefix-prop", () -> PlyMeshLoader.load(new StringReader("ply\nformat ascii 1.0\nelement vertex 3\nproperty float x\nproperty float y\nproperty float z\nelement face 1\nproperty uchar flags\nproperty list uchar int vertex_indices\nend_header\n0 0 0\n1 0 0\n0 1 0\n7 3 0 1 2\n")));
        t("ply-binary", () -> PlyMeshLoader.load(new StringReader("ply\nformat binary_little_endian 1.0\nelement vertex 0\nend_header\n")));
    }
}
