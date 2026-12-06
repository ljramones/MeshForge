package org.dynamisengine.meshforge.ops.simplify;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class SimplifierPassTest {
    // Pass counts and FNV-1a over output indices from LWJGL 3.4.1's simplifier.cpp,
    // compiled without FP contraction, Sparse enabled and target_error = FLT_MAX.
    @Test void positionsMatchReferenceAfterEveryPass() {
        compareSheet(false, List.of(231, 165, 95, 57, 38), 0x7e847a05);
    }

    @Test void attributesMatchReferenceAfterEveryPass() {
        compareSheet(true, List.of(258, 152, 88, 57, 39, 37), 0x715e0442);
    }

    private static void compareSheet(boolean weighted, List<Integer> expectedPasses, int expectedHash) {
        int width = 17, height = 13;
        float[] positions = new float[3*width*height];
        float[] attributes = new float[5*width*height];
        int[] faces = new int[6*(width-1)*(height-1)];
        int offset = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int v = y*width+x;
                int z = Math.floorMod(x*x+3*x*y-2*y*y, 29);
                positions[3*v] = x;
                positions[3*v+1] = y;
                positions[3*v+2] = z/16f;
                attributes[5*v] = (x%3)/4f;
                attributes[5*v+1] = (y%5)/8f;
                attributes[5*v+2] = z/32f;
                attributes[5*v+3] = x/16f;
                attributes[5*v+4] = y/16f;
                if (x+1 == width || y+1 == height) continue;
                int[] quad = {v, v+1, v+width+1, v, v+width+1, v+width};
                System.arraycopy(quad, 0, faces, offset, quad.length);
                offset += quad.length;
            }
        }
        int[] result = new int[faces.length];
        var passes = new ArrayList<Integer>();
        var limits = new SimplifyOptions.Constraints(Float.MAX_VALUE, false, false, false);
        var reduced = MeshSimplifier.simplify(result, faces, 0, faces.length, positions,
                weighted ? attributes : null, weighted ? new float[]{1,1,1,1,1} : null,
                null, 38*3, limits, passes::add);
        assertEquals(expectedPasses, passes);
        int hash = 0x811c9dc5;
        for (int i = 0; i < reduced.indexCount(); i++) hash = (hash ^ result[i])*16777619;
        assertEquals(expectedHash, hash);
    }
}
