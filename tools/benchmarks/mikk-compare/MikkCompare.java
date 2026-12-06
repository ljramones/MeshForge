package org.dynamisengine.meshforge.bench;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.generate.NormalWeighting;
import org.dynamisengine.meshforge.ops.generate.RepairGeneratedTangentsOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;

import static java.nio.file.StandardOpenOption.*;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

public class MikkCompare {
    public static void main(String[] args) throws Exception {
        if (!args[0].equals("--crc") && args.length == 2 && args[1].equals("--time-grid")) {
            for (int fork = 0; fork < 2; fork++) {
                var grid = BenchmarkFixtures.createRichGrid(256, 256);
                compare(args[0], Path.of("256x256-rich-grid"), grid, false, true);
            }
            return;
        }
        boolean crcOnly = args[0].equals("--crc");
        for (int i = 1; i < args.length; i++) {
            Path asset = Path.of(args[i]);
            var mesh = MeshLoaders.defaults().load(asset);
            if (asset.getFileName().toString().equals("RevitHouse.obj"))
                mesh = MeshPipeline.runOwned(mesh, Ops.weld(1e-6f));
            if (crcOnly) {
                for (var mode : NormalWeighting.values()) {
                    var result = MeshPipeline.run(mesh, Ops.normals(60, mode));
                    System.out.printf("%s normals %s crc32c=%08x%n", asset.getFileName(), mode,
                        crc(result, result.attribute(NORMAL,0).rawFloatArrayOrNull()));
                }
            }
            boolean generatedUv = !mesh.has(UV,0);
            if (generatedUv) {
                var pos = mesh.attribute(POSITION,0);
                var uv = mesh.addAttribute(UV,0,VertexFormat.F32x2);
                for (int v = 0; v < mesh.vertexCount(); v++)
                    uv.set2f(v,pos.getFloat(v,0)+0.375f*pos.getFloat(v,1),pos.getFloat(v,2)-0.25f*pos.getFloat(v,1));
            }
            if (!mesh.has(NORMAL,0)) mesh = MeshPipeline.runOwned(mesh, Ops.normals(180));
            if (crcOnly) {
                var result = MeshPipeline.runOwned(mesh, Ops.mikkTangents());
                System.out.printf("%s MikkTSpace crc32c=%08x%n",asset.getFileName(),
                    crc(result,result.attribute(TANGENT,0).rawFloatArrayOrNull()));
                result = MeshPipeline.runOwned(result, new RepairGeneratedTangentsOp());
                System.out.printf("%s repaired MikkTSpace crc32c=%08x%n",asset.getFileName(),
                    crc(result,result.attribute(TANGENT,0).rawFloatArrayOrNull()));
            } else {
                compare(args[0], asset, mesh, generatedUv, false);
            }
        }
    }

    private static long crc(MeshData mesh, float[] channel) {
        var crc = new CRC32C();
        var bytes = ByteBuffer.allocate(16384);
        if (mesh.indicesOrNull() != null) {
            for (int v : mesh.indicesOrNull()) {
                bytes.putInt(v);
                if (!bytes.hasRemaining()) { crc.update(bytes.flip()); bytes.clear(); }
            }
        }
        for (float v : channel) {
            bytes.putFloat(v);
            if (!bytes.hasRemaining()) { crc.update(bytes.flip()); bytes.clear(); }
        }
        crc.update(bytes.flip());
        return crc.getValue();
    }

    private static void writeInput(Path file, MeshData mesh, int corners) throws IOException {
        try (var channel = FileChannel.open(file, READ, WRITE, TRUNCATE_EXISTING)) {
            var data = channel.map(FileChannel.MapMode.READ_WRITE,0,8L+32L*mesh.vertexCount()+4L*corners)
                .order(ByteOrder.nativeOrder());
            data.putInt(mesh.vertexCount()).putInt(corners);
            var p = mesh.attribute(POSITION,0);
            var n = mesh.attribute(NORMAL,0);
            var uv = mesh.attribute(UV,0);
            for (int v = 0; v < mesh.vertexCount(); v++) {
                for (int k = 0; k < 3; k++) data.putFloat(p.getFloat(v,k));
                for (int k = 0; k < 3; k++) data.putFloat(n.getFloat(v,k));
                data.putFloat(uv.getFloat(v,0)).putFloat(uv.getFloat(v,1));
            }
            if (mesh.indicesOrNull() == null) for (int i = 0; i < corners; i++) data.putInt(i);
            else data.asIntBuffer().put(mesh.indicesOrNull());
        }
    }

    private static void compare(String executable, Path asset, MeshData mesh, boolean generatedUv, boolean timed) throws Exception {
        int[] source = mesh.indicesOrNull();
        int corners = source == null ? mesh.vertexCount() : source.length;
        Path input = Files.createTempFile("mikk-input-", ".bin");
        Path output = Files.createTempFile("mikk-output-", ".bin");
        try {
            writeInput(input, mesh, corners);
            var reference = new ProcessBuilder(executable, input.toString(), output.toString());
            if (timed) reference.command().add("--time-grid");
            if (reference.inheritIO().start().waitFor() != 0)
                throw new IOException("Reference C failed on " + asset);
            if (Files.size(output) != 16L*corners) throw new IOException("Incomplete reference output");
            float[] authored = asset.getFileName().toString().equals("NormalTangentMirrorTest.glb")
                ? mesh.attribute(TANGENT,0).rawFloatArrayOrNull().clone() : null;
            var actual = MeshPipeline.runOwned(mesh, Ops.mikkTangents());
            try (var file = FileChannel.open(output,READ)) {
                var ref = file.map(FileChannel.MapMode.READ_ONLY,0,file.size()).order(ByteOrder.nativeOrder()).asFloatBuffer();
                verify(asset, mesh.vertexCount(), source, corners, actual, ref, generatedUv, authored);
            }
        } finally {
            Files.deleteIfExists(input);
            Files.deleteIfExists(output);
        }
    }

