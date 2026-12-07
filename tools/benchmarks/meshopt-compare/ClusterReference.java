import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import static java.lang.foreign.ValueLayout.*;

/** Supplies the standard A-set loader inputs to the native Milestone C yardstick. */
public final class ClusterReference {
    public static void main(String[] args) throws Throwable {
        int mode = switch (args[1]) {
            case "partition" -> 0;
            case "clod" -> 1;
            case "clod-time" -> 2;
            default -> throw new IllegalArgumentException("Expected partition or clod");
        };
        try (var library = Arena.ofConfined()) {
            var symbol = SymbolLookup.libraryLookup(Path.of(args[0]), library).findOrThrow("clusterReference");
            var run = Linker.nativeLinker().downcallHandle(symbol, FunctionDescriptor.of(JAVA_INT,
                    ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT, ADDRESS, JAVA_INT));
            System.out.println(mode == 2 ? "asset\tclusters\ttriangles\tnative_ms" : mode == 1
                    ? "asset\tlevel\tnew_clusters\tnew_triangles\tterminal_clusters\tterminal_triangles\tcut_clusters\tcut_triangles\tmax_error_absolute\tlinks_checked\tviolations\tmonotonic\treduction_pct\tgroup_size:frequency\tcrc32c"
                    : "asset\tclusters\ttriangles\tgroups\tgroup_size:frequency\tcrc32c");
            for (int i = 2; i < args.length; i++) measure(Path.of(args[i]), mode, run);
        }
    }

    private static void measure(Path path, int mode, MethodHandle run) throws Throwable {
        String name = path.getFileName().toString();
        if (name.indexOf('\t') >= 0 || name.indexOf('\n') >= 0 || name.indexOf('\r') >= 0)
            throw new IllegalArgumentException("TSV asset names must fit one field");
        MeshData mesh = MeshLoaders.defaults().load(path);
        if (name.equals("RevitHouse.obj")) mesh = MeshPipeline.runOwned(mesh, Ops.weld(1e-6f));
        if (mesh.topology() != Topology.TRIANGLES) throw new IllegalArgumentException("Expected triangles: " + path);
        int[] indices = mesh.indicesOrNull();
        if (indices == null) {
            indices = new int[mesh.vertexCount()];
            Arrays.setAll(indices, i -> i);
        }
        if (indices.length % 3 != 0) throw new IllegalArgumentException("Incomplete triangle: " + path);
        for (int vertex : indices) if (vertex < 0 || vertex >= mesh.vertexCount())
            throw new IllegalArgumentException("Index outside vertex buffer: " + path);

        // Every original triangle belongs to exactly one draw. Preserve unclaimed gaps as separate ranges.
        var ends = new ArrayList<Integer>();
        int end = 0;
        for (var range : SubmeshRanges.ordered(mesh.submeshes(), indices.length, true)) {
            if (range.indexCount() == 0) continue;
            if (range.firstIndex() > end) ends.add(range.firstIndex());
            end = range.firstIndex() + range.indexCount();
            ends.add(end);
        }
        if (end < indices.length) ends.add(indices.length);
        int[] drawEnds = ends.stream().mapToInt(Integer::intValue).toArray();

        var position = mesh.attribute(AttributeSemantic.POSITION, 0);
        var normal = mesh.has(AttributeSemantic.NORMAL, 0) ? mesh.attribute(AttributeSemantic.NORMAL, 0) : null;
        var uv = mesh.has(AttributeSemantic.UV, 0) ? mesh.attribute(AttributeSemantic.UV, 0) : null;
        int width = (normal == null ? 0 : 3) + (uv == null ? 0 : 2);
        float[] xyz = new float[Math.multiplyExact(mesh.vertexCount(), 3)];
        float[] attrs = new float[Math.multiplyExact(mesh.vertexCount(), width)];
        for (int v = 0; v < mesh.vertexCount(); v++) {
            for (int c = 0; c < 3; c++) xyz[3*v+c] = position.getFloat(v,c);
            int offset = v * width;
            if (normal != null) for (int c = 0; c < 3; c++) attrs[offset++] = normal.getFloat(v,c);
            if (uv != null) for (int c = 0; c < 2; c++) attrs[offset++] = uv.getFloat(v,c);
        }
        try (var arena = Arena.ofConfined()) {
            var label = arena.allocateFrom(name);
            var positions = arena.allocateFrom(JAVA_FLOAT, xyz);
            var attributes = arena.allocateFrom(JAVA_FLOAT, attrs);
            var corners = arena.allocateFrom(JAVA_INT, indices);
            var draws = arena.allocateFrom(JAVA_INT, drawEnds);
            for (int repeat = 0; repeat < (mode == 2 ? 2 : 1); repeat++) {
                int status = (int) run.invokeExact(label, mode,
                    positions, mesh.vertexCount(), attributes, width, corners, indices.length, draws, drawEnds.length);
                if (status != 0) throw new IllegalStateException("Native reference failed for " + path);
            }
        }
    }
}
