package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.ops.simplify.MeshSimplifier;
import org.dynamisengine.meshforge.ops.simplify.SimplifyOptions.Constraints;
import org.junit.jupiter.api.Test;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class SimplifierTest {
    // An open disk with a four-edge perimeter. Only its interior vertex can disappear
    // while retaining the exact boundary. Vertices 0 and 1 are outside the range.
    final float[] positions = {9,9,9, 8,8,8, 0,0,0, 1,0,0, 1,1,0, 0,1,0, .5f,.5f,0};
    final int[] source = {-1,-1,-1, 2,3,6, 3,4,6, 4,5,6, 5,2,6, -1,-1,-1};

    @Test void sparseRangeKeepsOriginalIdsAndTheLockedBorder() {
        int[] original = source.clone();
        int[] out = new int[12];
        var result = MeshSimplifier.simplify(out, source, 3, 12, positions, null, null, null,
            6, new Constraints(Float.MAX_VALUE, false, true, false));
        assertEquals(6, result.indexCount());
        assertEquals(MeshSimplifier.StopReason.TARGET_REACHED, result.reason());
        assertEquals(4, Arrays.stream(out, 0, 6).distinct().count());
        for (int i = 0; i < 6; i++) assertTrue(out[i] >= 2 && out[i] <= 5);
        assertArrayEquals(original, source);
    }

    @Test void explicitLocksStallAndMayAliasTheInput() {
        byte[] flags = new byte[7];
        flags[6] = MeshSimplifier.LOCK;
        int[] alias = source.clone();
        var result = MeshSimplifier.simplify(alias, alias, 3, 12, positions, null, null, flags,
            6, new Constraints(Float.MAX_VALUE, false, true, false));
        assertEquals(12, result.indexCount());
        assertEquals(MeshSimplifier.StopReason.TOPOLOGY, result.reason());
        assertArrayEquals(Arrays.copyOfRange(source, 3, 15), Arrays.copyOf(alias, 12));
    }

    @Test void attributeErrorCanPreventAnOtherwisePlanarCollapse() {
        float[] attributes = {0,0,0,0,0,0,1};
        int[] out = new int[12];
        var limits = new Constraints(.01f, false, true, false);
        assertEquals(6, MeshSimplifier.simplify(out, source, 3, 12, positions, null, null, null, 6, limits).indexCount());
        var result = MeshSimplifier.simplify(out, source, 3, 12, positions, attributes, new float[]{1}, null, 6, limits);
        assertEquals(12, result.indexCount());
        assertEquals(MeshSimplifier.StopReason.ERROR_LIMIT, result.reason());
    }
}
