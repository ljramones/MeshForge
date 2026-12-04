import org.dynamisengine.meshforge.loader.*;
import java.nio.file.*;
public class Perf {
    interface L { org.dynamisengine.meshforge.core.mesh.MeshData run() throws Exception; }
    static void time(String label, L l) throws Exception {
        long best = Long.MAX_VALUE; int v = 0, idx = 0;
        for (int i = 0; i < 4; i++) { long t = System.nanoTime(); var m = l.run(); best = Math.min(best, System.nanoTime() - t); v = m.vertexCount(); idx = m.indicesOrNull() == null ? -1 : m.indicesOrNull().length; }
        System.out.printf("%-28s best=%6d ms verts=%d idx=%d%n", label, best / 1_000_000, v, idx);
    }
    public static void main(String[] a) throws Exception {
        Path f = Path.of(a[0]);
        String n = a.length > 1 ? a[1] : "xyzrgb_dragon";
        time("obj fast " + n, () -> FastObjMeshLoader.load(f.resolve("obj/medium/" + n + ".obj")));
        time("obj registry " + n, () -> MeshLoaders.defaults().load(f.resolve("obj/medium/" + n + ".obj")));
        time("stl binary " + n, () -> StlMeshLoader.load(f.resolve("stl/medium/" + n + ".stl")));
        time("gltf(data-uri) " + n, () -> new GltfMeshLoader().load(f.resolve("gltf/medium/" + n + ".gltf")));
    }
}
