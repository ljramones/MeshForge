package org.dynamisengine.meshforge.test;

import java.util.Arrays;
import org.dynamisengine.meshforge.ops.simplify.MeshSimplifier;
import org.dynamisengine.meshforge.ops.simplify.SloppySimplifier;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SloppySimplifierTest {
    static int[] grid(int side) {
        int[] indices = new int[6 * (side - 1) * (side - 1)];
        int i = 0;
        for (int y = 0; y + 1 < side; y++) {
            for (int x = 0; x + 1 < side; x++) {
                int a = y * side + x;
                indices[i++] = a; indices[i++] = a + 1; indices[i++] = a + side + 1;
                indices[i++] = a; indices[i++] = a + side + 1; indices[i++] = a + side;
            }
        }
        return indices;
    }

    static float[] positions(int side) {
        float[] positions = new float[3 * side * side];
        for (int i = 0; i < side * side; i++) {
            positions[i * 3] = i % side;
            positions[i * 3 + 1] = i / side;
        }
        return positions;
    }

    @Test void matchesReferenceCellRepresentativesAndWinding() {
        int[] input = grid(5);
        int[] expected = {0,1,6, 0,6,5, 1,3,8, 1,8,6, 5,6,16, 5,16,15, 6,8,18, 6,18,16};
        // meshopt_simplifySloppy, LWJGL 3.4.1, target 8 triangles on a 4-by-4 grid.
        for (boolean inPlace : new boolean[]{false, true}) {
            int[] destination = inPlace ? input : new int[input.length];
            var result = SloppySimplifier.simplify(destination, input, positions(5), null, 24, 1);
            assertArrayEquals(expected, Arrays.copyOf(destination, result.indexCount()));
            assertEquals(0.0, result.error());
            assertEquals(MeshSimplifier.StopReason.TARGET_REACHED, result.reason());
        }
    }

    @Test void keepsReferencedLocksEvenWhenTheirLastTriangleWouldDisappear() {
        int[] input = grid(5), output = new int[input.length];
        byte[] locks = new byte[25];
        locks[24] = MeshSimplifier.LOCK;
        var result = SloppySimplifier.simplify(output, input, positions(5), locks, 24, 1);
        assertTrue(Arrays.stream(output, 0, result.indexCount()).anyMatch(v -> v == 24));
        assertTrue(result.indexCount() <= input.length);
    }

    @Test void emptyAndInvalidInputs() {
        assertEquals(0, SloppySimplifier.simplify(new int[0], new int[0], new float[0], null, 0, 1).indexCount());
        assertThrows(IllegalArgumentException.class, () ->
            SloppySimplifier.simplify(new int[3], new int[]{0,1,7}, positions(2), null, 3, 1));
    }
}
