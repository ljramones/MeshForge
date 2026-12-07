package org.dynamisengine.meshforge.bench;

import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.ops.generate.NormalWeighting;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class ParallelMeshOpsTest {
    @Test
    void sharedDrawBordersMirrorsAndWeldChainsUseSourceOrder() throws Exception {
        var mesh = fixture();
        var operations = List.of(Ops.weld(.01f), Ops.weldExact(), Ops.normals(60),
            Ops.normals(180, NormalWeighting.AREA_ANGLE), Ops.mikkTangents(), Ops.tangents());
        long[] expected = {3708544317L, 3647994400L, 3615890021L, 3484743849L, 1816458534L, 2505667149L}; // Fingerprints captured with the main-branch implementation.
        try (var executor = Executors.newFixedThreadPool(2)) {
            for (int i = 0; i < operations.size(); i++) {
                var submitted = new AtomicInteger();
                var context = new MeshContext(task -> {
                    submitted.incrementAndGet();
                    executor.execute(task);
                });
                assertEquals(expected[i], fingerprint(mesh, operations.get(i), context), operations.get(i).identity());
                if (i < 2) assertEquals(0, submitted.get(), operations.get(i).identity());
                if (i >= 3) assertTrue(submitted.get() > 0, operations.get(i).identity());
            }
        }
    }

    @Test
    void weldDispatchUsesTheAmountOfLookupAndAttributeWork() {
        var largePositions = BenchmarkFixtures.createPositionGrid(364, 364);
        var rich = BenchmarkFixtures.createRichGrid(256, 256);
        var submissions = new AtomicInteger();
        var counting = new MeshContext(task -> {
            submissions.incrementAndGet();
            task.run();
        });
        try (var worker = new ForkJoinPool(1)) {
            var serial = new MeshContext(worker);
            assertEquals(fingerprint(largePositions, Ops.weldExact(), serial),
                fingerprint(largePositions, Ops.weldExact(), counting));
            assertEquals(0, submissions.get(), "Direct XYZ exact weld");

            assertEquals(fingerprint(largePositions, Ops.weld(1e-6f), serial),
                fingerprint(largePositions, Ops.weld(1e-6f), counting));
            assertTrue(submissions.getAndSet(0) > 0, "Large spatial lookup");

            assertEquals(fingerprint(rich, Ops.weldExact(), serial),
                fingerprint(rich, Ops.weldExact(), counting));
            assertTrue(submissions.get() > 0, "Rich exact weld");
        }
    }

    @Test
    void shallowCurvedSurfacePreservesEveryWeightingWithoutCreaseSplits() {
        var mesh = BenchmarkFixtures.createRichGrid(192, 192);
        assertEquals(4062419724L, fingerprint(mesh, Ops.normals(60, NormalWeighting.AREA), new MeshContext()));
        assertEquals(1388300864L, fingerprint(mesh, Ops.normals(60, NormalWeighting.ANGLE), new MeshContext()));
        assertEquals(2546183083L, fingerprint(mesh, Ops.normals(60, NormalWeighting.AREA_ANGLE), new MeshContext()));
    }

    @Test
    void varyingNormalsKeepSerialHandednessAcrossDraws() {
        var mesh = fixture();
        mesh.attribute(NORMAL, 0).set3f(8192, 0, 0, -1);
        assertEquals(349253339L, fingerprint(mesh, Ops.tangents(), new MeshContext()));
    }

    @Test
    void smallInputsRunInlineAndNestedSingleWorkerCallsComplete() throws Exception {
        var small = BenchmarkFixtures.createRichGrid(8, 8);
        var inline = new MeshContext(task -> fail("Small input submitted a task"));
        assertEquals(fingerprint(small, Ops.mikkTangents(), new MeshContext()),
            fingerprint(small, Ops.mikkTangents(), inline));

        try (var worker = Executors.newSingleThreadExecutor()) {
            var nested = worker.submit(() -> fingerprint(fixture(), Ops.mikkTangents(), new MeshContext(worker)));
            assertEquals(1816458534L, nested.get(15, TimeUnit.SECONDS));
        }
    }

    @Test
    void morphSeamAcrossRegionsRetainsItsOwnRemapAndDelta() {
        var mesh = fixture();
        float[] deltas = new float[3 * mesh.vertexCount()];
        deltas[3 * 24576 + 1] = .25f;
        mesh.addMorphTarget(new MorphTarget("raise", deltas, null, null));
        for (var op : List.of(Ops.weld(.01f), Ops.weldExact())) {
            var context = new MeshContext();
            var result = MeshPipeline.run(mesh, context, op);
            var remap = (int[]) context.get("weld.vertexRemap");
            assertNotEquals(remap[8191], remap[24576]);
            var out = result.morphTargets().getFirst().positionView();
            assertEquals(0f, out.get(remap[8191] * 3 + 1));
            assertEquals(.25f, out.get(remap[24576] * 3 + 1));
        }
    }

    static MeshData fixture() {
        var mesh = BenchmarkFixtures.createRichGrid(192, 192);
        var indices = mesh.indicesOrNull();
        int split = 3 * 8191;
        mesh.setSubmeshes(List.of(new Submesh(0, split, "west"),
            new Submesh(split, indices.length - split, "east")));
        var uv = mesh.attribute(UV, 0);
        for (int v = 0; v < mesh.vertexCount(); v++) {
            float u = uv.getFloat(v, 0);
            uv.set2f(v, Math.min(u, 1 - u), uv.getFloat(v, 1));
        }
        // The first two weld. The third is within epsilon only of the removed second vertex.
        for (int v : new int[]{8191, 8192, 16384, 24576}) {
            float x = v == 8192 ? .008f : v == 16384 ? .016f : 0;
            mesh.attribute(POSITION, 0).set3f(v, x, -10, 0);
            uv.set2f(v, 0, 0);
        }
        indices[split] = indices[split + 1];
        mesh.setIndices(indices);
        return mesh;
    }

    static long fingerprint(MeshData source, MeshOp op, MeshContext context) {
        var mesh = MeshPipeline.run(source, context, op);
        var crc = new CRC32C();
        for (int i : mesh.indicesOrNull()) word(crc, i);
        for (var entry : mesh.schema().entries()) {
            var view = mesh.attribute(entry.getKey());
            if (view.rawFloatArrayOrNull() != null) {
                for (float x : view.rawFloatArrayOrNull()) word(crc, Float.floatToRawIntBits(x));
            } else {
                for (int x : view.rawIntArrayOrNull()) word(crc, x);
            }
        }
        if (context.get("weld.vertexRemap") instanceof int[] remap)
            for (int x : remap) word(crc, x);
        for (var draw : mesh.submeshes()) {
            word(crc, draw.firstIndex());
            word(crc, draw.indexCount());
        }
        return crc.getValue();
    }

    private static void word(CRC32C crc, int x) {
        for (int shift = 0; shift < 32; shift += 8) crc.update(x >>> shift);
    }
}