    private static boolean same(FloatBuffer ref, int a, int b) {
        for (int k = 0; k < 4; k++) if (ref.get(4*a+k) != ref.get(4*b+k)) return false;
        return true;
    }

    // Build the C partition independently for each original vertex. Both directions must
    // agree: one C frame cannot be split, and distinct C frames cannot share a Java index.
    private static void verify(Path asset, int count, int[] source, int corners,
                               MeshData actual, FloatBuffer ref, boolean generatedUv, float[] authored) {
        int[] first = new int[count], links = new int[corners], referenceForOutput = new int[actual.vertexCount()];
        float max = 0;
        int badFrames = 0, badSplits = 0, splits = 0;
        var tangents = actual.attribute(TANGENT,0);
        int[] indices = actual.indicesOrNull();
        for (int c = 0; c < corners; c++) {
            int orig = source == null ? c : source[c], dest = indices == null ? c : indices[c];
            float error = 0;
            for (int k = 0; k < 4; k++)
                error = Math.max(error,Math.abs(ref.get(4*c+k)-tangents.getFloat(dest,k)));
            max = Math.max(max,error);
            if (!(error <= 1e-4f)) badFrames++;
            int group = first[orig]-1;
            while (group >= 0 && !same(ref,group,c)) group = links[group]-1;
            if (group < 0) {
                group = c;
                if (first[orig] != 0) splits++;
                links[c] = first[orig];
                first[orig] = c+1;
            }
            if (referenceForOutput[dest] == 0) referenceForOutput[dest] = group+1;
            if (referenceForOutput[dest] != group+1 || (indices == null ? group : indices[group]) != dest) badSplits++;
        }
        float[] raw = tangents.rawFloatArrayOrNull().clone();
        int vertexCount = actual.vertexCount();
        int[] rawIndices = indices == null ? null : indices.clone();
        var realtime = MeshPipeline.runOwned(actual, new RepairGeneratedTangentsOp());
        if (realtime.vertexCount() != vertexCount || !Arrays.equals(rawIndices, realtime.indicesOrNull()))
            throw new AssertionError("Realtime repair changed the split partition on " + asset);
        tangents = realtime.attribute(TANGENT, 0);
        var normals = realtime.attribute(NORMAL, 0);
        int repaired = 0, authoredMatches = 0;
        double minCosine = Math.cos(Math.toRadians(1));
        for (int c = 0; c < corners; c++) {
            int v = indices == null ? c : indices[c];
            float beforeDot = 0, afterDot = 0;
            boolean changed = false;
            for (int k = 0; k < 3; k++) {
                float n = normals.getFloat(v,k), before = raw[4*v+k], after = tangents.getFloat(v,k);
                beforeDot += n * before;
                afterDot += n * after;
                changed |= Float.floatToRawIntBits(before) != Float.floatToRawIntBits(after);
            }
            boolean neededRepair = !Float.isFinite(beforeDot) || Math.abs(beforeDot) > 1e-3f;
            if (changed != neededRepair || !(Math.abs(afterDot) <= 1e-3f) ||
                    Float.floatToRawIntBits(raw[4*v+3]) != Float.floatToRawIntBits(tangents.getFloat(v,3)))
                throw new AssertionError("Realtime direction or sign at corner " + c + " of " + asset);
            if (changed) repaired++;
            if (authored != null) {
                int a = 4*(source == null ? c : source[c]);
                double dot = 0, expectedSq = 0, actualSq = 0;
                for (int k = 0; k < 3; k++) {
                    double expected = authored[a+k], generated = raw[4*v+k];
                    dot += expected * generated;
                    expectedSq += expected * expected;
                    actualSq += generated * generated;
                }
                if (raw[4*v+3] == authored[a+3] && dot >= minCosine * Math.sqrt(expectedSq * actualSq))
                    authoredMatches++;
            }
        }
        System.out.printf("%s uv=%s corners=%d C_splits=%d Java_splits=%d max_error=%.8g bad_frames=%d bad_splits=%d repaired=%d%n",
            asset.getFileName(),generatedUv ? "projected" : "authored",corners,splits,actual.vertexCount()-count,max,badFrames,badSplits,repaired);
        if (authored != null) {
            System.out.printf("MirrorTest direction_within_one_degree_and_sign=%d/%d%n", authoredMatches, corners);
            if (authoredMatches < 0.999 * corners) throw new AssertionError("MirrorTest agreement");
        }
        if (badFrames != 0 || badSplits != 0 || splits != actual.vertexCount()-count)
            throw new AssertionError("MikkTSpace mismatch on " + asset);
    }
}
