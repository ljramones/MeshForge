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

    @Test void lockingBordersStillAllowsPruningAClosedSplitShell() {
        float[] corners = {0,0,0, 1,0,0, 0,1,0, 0,0,1};
        int[] tetrahedron = {0,1,2, 0,3,1, 1,3,2, 2,3,0};
        float[] positions = new float[2*12*3];
        int[] faces = new int[24];
        for (int i = 0; i < faces.length; i++) {
            faces[i] = i; // Three distinct wedges at each corner, zero geometric border edges.
            int corner = tetrahedron[i%12];
            for (int k = 0; k < 3; k++) {
                positions[3*i+k] = i < 12 ? corners[3*corner+k]*.01f : 2+corners[3*corner+k];
            }
        }
        int[] output = new int[faces.length];
        var result = MeshSimplifier.simplify(output, faces, 0, faces.length, positions, null, null, null,
                12, new SimplifyOptions.Constraints(.02f, true, true, true));
        assertEquals(12, result.indexCount());
        for (int i = 0; i < 12; i++) assertEquals(i+12, output[i]);
    }

    @Test void windingAuditCountsEachSurvivingFaceWithAReversedOrZeroNormal() {
        // Moving 0 below the x axis reverses the first two faces. The third is
        // already collinear, and the last disappears because it contains the target.
        float[] positions = {0,1,0, -1,0,0, 0,0,0, 1,0,0, 0,2,0, 0,-1,0};
        int[] faces = {0,1,2, 0,2,3, 0,2,4, 0,5,1};
        var mesh = new LocalMesh(faces, 0, faces.length, positions, null, null, null);
        var topology = new CollapseTopology(mesh, false);
        topology.adjacency(true);
        int[] identity = {0,1,2,3,4,5};
        assertEquals(2, topology.flaggedFaces(0, 5, identity));
        // The second vertex of each of the first two faces has already moved
        // to the target in this pass, so both faces disappear.
        int[] remap = {0,1,5,3,4,5};
        assertEquals(0, topology.flaggedFaces(0, 5, remap));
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
                null, 38*3, limits, passes::add, null);
        assertEquals(expectedPasses, passes);
        int hash = 0x811c9dc5;
        for (int i = 0; i < reduced.indexCount(); i++) hash = (hash ^ result[i])*16777619;
        assertEquals(expectedHash, hash);
    }
}
