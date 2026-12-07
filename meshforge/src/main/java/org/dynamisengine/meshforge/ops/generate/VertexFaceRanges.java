package org.dynamisengine.meshforge.ops.generate;

import java.util.Arrays;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.parallel.MeshRegions;

/** Route each triangle to the owners of its three positions, retaining source order in each list. */
final class VertexFaceRanges {
    static final int VERTICES_PER_RANGE = 16384;
    private final int[][] faces;
    final int[] sizes;

    VertexFaceRanges(int[] shadow, int[] indices, int corners, Owners owners, MeshRegions draws) {
        int ranges = owners.count;
        sizes = new int[ranges];
        faces = new int[ranges][];
        for (int r = 0; r < ranges; r++) faces[r] = new int[Math.max(1, corners / 3 / ranges)];
        for (int r = 0; r < draws.count(); r++) {
            for (int k = 3 * draws.start(r); k < 3 * draws.end(r); k += 3) {
                int a = owners.region(shadow[indices == null ? k : indices[k]]);
                int b = owners.region(shadow[indices == null ? k+1 : indices[k+1]]);
                int c = owners.region(shadow[indices == null ? k+2 : indices[k+2]]);
                add(a, k);
                if (b != a) add(b, k);
                if (c != a && c != b) add(c, k);
            }
        }
    }

    /** Shared positions belong to their first draw region, so seams are accumulated just once. */
    static final class Owners {
        final int count;
        private final int[] byPosition, sizes;
        private final int vertices;

        Owners(MeshData mesh, int[] shadow) {
            vertices = shadow.length;
            var regions = mesh.submeshes().size() > 1 ? MeshRegions.faces(mesh) : null;
            if (regions == null || regions.count() == 1) {
                count = Math.max(1, Math.ceilDiv(vertices, VERTICES_PER_RANGE));
                byPosition = sizes = null;
                return;
            }
            count = regions.count();
            byPosition = new int[vertices];
            sizes = new int[count];
            Arrays.fill(byPosition, -1);
            int[] indices = mesh.indicesOrNull();
            for (int r = 0; r < count; r++) {
                for (int c = 3 * regions.start(r); c < 3 * regions.end(r); c++) {
                    int pos = shadow[indices == null ? c : indices[c]];
                    if (byPosition[pos] < 0) {
                        byPosition[pos] = r;
                        sizes[r]++;
                    }
                }
            }
        }

        int region(int position) {
            // Unused vertices read the fallback normal in group zero.
            return byPosition == null ? position / VERTICES_PER_RANGE : Math.max(0, byPosition[position]);
        }

        int vertices(int region) {
            return sizes == null ? Math.min(VERTICES_PER_RANGE, vertices - region * VERTICES_PER_RANGE) : sizes[region];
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
