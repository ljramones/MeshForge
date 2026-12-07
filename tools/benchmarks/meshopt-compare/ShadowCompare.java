import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.Locale;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.weld.ExactWeldOp;
import org.lwjgl.system.MemoryUtil;
import static org.lwjgl.util.meshoptimizer.MeshOptimizer.*;

/** OPT-3: native binary rows, corresponding authoring attributes, and exact output checks. */
public class ShadowCompare {
    public static void main(String[] args) throws Exception {
        Path path = Path.of(args[0]);
        MeshData mesh = MeshLoaders.defaults().load(path);
        int[] source = mesh.indicesOrNull();
        if (source == null) {
            source = new int[mesh.vertexCount()];
            java.util.Arrays.setAll(source, i -> i);
        }
        IntBuffer indices = Compare.ib(source);
        try {
            compare(mesh, path, indices, true);
            compare(mesh, path, indices, false);
            if (Boolean.getBoolean("shadow.verifyOnly")) {
                var welded = org.dynamisengine.meshforge.ops.pipeline.MeshPipeline.runOwned(mesh, Ops.weldExact());
                System.out.printf(Locale.ROOT, "welded geometry crc32c=%08x%n", CacheOutputCrc.crc(welded));
            }
        } finally {
            MemoryUtil.memFree(indices);
        }
    }

    static void compare(MeshData mesh, Path path, IntBuffer indices, boolean shadow) throws Exception {
        int vertices = mesh.vertexCount();
        ByteBuffer rows = referenceRows(mesh, shadow);
        int stride = rows.remaining() / vertices;
        IntBuffer nativeOutput = MemoryUtil.memAllocInt(shadow ? indices.remaining() : vertices);
        int[][] output = new int[1][];
        int[] unique = new int[2];
        Compare.Job java = () -> {
            if (shadow) output[0] = Ops.shadowIndexBuffer(mesh);
            else {
                var remap = ExactWeldOp.generateRemap(mesh);
                output[0] = remap.oldToNew();
                unique[0] = remap.uniqueVertices();
            }
        };
        Compare.Job nativeOp = () -> {
            if (shadow) meshopt_generateShadowIndexBuffer(nativeOutput, indices, rows, vertices, stride, stride);
            else unique[1] = (int)meshopt_generateVertexRemap(nativeOutput, indices, indices.remaining(), rows, vertices, stride);
        };
        try {
            double javaMs = 0, nativeMs = 0;
            if (Boolean.getBoolean("shadow.verifyOnly")) { java.run(); nativeOp.run(); }
            else {
                javaMs = Compare.medianMs(java);
                nativeMs = Compare.medianMs(nativeOp);
            }
            var seen = new BitSet(vertices);
            var crc = new CRC32C();
            for (int i = 0; i < nativeOutput.remaining(); i++) {
                int value = output[0][i];
                if (value != nativeOutput.get(i)) throw new AssertionError(path + " output differs at " + i);
                if (shadow) seen.set(value);
                for (int s = 0; s < 32; s += 8) crc.update(value >>> s);
            }
            if (shadow) unique[0] = unique[1] = seen.cardinality();
            if (unique[0] != unique[1]) throw new AssertionError("unique counts differ");
            System.out.printf(Locale.ROOT, "%s\t%s\t%d\t%d\t%.5f\t%.5f\tcrc32c=%08x%n",
                path.getFileName(), shadow ? "shadow" : "exact", unique[0], unique[1], javaMs, nativeMs, crc.getValue());
        } finally {
            MemoryUtil.memFree(rows);
            MemoryUtil.memFree(nativeOutput);
        }
    }

    // Encode the exact authoring values independently of the Java implementation. Each integer
    // component occupies one word, including half-float code units. No padding participates.
    static ByteBuffer referenceRows(MeshData mesh, boolean shadow) {
        int width = 0;
        for (var e : mesh.schema().entries())
            if (!shadow || (e.getKey().semantic() == AttributeSemantic.POSITION && e.getKey().setIndex() == 0))
                width += e.getValue().components();
        var morphs = new java.util.ArrayList<FloatBuffer>();
        if (!shadow) for (var target : mesh.morphTargets()) {
            morphs.add(target.positionView());
            if (target.normalView() != null) morphs.add(target.normalView());
            if (target.tangentView() != null) morphs.add(target.tangentView());
        }
        width += morphs.size() * 3;
        int stride = width * 4;
        ByteBuffer rows = MemoryUtil.memAlloc(Math.multiplyExact(stride, mesh.vertexCount()));
        int offset = 0;
        for (var e : mesh.schema().entries()) {
            if (shadow && (e.getKey().semantic() != AttributeSemantic.POSITION || e.getKey().setIndex() != 0)) continue;
            var view = mesh.attribute(e.getKey());
            for (int v = 0; v < mesh.vertexCount(); v++) {
                for (int c = 0; c < view.format().components(); c++) {
                    int word = view.format().kind() == VertexFormat.ScalarKind.FLOAT
                        ? Float.floatToRawIntBits(view.getFloat(v,c)) : view.getInt(v,c);
                    rows.putInt(v * stride + offset + 4 * c, word);
                }
            }
            offset += 4 * view.format().components();
        }
        for (FloatBuffer stream : morphs) {
            for (int v = 0; v < mesh.vertexCount(); v++)
                for (int c = 0; c < 3; c++) rows.putInt(v * stride + offset + 4*c, Float.floatToRawIntBits(stream.get(3*v+c)));
            offset += 12;
        }
        return rows;
    }
}
