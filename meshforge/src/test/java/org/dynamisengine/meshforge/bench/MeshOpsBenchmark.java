package org.dynamisengine.meshforge.bench;

import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.ops.generate.NormalWeighting;
import org.dynamisengine.meshforge.ops.generate.RepairGeneratedTangentsOp;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.util.concurrent.TimeUnit;

@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MILLISECONDS)
@Warmup(iterations = 3, time = 500, timeUnit = TimeUnit.MILLISECONDS)
@Measurement(iterations = 5, time = 800, timeUnit = TimeUnit.MILLISECONDS)
@Fork(value = 1, jvmArgsAppend = {"--enable-preview"})
public class MeshOpsBenchmark {

    @State(Scope.Thread)
    public static class PositionState {
        MeshData template;
        MeshData working;

        @Setup(Level.Trial)
        public void trialSetup() {
            template = BenchmarkFixtures.createPositionGrid(256, 256);
        }

        @Setup(Level.Iteration)
        public void invocationSetup() {
            working = BenchmarkFixtures.copyOf(template);
        }
    }

    @State(Scope.Thread)
    public static class DegenerateState {
        MeshData template;
        MeshData working;

        @Setup(Level.Trial)
        public void trialSetup() {
            template = BenchmarkFixtures.createPositionGridWithDegenerates(256, 256, 8);
        }

        @Setup(Level.Iteration)
        public void invocationSetup() {
            working = BenchmarkFixtures.copyOf(template);
        }
    }

    @State(Scope.Thread)
    public static class RichState {
        MeshData template;
        MeshData working;

        @Setup(Level.Trial)
        public void trialSetup() {
            template = BenchmarkFixtures.createRichGrid(256, 256);
        }

        @Setup(Level.Iteration)
        public void invocationSetup() {
            working = BenchmarkFixtures.copyOf(template);
        }
    }

    @State(Scope.Thread)
    public static class GeneratedRepairState {
        MeshData working;
        float[] tangents;

        @Setup(Level.Trial)
        public void prepare() {
            working = BenchmarkFixtures.createRichGrid(256, 256);
            var normals = working.attribute(AttributeSemantic.NORMAL, 0);
            tangents = working.attribute(AttributeSemantic.TANGENT, 0).rawFloatArrayOrNull();
            for (int v = 0; v < working.vertexCount(); v += 32) normals.set3f(v, 1, 0, 0);
        }

        @Setup(Level.Invocation)
        public void restoreReferenceFallbacks() {
            for (int t = 0; t < tangents.length; t += 32 * 4) {
                tangents[t] = 1;
                tangents[t+1] = 0;
                tangents[t+2] = 0;
            }
        }
    }

    @State(Scope.Thread)
    public static class CacheState {
        MeshData template;
        MeshData working;

        @Setup(Level.Trial)
        public void trialSetup() {
            template = BenchmarkFixtures.createPositionGrid(256, 256);
            int[] shuffled = template.indicesOrNull().clone();
            BenchmarkFixtures.shuffleTriangles(shuffled, 1337L);
            template.setIndices(shuffled);
        }

        @Setup(Level.Iteration)
        public void invocationSetup() {
            working = BenchmarkFixtures.copyOf(template);
        }
    }

    @Benchmark
    public void validate(PositionState state, Blackhole bh) {
        MeshData out = MeshPipeline.runOwned(state.working, Ops.validate());
        bh.consume(out.vertexCount());
    }

    @Benchmark
    public void removeDegenerates(DegenerateState state, Blackhole bh) {
        MeshData out = MeshPipeline.runOwned(state.working, Ops.removeDegenerates());
        bh.consume(out.indicesOrNull().length);
    }

    @Benchmark
    public void weld(PositionState state, Blackhole bh) {
        MeshData out = MeshPipeline.runOwned(state.working, Ops.weld(1.0e-6f));
        bh.consume(out.vertexCount());
    }

    @Benchmark
    public void recalculateNormals(PositionState state, Blackhole bh) {
        MeshData out = MeshPipeline.runOwned(state.working, Ops.normals(60f));
        bh.consume(out.attributeFormats().size());
    }

    @Benchmark
    public void angleNormals(PositionState state, Blackhole bh) {
        bh.consume(MeshPipeline.runOwned(state.working, Ops.normals(60f, NormalWeighting.ANGLE)));
    }

    @Benchmark
    public void areaAngleNormals(PositionState state, Blackhole bh) {
        bh.consume(MeshPipeline.runOwned(state.working, Ops.normals(60f, NormalWeighting.AREA_ANGLE)));
    }

    @Benchmark
    public void recalculateTangents(RichState state, Blackhole bh) {
        bh.consume(MeshPipeline.runOwned(state.working, Ops.mikkTangents()));
    }

    @Benchmark
    public void repairGeneratedTangents(GeneratedRepairState state, Blackhole bh) {
        bh.consume(MeshPipeline.runOwned(state.working, new RepairGeneratedTangentsOp()));
    }

    @Benchmark
    public void lengyelTangents(RichState state, Blackhole bh) {
        MeshData out = MeshPipeline.runOwned(state.working, Ops.tangents());
        bh.consume(out.attributeFormats().size());
    }

    @Benchmark
    public void optimizeVertexCache(CacheState state, Blackhole bh) {
        MeshData out = MeshPipeline.runOwned(state.working, Ops.optimizeVertexCache());
        bh.consume(out.indicesOrNull().length);
    }

    @Benchmark
    public void computeBounds(PositionState state, Blackhole bh) {
        MeshData out = MeshPipeline.runOwned(state.working, Ops.bounds());
        bh.consume(out.boundsOrNull());
    }
}
