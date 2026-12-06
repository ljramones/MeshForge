package org.dynamisengine.meshforge.test;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.api.RealtimeOptions;
import org.dynamisengine.meshforge.api.RuntimeStageProfile;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.lod.LodOptions;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LodChainTest {
    @Test void levelsUsePreviousVerticesAndKeepBothDraws() {
        int side = 9, vertices = side * side;
        int[] grid = SloppySimplifierTest.grid(side);
        int[] indices = Arrays.copyOf(grid, grid.length * 2);
        for (int i = 0; i < grid.length; i++) indices[grid.length + i] = vertices + grid[i];
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, vertices * 2, indices,
            List.of(new Submesh(grid.length, grid.length, "right"), new Submesh(0, grid.length, "left")));
        var p = mesh.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < vertices * 2; i++)
            p.set3f(i, i % side + (i / vertices) * 20, i % vertices / side, 0);

        var op = Ops.lodChain(new LodOptions(List.of(.5, .25), false));
        var output = op.apply(mesh, new MeshContext());
        var repeat = op.apply(mesh, new MeshContext());
        assertTrue(mesh.lodLevels().isEmpty());
        assertEquals(2, output.lodLevels().size());
        int[] previous = output.indicesOrNull();
        double error = 0;
        for (int i = 0; i < 2; i++) {
            var level = output.lodLevels().get(i);
            assertArrayEquals(level.indices(), repeat.lodLevels().get(i).indices());
            var available = Arrays.stream(previous).boxed().collect(Collectors.toSet());
            assertTrue(Arrays.stream(level.indices()).allMatch(available::contains));
            assertTrue(level.error() >= error);
            assertEquals(List.of("right", "left"), level.submeshes().stream().map(Submesh::materialId).toList());
            var positions = output.attribute(AttributeSemantic.POSITION, 0);
            for (var draw : level.submeshes()) {
                assertEquals(grid.length / (2 << i), draw.indexCount(), 6);
                for (int j = draw.firstIndex(); j < draw.firstIndex() + draw.indexCount(); j++) {
                    assertEquals(draw.materialId().equals("right"), positions.getFloat(level.index(j), 0) >= 20);
                }
            }
            previous = level.indices();
            error = level.error();
        }
        output.lodLevels().getFirst().indices()[0] = -1;
        assertTrue(output.lodLevels().getFirst().index(0) >= 0);
        assertEquals(2, output.copy().lodLevels().size());
        var edited = output.copy();
        var authored = edited.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
        authored[0] += 1;
        assertTrue(edited.lodLevels().isEmpty());
        assertEquals(2, output.lodLevels().size());
        output.setIndices(new int[]{0,1,2});
        assertTrue(output.lodLevels().isEmpty());
    }

    @Test void disconnectedTrianglesReportAStallAndCanUseGridFallback() {
        // Displace each triangle slightly, so edge collapse sees isolated components
        // and grid clustering still recognizes the shape of the 4-by-4 patch.
        int[] grid = SloppySimplifierTest.grid(5);
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(schema, grid.length);
        var p = mesh.attribute(AttributeSemantic.POSITION, 0);
        for (int v = 0; v < grid.length; v++)
            p.set3f(v, grid[v] % 5, grid[v] / 5, (v / 3) * .00001f);
        var strict = Ops.lodChain(new LodOptions(List.of(.25), false)).apply(mesh, new MeshContext());
        var stall = strict.lodLevels().getFirst().draws().getFirst();
        assertEquals(LodLevel.Method.ATTRIBUTE_AWARE, stall.method());
        assertEquals(LodLevel.Status.TOPOLOGY, stall.status());
        assertEquals(grid.length, stall.range().indexCount());

        var fallback = Ops.lodChain(new LodOptions(List.of(.25), true)).apply(mesh, new MeshContext());
        var draw = fallback.lodLevels().getFirst().draws().getFirst();
        assertEquals(24, draw.range().indexCount());
        assertEquals(LodLevel.Method.SLOPPY, draw.method());
        assertEquals(LodLevel.Status.TARGET_REACHED, draw.status());
    }

    @Test void realtimePresetsOnlyGenerateRequestedLevels() {
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, 25, SloppySimplifierTest.grid(5), List.of());
        float[] xyz = SloppySimplifierTest.positions(5);
        System.arraycopy(xyz, 0, mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull(), 0, xyz.length);
        var options = RealtimeOptions.builder().lodChain(new LodOptions(List.of(.5), false)).build();
        assertTrue(Pipelines.realtime(mesh).lodLevels().isEmpty());
        assertTrue(Pipelines.realtimeFast(mesh).lodLevels().isEmpty());
        assertEquals(1, Pipelines.realtime(mesh, options).lodLevels().size());
        assertEquals(1, Pipelines.realtimeFast(mesh, options).lodLevels().size());
        assertEquals(1, Pipelines.realtimeFastProfiled(mesh, new RuntimeStageProfile(), options).lodLevels().size());
    }

    @Test void authoredLodTableMustMatchTheBaseDraws() {
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        int[] tri = {0, 1, 2};
        var mesh = new MeshData(Topology.TRIANGLES, schema, 3, tri, List.of(new Submesh(0, 3, "base")));
        var range = new LodLevel.Draw(new Submesh(0, 3, "other"), 3,
            LodLevel.Method.ATTRIBUTE_AWARE, LodLevel.Status.TARGET_REACHED);
        assertThrows(IllegalArgumentException.class, () -> mesh.setLodLevels(List.of(new LodLevel(tri, 0, List.of(range)))));
        assertThrows(IllegalArgumentException.class, () -> mesh.setLodLevels(List.of(new LodLevel(tri, 0, List.of()))));
        assertTrue(mesh.lodLevels().isEmpty());
    }

    @Test void ratiosAreStrictlyDescendingFractionsOfLodZero() {
        assertEquals(List.of(.5, .25, .125, .0625), LodOptions.DEFAULT.ratios());
        assertThrows(IllegalArgumentException.class, () -> new LodOptions(List.of(.25, .5), true));
        assertThrows(IllegalArgumentException.class, () -> new LodOptions(List.of(Double.NaN), true));
    }
}
