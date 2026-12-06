package org.dynamisengine.meshforge.test;

import java.util.List;
import java.util.Arrays;
import org.dynamisengine.meshforge.api.RealtimeOptions;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.api.RuntimeStageProfile;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class PipelineOwnershipTest {
    private static MeshData mesh(float separation) {
        var schema = VertexSchema.builder().add(POSITION, VertexFormat.F32x3).add(UV, VertexFormat.F32x2).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, 4, new int[]{2, 0, 1, 2, 3, 1},
            List.of(new Submesh(0, 6, "stone")));
        var p = mesh.attribute(POSITION, 0);
        p.set3f(1, 100, 0, 0);
        p.set3f(2, 0, 100, 0);
        p.set3f(3, separation, 0, 0);
        mesh.attribute(UV, 0).set2f(1, 1, 0);
        mesh.attribute(UV, 0).set2f(2, 0, 1);
        return mesh;
    }

    @ParameterizedTest
    @ValueSource(strings = {"run", "realtime", "fast", "profiled", "trusted", "profiledTrusted"})
    void processingLeavesEveryInputStreamAndDrawUntouched(String pipeline) {
        var source = mesh(0);
        var trusted = RealtimeOptions.builder().trustPreprocessed(true).trustedCanonical(true)
            .degenerateFree(true).hasPrebakedBounds(true).build();
        if (pipeline.equals("trusted") || pipeline.equals("profiledTrusted")) Ops.bounds().apply(source, new MeshContext());
        var beforeBounds = source.boundsOrNull();
        var indices = source.indicesOrNull().clone();
        var positions = source.attribute(POSITION, 0).rawFloatArrayOrNull().clone();
        var uvs = source.attribute(UV, 0).rawFloatArrayOrNull().clone();
        var result = switch (pipeline) {
            case "run" -> MeshPipeline.run(source, Ops.bounds());
            case "trusted" -> Pipelines.realtimeFast(source, trusted);
            case "profiledTrusted" -> Pipelines.realtimeFastProfiled(source, new RuntimeStageProfile(), trusted);
            case "realtime" -> Pipelines.realtime(source);
            case "fast" -> Pipelines.realtimeFast(source);
            case "profiled" -> Pipelines.realtimeFastProfiled(source, new RuntimeStageProfile());
            default -> throw new AssertionError(pipeline);
        };
        assertEquals(beforeBounds, source.boundsOrNull());
        assertFalse(source.has(NORMAL, 0));
        assertFalse(source.has(TANGENT, 0));
        assertEquals(List.of(new Submesh(0, 6, "stone")), source.submeshes());
        result.attribute(POSITION, 0).setFloat(0, 0, -12);
        result.attribute(UV, 0).setFloat(0, 0, -34);
        result.indicesOrNull()[0] = 3;
        assertArrayEquals(indices, source.indicesOrNull());
        assertArrayEquals(positions, source.attribute(POSITION, 0).rawFloatArrayOrNull());
        assertArrayEquals(uvs, source.attribute(UV, 0).rawFloatArrayOrNull());
    }

    @Test
    void weldToleranceInTheRealtimePresetScalesWithItsGeometry() {
        var source = mesh(0.0001f);
        assertEquals(3, Pipelines.realtime(source).vertexCount());
    }

    @Test
    void duplicateVerticesMapThroughWeldAndVertexCache() {
        var input = mesh(0);
        var context = new MeshContext();
        var output = MeshPipeline.run(input, context, Ops.weld(1e-6f), Ops.optimizeVertexCache());
        int[] weld = (int[]) context.get("weld.vertexRemap");
        int[] cache = (int[]) context.get("optimizeVertexCache.vertexRemap");
        assertNotNull(weld);
        assertEquals(3, output.vertexCount());
        for (int vertex = 0; vertex < input.vertexCount(); vertex++) {
            int target = cache[weld[vertex]];
            for (var entry : input.schema().entries()) {
                var key = entry.getKey();
                var source = input.attribute(key.semantic(), key.setIndex());
                var result = output.attribute(key.semantic(), key.setIndex());
                for (int c = 0; c < entry.getValue().components(); c++)
                    assertEquals(source.getFloat(vertex, c), result.getFloat(target, c));
            }
        }
    }

    @Test
    void ownedOperationsReceiveOriginalGeometryAndReturnTheLastResult() {
        var source = mesh(0);
        MeshOp observer = (mesh, context) -> {
            assertSame(source, mesh);
            assertSame(source.indicesOrNull(), mesh.indicesOrNull());
            return mesh;
        };
        assertSame(source, MeshPipeline.runOwned(source, observer, Ops.bounds(), observer));
    }

    @Test
    void copyingPreservesRawIntegerHalfAndMorphStreamsAndMeshlets() {
        var source = mesh(0.1f);
        var half = source.addAttribute(UV, 1, VertexFormat.F16x2);
        half.setInt(1, 0, 0x7eff);
        source.addAttribute(COLOR, 0, VertexFormat.U8x4).setInt(2, 2, 255);
        source.addAttribute(JOINTS, 0, VertexFormat.I32x4).setInt(1, 1, 99);
        source.setMorphTargets(List.of(new MorphTarget("shape", new float[12], null, null)));
        source.clusterMeshlets(3, 1);
        Ops.bounds().apply(source, new MeshContext());
        var copy = MeshPipeline.run(source);
        assertNotSame(source, copy);
        assertEquals(0x7eff, copy.attribute(UV, 1).getInt(1, 0) & 0xffff);
        assertEquals(255, copy.attribute(COLOR, 0).getInt(2, 2));
        assertEquals(99, copy.attribute(JOINTS, 0).getInt(1, 1));
        assertEquals(source.boundsOrNull(), copy.boundsOrNull());
        assertEquals(source.morphTargets(), copy.morphTargets());
        assertEquals(source.meshletPartitionOrNull().meshlets(), copy.meshletPartitionOrNull().meshlets());
        copy.attribute(COLOR, 0).setInt(2, 2, 0);
        copy.setIndices(null);
        copy.setSubmeshes(List.of());
        copy.setMorphTargets(List.of());
        assertEquals(255, source.attribute(COLOR, 0).getInt(2, 2));
        assertNotNull(source.meshletPartitionOrNull());
        assertEquals(1, source.submeshes().size());
        assertEquals(1, source.morphTargets().size());
    }

    @Test
    void remapsAreDefinedForNoOpAndEmptyIndexPaths() {
        var source = mesh(1);
        var context = new MeshContext();
        int[] identity = {0, 1, 2, 3};
        for (int[] indices : new int[][]{source.indicesOrNull(), new int[0], null}) {
            source.setIndices(indices);
            MeshPipeline.runOwned(source, context, Ops.weld(1e-6f), Ops.optimizeVertexCache());
            assertArrayEquals(identity, (int[]) context.get("weld.vertexRemap"));
            if (indices == null || indices.length == 0)
                assertArrayEquals(identity, (int[]) context.get("optimizeVertexCache.vertexRemap"));
        }
    }

    @Test
    void realtimeIdentityDescribesSelectedOpsInOrderForEveryAttributeCombination() {
        var declared = Pipelines.realtimeIdentity().split(";");
        for (int flags = 0; flags < 16; flags++) {
            boolean normals = (flags & 1) != 0, tangents = (flags & 2) != 0, uv = (flags & 4) != 0;
            var schema = VertexSchema.builder().add(POSITION, VertexFormat.F32x3);
            if (normals) schema.add(NORMAL, VertexFormat.F32x3);
            if (tangents) schema.add(TANGENT, VertexFormat.F32x4);
            if (uv) schema.add(UV, VertexFormat.F32x2);
            boolean skinned = (flags & 8) != 0;
            if (skinned) schema.add(JOINTS, VertexFormat.I32x4).add(WEIGHTS, VertexFormat.F32x4);
            var input = new MeshData(schema.build(), 0);
            var fromIdentity = Arrays.stream(declared).map(s -> s.split(":", 2)).filter(parts -> switch (parts[0]) {
                case "ALWAYS" -> true;
                case "SKINNED" -> skinned;
                case "MISSING_NORMAL" -> !normals;
                case "AUTHORED_TANGENT" -> tangents;
                case "UV_WITHOUT_TANGENT" -> uv && !tangents;
                default -> throw new AssertionError(parts[0]);
            }).map(parts -> parts[1]).toList();
            assertEquals(fromIdentity, Arrays.stream(Pipelines.realtimeOps(input)).map(MeshOp::identity).toList());
        }
        assertNotEquals(Ops.normals(60).identity(), Ops.normals(180).identity());
        assertNotEquals(Ops.weld(1e-6f).identity(), Ops.weld(0.1f).identity());
        assertNotEquals(Ops.clusterizeMeshlets(3, 1).identity(), Ops.clusterizeMeshlets(64, 124).identity());
        assertNotEquals(Ops.optimizeMeshletOrder(3, 1).identity(), Ops.optimizeMeshletOrder().identity());
    }
}
