package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.ops.optimize.MeshAnalyzers;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MeshAnalyzersTest {
    @Test void fifoHitsDoNotRefreshAndAtvrUsesReferencedVertices() {
        var result = MeshAnalyzers.vertexCache(new int[]{0, 1, 2, 0, 3, 0}, 9, 3, 0, 0);
        assertEquals(5, result.verticesTransformed());
        assertEquals(1, result.warpsExecuted());
        assertEquals(2.5, result.acmr());
        assertEquals(1.25, result.atvr());
    }

    @Test void warpAndPrimitiveGroupsFlushAtTriangleBoundaries() {
        int[] draw = {0, 1, 2, 2, 1, 3};
        var expected = new MeshAnalyzers.VertexCache(6, 2, 3, 1.5);
        assertEquals(expected, MeshAnalyzers.vertexCache(draw, 4, 16, 3, 0));
        assertEquals(expected, MeshAnalyzers.vertexCache(draw, 4, 16, 0, 1));
        assertEquals(4, MeshAnalyzers.vertexCache(draw, 4, 16, 0, 0).verticesTransformed());
    }

    @Test void fetchIncludesCrossedCacheLinesAndDirectMappedConflicts() {
        var split = MeshAnalyzers.vertexFetch(new int[]{1, 1, 1}, 9, 40);
        assertEquals(128, split.bytesFetched());
        assertEquals(3.2, split.overfetch(), 1e-6);
        var conflict = MeshAnalyzers.vertexFetch(new int[]{0, 4096, 0}, 4097, 32);
        assertEquals(new MeshAnalyzers.VertexFetch(192, 3), conflict);
    }

    @Test void overdrawDistinguishesDepthOrderAndOppositeFacingSurfaces() {
        float[] xyz = {0,0,0, 1,0,0, 0,1,0, 0,0,1, 1,0,1, 0,1,1};
        var backFirst = MeshAnalyzers.overdraw(new int[]{0,1,2, 3,4,5}, xyz);
        var frontFirst = MeshAnalyzers.overdraw(new int[]{3,4,5, 0,1,2}, xyz);
        var opposite = MeshAnalyzers.overdraw(new int[]{0,1,2, 3,5,4}, xyz);
        assertTrue(backFirst.pixelsCovered() > 32_000);
        assertEquals(frontFirst.pixelsCovered(), backFirst.pixelsCovered());
        assertEquals(2 * backFirst.pixelsCovered(), backFirst.pixelsShaded());
        assertEquals(2, backFirst.overdraw());
        assertEquals(1, frontFirst.overdraw());
        assertEquals(1, opposite.overdraw());
        assertEquals(2 * backFirst.pixelsCovered(), opposite.pixelsCovered());
    }

    @Test void finiteExtremeScalesRetainTheSameRasterCoverage() {
        int[] indices = {0, 1, 2};
        float[] xyz = {0,0,0, 1,0,0, 0,1,0};
        var expected = MeshAnalyzers.overdraw(indices, xyz);
        for (float extent : new float[]{Float.MIN_VALUE, Float.MAX_VALUE}) {
            float[] scaled = xyz.clone();
            for (int i = 0; i < scaled.length; i++) scaled[i] = scaled[i] == 0 ? -extent : extent;
            assertEquals(expected, MeshAnalyzers.overdraw(indices, scaled));
        }
    }

    @Test void emptyAndCollapsedDrawsHaveZeroCostAndMalformedInputsFail() {
        assertEquals(new MeshAnalyzers.VertexCache(0, 0, 0, 0), MeshAnalyzers.vertexCache(new int[0], 0, 16, 0, 0));
        assertEquals(new MeshAnalyzers.VertexFetch(0, 0), MeshAnalyzers.vertexFetch(new int[0], 0, 32));
        var empty = new MeshAnalyzers.Overdraw(0, 0, 0);
        assertEquals(empty, MeshAnalyzers.overdraw(new int[0], new float[0]));
        assertEquals(empty, MeshAnalyzers.overdraw(new int[]{0,0,0}, new float[3]));
        assertThrows(IllegalArgumentException.class, () -> MeshAnalyzers.vertexCache(new int[]{0,0,1}, 1, 16, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> MeshAnalyzers.vertexFetch(new int[]{0,0}, 1, 32));
        assertThrows(IllegalArgumentException.class, () -> MeshAnalyzers.overdraw(new int[]{0,0,0}, new float[]{0,Float.NaN,0}));
    }
}
