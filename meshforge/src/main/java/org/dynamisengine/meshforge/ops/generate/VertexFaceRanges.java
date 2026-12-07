package org.dynamisengine.meshforge.ops.generate;

import java.util.Arrays;
import org.dynamisengine.meshforge.ops.pipeline.MeshRegions;

/** Route each triangle to the owners of its three positions, retaining source order in each list. */
final class VertexFaceRanges {
    private final int[][] faces;
    final int[] sizes;

    VertexFaceRanges(int[] shadow, int[] indices, int corners, int ranges) {
        sizes = new int[ranges];
        faces = new int[ranges][];
        for (int r = 0; r < ranges; r++) faces[r] = new int[Math.max(1, corners / 3 / ranges)];
        for (int k = 0; k + 2 < corners; k += 3) {
            int a = shadow[indices == null ? k : indices[k]] / MeshRegions.BLOCK;
            int b = shadow[indices == null ? k+1 : indices[k+1]] / MeshRegions.BLOCK;
            int c = shadow[indices == null ? k+2 : indices[k+2]] / MeshRegions.BLOCK;
            add(a, k);
            if (b != a) add(b, k);
            if (c != a && c != b) add(c, k);
        }
    }

    int[] faces(int region) { return faces[region]; }

    private void add(int region, int corner) {
        int count = sizes[region];
        if (faces[region].length == count)
            faces[region] = Arrays.copyOf(faces[region], count + 1 + count / 2);
        faces[region][count] = corner;
        sizes[region]++;
    }
}
