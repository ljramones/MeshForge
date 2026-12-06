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

    @Test void seamCollapsePairsBothUvWedgesAndNeverCrossesTheSeam() {
        // Two 3x5 patches share the x=2 column in position space only.
        float[] p = new float[30*3], uv = new float[30*2];
        byte[] flags = new byte[30];
        int[] indices = new int[2*2*4*6];
        int cursor = 0;
        for (int side = 0; side < 2; side++) {
            for (int y = 0; y < 5; y++) for (int x = 0; x < 3; x++) {
                int v = 15*side+3*y+x;
                p[3*v] = x+2*side; p[3*v+1] = y;
                uv[2*v] = x/2f; uv[2*v+1] = y/4f;
                flags[v] = MeshSimplifier.PROTECT;
                if (p[3*v] == 2 && y == 2) flags[v] = 0;
                if (x == 2 || y == 4) continue;
                for (int id : new int[]{v,v+1,v+4,v,v+4,v+3}) indices[cursor++] = id;
            }
        }
        int[] output = new int[indices.length];
        var result = MeshSimplifier.simplify(output,indices,0,indices.length,p,uv,new float[]{1,1},
            flags,indices.length-6,new Constraints(1,false,true,false));
        assertEquals(indices.length-6,result.indexCount());
        boolean[] referenced = new boolean[30];
        for (int i = 0; i < result.indexCount(); i += 3) {
            int a = output[i], b = output[i+1], c = output[i+2];
            referenced[a] = referenced[b] = referenced[c] = true;
            assertEquals(a/15,b/15); assertEquals(a/15,c/15);
            assertTrue((p[b*3]-p[a*3])*(p[c*3+1]-p[a*3+1])-(p[b*3+1]-p[a*3+1])*(p[c*3]-p[a*3]) > 0);
        }
        for (int i = 0; i < flags.length; i++) assertEquals(flags[i] != 0,referenced[i]);
    }

    @Test void tetrahedronCannotCollapseIntoTwoCoincidentTriangles() {
        float[] p = {0,0,0,1,0,0,0,1,0,0,0,1};
        int[] faces = {0,1,2, 0,3,1, 1,3,2, 2,3,0};
        int[] out = new int[12];
        var result = MeshSimplifier.simplify(out,faces,0,12,p,null,null,null,6,new Constraints(1,false,false,false));
        assertEquals(MeshSimplifier.StopReason.TOPOLOGY,result.reason());
        assertArrayEquals(faces,out);
    }

    @Test void pruneDropsOnlyEligibleDisconnectedComponentsWithinAbsoluteBudget() {
        float[] p = {0,0,0, .01f,0,0, 0,.01f,0, 10,0,0, 12,0,0, 10,2,0};
        int[] faces = {0,1,2, 3,4,5}, out = new int[6];
        var limits = new Constraints(.02f,true,false,true);
        var result = MeshSimplifier.simplify(out,faces,0,6,p,null,null,null,3,limits);
        assertEquals(3,result.indexCount());
        assertArrayEquals(new int[]{3,4,5},Arrays.copyOf(out,3));
        assertEquals(Math.sqrt(2)*.01,result.error(),1e-7);
        var flags = new byte[]{MeshSimplifier.LOCK,0,0,0,0,0};
        assertEquals(6,MeshSimplifier.simplify(out,faces,0,6,p,null,null,flags,3,limits).indexCount());
        assertEquals(6,MeshSimplifier.simplify(out,faces,0,6,p,null,null,null,3,
            new Constraints(.001f,true,false,true)).indexCount());
    }

    @Test void checksOnlyReferencedSparseVertices() {
        int offset = 100_000;
        float[] sparse = new float[(offset+positions.length/3)*3];
        Arrays.fill(sparse,Float.NaN);
        System.arraycopy(positions,0,sparse,3*offset,positions.length);
        int[] indices = Arrays.stream(source,3,15).map(i -> offset+i).toArray();
        int[] out = new int[indices.length];
        assertEquals(6,MeshSimplifier.simplify(out,indices,0,indices.length,sparse,null,null,null,6,
            new Constraints(1,false,true,false)).indexCount());
        for (int i = 0; i < 6; i++) assertTrue(out[i] >= offset+2 && out[i] <= offset+5);
    }
}
