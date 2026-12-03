import org.dynamisengine.meshforge.loader.*;
import java.nio.file.*;
public class StlRepro {
    public static void main(String[] a) throws Exception {
        Path dir = Path.of(a[0]);
        // The exact ASCII STL from StlMeshLoaderTest, but written to a file and loaded by Path (real-world path).
        String stl = "solid test\n  facet normal 0 0 1\n    outer loop\n      vertex 0 0 0\n      vertex 1 0 0\n      vertex 0 1 0\n    endloop\n  endfacet\nendsolid test\n";
        Path f = Files.writeString(dir.resolve("ascii.stl"), stl);
        System.out.println("ascii size=" + stl.length());
        try { var m = StlMeshLoader.load(f); System.out.println("ascii OK verts=" + m.vertexCount()); }
        catch (Throwable t) { System.out.println("ascii FAIL: " + t); }
        // Same via MeshLoaders.defaults()
        try { var m = MeshLoaders.defaults().load(f); System.out.println("defaults OK verts=" + m.vertexCount()); }
        catch (Throwable t) { System.out.println("defaults FAIL: " + t); }
        // ASCII STL with tab after 'vertex' (silently drops vertices -> misaligned triangles)
        String tabs = stl.replace("vertex 1 0 0", "vertex\t1 0 0");
        try { var m = StlMeshLoader.load(new java.io.StringReader(tabs)); System.out.println("tab-vertex: verts=" + m.vertexCount() + " indices=" + m.indicesOrNull().length); }
        catch (Throwable t) { System.out.println("tab FAIL: " + t); }
    }
}
