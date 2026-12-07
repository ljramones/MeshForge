package org.dynamisengine.meshforge.loader.bench;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.MeshPacker;
import org.openjdk.jmh.annotations.*;
import org.openjdk.jmh.infra.BenchmarkParams;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@State(Scope.Thread)
@Fork(value = 1, jvmArgsAppend = {"--enable-preview", "--add-modules=jdk.incubator.vector"})
@Warmup(iterations = 3, time = 1)
@Measurement(iterations = 5, time = 1)
public class RealMeshBenchmark {
    @Param({"stanford-bunny", "xyzrgb_dragon", "RevitHouse"})
    public String fixture;
    private MeshData source, input;

    @Setup(Level.Trial)
    public void load(BenchmarkParams params) throws Exception {
        Path fixtures = Path.of("fixtures/baseline");
        if (!Files.isDirectory(fixtures)) fixtures = Path.of("../fixtures/baseline");
        source = MeshLoaders.defaults().load(fixtures.resolve(fixture + ".obj"));
        if (fixture.equals("RevitHouse")) source = MeshPipeline.runOwned(source, Ops.weld(1e-6f));
        if (params.getBenchmark().endsWith(".optimizeOverdraw"))
            source = MeshPipeline.runOwned(source, Ops.optimizeVertexCache());
    }

    @Setup(Level.Invocation)
    public void copyInput() {
        input = new MeshData(source.topology(), source.schema(), source.vertexCount(),
            source.indicesOrNull(), source.submeshes());
        for (var attr : source.schema().entries()) {
            var from = source.attribute(attr.getKey()).rawFloatArrayOrNull();
            System.arraycopy(from, 0, input.attribute(attr.getKey()).rawFloatArrayOrNull(), 0, from.length);
        }
    }

    @Benchmark public MeshData simplify() {
        return MeshPipeline.runOwned(input, Ops.simplify(new org.dynamisengine.meshforge.ops.simplify.SimplifyOptions(.5)));
    }

    @Benchmark public MeshData vertexCache() { return MeshPipeline.runOwned(input, Ops.optimizeVertexCache()); }
    @Benchmark public MeshData optimizeOverdraw() { return MeshPipeline.runOwned(input, Ops.optimizeOverdraw(1.05f)); }
    @Benchmark public MeshData normals60() { return MeshPipeline.runOwned(input, Ops.normals(60)); }
    @Benchmark public MeshData weld() { return MeshPipeline.runOwned(input, Ops.weld(1e-6f)); }
    @Benchmark public MeshData meshlets() { return MeshPipeline.runOwned(input, Ops.clusterizeMeshlets(64, 124)); }
    @Benchmark public PackedMesh pack() { return MeshPacker.pack(input, Packers.realtime()); }
}
