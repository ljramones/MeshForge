package org.dynamisengine.meshforge.bench;

import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.ops.cluster.ClusterPartition;
import org.dynamisengine.meshforge.ops.optimize.MeshletClusters;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;
import java.util.List;
import org.dynamisengine.meshforge.ops.generate.NormalWeighting;
import org.dynamisengine.meshforge.ops.generate.RepairGeneratedTangentsOp;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.ops.lod.LodOptions;
import org.dynamisengine.meshforge.ops.optimize.OptimizeOverdrawOp;
import org.dynamisengine.meshforge.ops.optimize.MeshletLocality;
import org.dynamisengine.meshforge.ops.simplify.MeshSimplifier;
import org.dynamisengine.meshforge.ops.simplify.SloppySimplifier;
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

    @Benchmark
    public int[] shadowIndexBuffer(RichState state) {
        return Ops.shadowIndexBuffer(state.template);
    }

    @Benchmark
    public MeshData weldExact(RichState state) {
        return MeshPipeline.runOwned(state.template, Ops.weldExact());
    }

    @State(Scope.Thread)
    public static class DeformationState {
        MeshData mesh;

        @Setup(Level.Trial)
        public void setup() {
            mesh = BenchmarkFixtures.createRichGrid(256, 256);
            var joints = mesh.addAttribute(AttributeSemantic.JOINTS, 1,
                org.dynamisengine.meshforge.core.attr.VertexFormat.I32x4);
            var weights = mesh.addAttribute(AttributeSemantic.WEIGHTS, 1,
                org.dynamisengine.meshforge.core.attr.VertexFormat.F32x4);
            float[] deltas = new float[3 * mesh.vertexCount()];
            for (int v = 0; v < mesh.vertexCount(); v++) {
                for (int k = 0; k < 4; k++) joints.setInt(v, k, 2 + k);
                weights.set4f(v, .2f, .15f, .1f, .05f);
                deltas[3*v + 2] = (v % 257) / 256f;
            }
            mesh.addMorphTarget(new org.dynamisengine.meshforge.core.mesh.MorphTarget("lift", deltas, null, null));
        }
    }

    @Benchmark
    public void skinWeightsU8(DeformationState state, Blackhole bh) {
        bh.consume(MeshPipeline.runOwned(state.mesh, Ops.skinWeightsU8()));
    }

    @Benchmark
    public void skinWeightsFloat(DeformationState state, Blackhole bh) {
        bh.consume(MeshPipeline.runOwned(state.mesh, Ops.skinWeightsFloat()));
    }

    @Benchmark
    public void deformingBounds(DeformationState state, Blackhole bh) {
        bh.consume(MeshPipeline.runOwned(state.mesh, Ops.bounds()).boundsOrNull());
    }

    @State(Scope.Thread)
    public static class DrawOrderState {
        MeshData mesh;
        OptimizeOverdrawOp op = new OptimizeOverdrawOp(1.05f);
        float[] positions;

        @Setup(Level.Trial)
        public void prepare() {
            mesh = MeshPipeline.runOwned(BenchmarkFixtures.createPositionGrid(256, 256), Ops.optimizeVertexCache());
            positions = mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
        }
    }

    @Benchmark
    public int[] optimizeOverdraw(DrawOrderState state) {
        return state.op.optimizeOrder(state.mesh.indicesOrNull(), state.positions, 3, state.mesh.submeshes());
    }

    @State(Scope.Thread)
    public static class ClusterPartitionState {
        List<Meshlet> meshlets;
        float[] positions;

        @Setup(Level.Trial)
        public void prepare() {
            var grid = BenchmarkFixtures.createPositionGrid(256, 256);
            positions = grid.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
            meshlets = MeshletClusters.buildMeshlets(grid, grid.indicesOrNull(), 64, 124);
        }
    }

    @Benchmark
    public ClusterPartition.Result partitionClusters(ClusterPartitionState state) {
        return ClusterPartition.partitionMeshlets(state.meshlets, state.positions, state.positions.length / 3,
            3, null, 16);
    }

    @State(Scope.Thread)
    public static class MeshletOrderState {
        int[] vertices = new int[64];
        byte[] local = new byte[124 * 3];
        byte[] source = new byte[local.length];

        @Setup(Level.Trial)
        public void prepare() {
            var random = new java.util.Random(42);
            // Deterministic shuffled faces from an 8x8 patch.
            for (int i = 0; i < source.length; i += 3) {
                int first = 8 * random.nextInt(7) + random.nextInt(7);
                source[i] = (byte)first;
                source[i+1] = (byte)(first + 1);
                source[i+2] = (byte)(first + 8);
            }
        }

        @Setup(Level.Invocation)
        public void restore() {
            for (int i = 0; i < vertices.length; i++) vertices[i] = i;
            System.arraycopy(source, 0, local, 0, source.length);
        }
    }

    @Benchmark
    public void optimizeMeshletLocality(MeshletOrderState state, Blackhole bh) {
        MeshletLocality.optimize(state.vertices, state.local);
        bh.consume(state.vertices);
        bh.consume(state.local);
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

    @State(Scope.Thread)
    public static class GridSimplificationState {
        int[] input, output;
        float[] positions;

        @Setup(Level.Trial)
        public void setup() {
            var grid = BenchmarkFixtures.createPositionGrid(256, 256);
            input = grid.indicesOrNull();
            output = new int[input.length];
            positions = grid.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
        }
    }

    @Benchmark
    public MeshSimplifier.Result simplifySloppy(GridSimplificationState state, Blackhole bh) {
        var result = SloppySimplifier.simplify(state.output, state.input, state.positions, null,
            state.input.length / 6 * 3, Float.MAX_VALUE);
        bh.consume(state.output);
        return result;
    }

    @Benchmark
    public MeshData lodChain(PositionState state) {
        return MeshPipeline.runOwned(state.template, Ops.lodChain(LodOptions.DEFAULT));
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
