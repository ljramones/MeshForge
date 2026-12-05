package org.dynamisengine.meshforge.test;

import java.util.List;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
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
    @ValueSource(strings = {"run", "realtime", "fast", "profiled"})
    void processingLeavesEveryInputStreamAndDrawUntouched(String pipeline) {
        var source = mesh(0);
        var indices = source.indicesOrNull().clone();
        var positions = source.attribute(POSITION, 0).rawFloatArrayOrNull().clone();
        var uvs = source.attribute(UV, 0).rawFloatArrayOrNull().clone();
        var result = switch (pipeline) {
            case "run" -> MeshPipeline.run(source, Ops.bounds());
            case "realtime" -> Pipelines.realtime(source);
            case "fast" -> Pipelines.realtimeFast(source);
            case "profiled" -> Pipelines.realtimeFastProfiled(source, new Pipelines.RuntimeStageProfile());
            default -> throw new AssertionError(pipeline);
        };
        assertNull(source.boundsOrNull());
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
        var welded = Ops.weld(1e-6f).apply(input, context);
        var output = Ops.optimizeVertexCache().apply(welded, context);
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
}
