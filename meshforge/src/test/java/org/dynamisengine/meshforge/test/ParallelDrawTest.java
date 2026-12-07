package org.dynamisengine.meshforge.test;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.ops.simplify.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ParallelDrawTest {
    private static final int SIDE = 364;

    private static MeshData grid() {
        int[] faces = new int[(SIDE - 1) * (SIDE - 1) * 6 + 6];
        int extra = SIDE * SIDE;
        // The first triangle is uncovered, the second belongs to a separate material.
        for (int i = 0; i < 6; i++) faces[i] = extra + i;
        for (int y = 0, i = 6; y < SIDE - 1; y++) for (int x = 0; x < SIDE - 1; x++) {
            int v = y * SIDE + x;
            faces[i++] = v; faces[i++] = v+1; faces[i++] = v+SIDE;
            faces[i++] = v+1; faces[i++] = v+SIDE+1; faces[i++] = v+SIDE;
        }
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, extra + 6, faces, List.of(
            new Submesh(6, faces.length - 6, "sheet"), new Submesh(3, 3, "other")));
        var pos = mesh.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < extra; i++) pos.set3f(i, i % SIDE, i / SIDE, (i % SIDE) * (i / SIDE) * .0001f);
        for (int i = 0; i < 6; i++) pos.set3f(extra + i, i, i % 2, -10);
        return mesh;
    }

    @Test void nestedSingleWorkerAndEightWorkersPreserveDrawsAndGaps() throws Exception {
        var input = grid();
        var options = new SimplifyOptions(.5, new SimplifyOptions.Constraints(.05f, false, true, false), 0, 0, 0);
        for (MeshOp op : List.of(Ops.optimizeVertexCache(), Ops.clusterizeMeshlets(), Ops.simplify(options))) {
            try (var one = Executors.newSingleThreadExecutor(); var eight = Executors.newFixedThreadPool(8)) {
                var calls = new AtomicInteger();
                Executor counted = task -> { calls.incrementAndGet(); one.execute(task); };
                var context = new MeshContext(counted);
                var serial = one.submit(() -> MeshPipeline.run(input, context, op)).get(30, TimeUnit.SECONDS);
                assertTrue(calls.get() >= 6, op.identity() + " must schedule both draws and the large draw's regions");
                var parallel = MeshPipeline.run(input, new MeshContext(eight), op);
                assertArrayEquals(serial.indicesOrNull(), parallel.indicesOrNull());
                var positions = serial.attribute(AttributeSemantic.POSITION, 0);
                assertArrayEquals(positions.rawFloatArrayOrNull(), parallel.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull());
                assertEquals(serial.submeshes(), parallel.submeshes());
                assertEquals(List.of("sheet", "other"), serial.submeshes().stream().map(Submesh::materialId).toList());
                assertEquals(6, serial.submeshes().getFirst().firstIndex());
                assertEquals(new Submesh(3, 3, "other"), serial.submeshes().get(1));
                for (int i = 0; i < 6; i++) {
                    int vertex = serial.indicesOrNull()[i];
                    assertEquals(i, positions.getFloat(vertex, 0));
                    assertEquals(-10, positions.getFloat(vertex, 2));
                }
                if (context.get("simplify.results") != null) {
                    var sheet = serial.submeshes().getFirst();
                    assertTrue(Math.abs(sheet.indexCount() - input.submeshes().getFirst().indexCount() * .5) <= 6);
                    var boundary = new java.util.BitSet(SIDE * SIDE);
                    for (int i = sheet.firstIndex(); i < sheet.firstIndex() + sheet.indexCount(); i++) {
                        int v = serial.indicesOrNull()[i];
                        boundary.set((int)positions.getFloat(v, 1) * SIDE + (int)positions.getFloat(v, 0));
                    }
                    for (int v = 0; v < SIDE * SIDE; v++) {
                        if (v < SIDE || v % SIDE == 0 || v % SIDE == SIDE-1 || v >= SIDE * (SIDE-1))
                            assertTrue(boundary.get(v), "missing locked boundary vertex " + v);
                    }
                }
            }
        }
    }

    @Test void regionalSimplificationAcceptsAliasedOutputAndPreservesExplicitLocks() {
        var mesh = grid();
        var draw = mesh.submeshes().getFirst();
        var positions = mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
        int[] input = mesh.indicesOrNull(), alias = input.clone();
        byte[] locks = new byte[mesh.vertexCount()];
        int protectedVertex = SIDE * (SIDE / 2) + SIDE / 2;
        locks[protectedVertex] = MeshSimplifier.PROTECT;
        var limits = new SimplifyOptions.Constraints(.1f, true, false, false);
        var result = MeshSimplifier.simplify(alias, alias, draw.firstIndex(), draw.indexCount(), positions,
            null, null, locks, 3 * (draw.indexCount() / 6), limits, Runnable::run);
        assertTrue(result.error() <= limits.maxError());
        assertTrue(Arrays.stream(alias, 0, result.indexCount()).anyMatch(i -> i == protectedVertex));
        int[] output = new int[draw.indexCount()];
        var separate = MeshSimplifier.simplify(output, input, draw.firstIndex(), draw.indexCount(), positions,
            null, null, locks, 3 * (draw.indexCount() / 6), limits);
        assertEquals(result, separate);
        assertArrayEquals(Arrays.copyOf(alias, result.indexCount()), Arrays.copyOf(output, separate.indexCount()));
    }
}
