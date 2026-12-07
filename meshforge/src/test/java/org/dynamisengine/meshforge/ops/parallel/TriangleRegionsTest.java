package org.dynamisengine.meshforge.ops.parallel;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.Executors;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TriangleRegionsTest {
    @Test void stableScatterPreservesFirstPositionAndTriangleOrderAcrossBlocks() {
        int vertices = 200_000;
        float[] positions = new float[vertices * 3];
        int unique = vertices / 4;
        for (int v = 0; v < vertices; v++) {
            positions[3*v] = v % unique;
            positions[3*v+1] = (v % unique) * 11 % 29;
            positions[3*v+2] = v < unique ? -0.0f : 0.0f;
        }
        int[] indices = new int[TriangleRegions.MIN_DRAW_INDICES + 6];
        var random = new Random(12);
        Arrays.setAll(indices, ignored -> random.nextInt(vertices));
        var draw = new Submesh(3, indices.length - 6, "slice");
        try (var pool = Executors.newFixedThreadPool(8)) {
            var roots = TriangleSubset.representatives(positions, pool);
            for (int i = 0; i < vertices; i++) assertEquals(i % unique, roots[i]);
            assertArrayEquals(TriangleRegions.spatialOrder(indices, draw, positions, 3),
                TriangleRegions.spatialOrder(indices, draw, positions, 3, pool));
        }
    }
}
