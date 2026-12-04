package org.dynamisengine.meshforge.loader;

import java.io.IOException;
import java.util.Arrays;

/** Triangulation preserves the input winding and the vertex bindings at each corner. */
final class PolygonFaces {
    private PolygonFaces() {}

    static final class Indices {
        int[] data = new int[16];
        int size;
        int skipped, fallbacks, degenerateTriangles;
        void report(MeshLoadOptions options) {
            options.report(new MeshLoadOptions.PolygonReport(skipped, fallbacks, degenerateTriangles));
        }
        void add(int value) {
            if (size == data.length) data = Arrays.copyOf(data, Math.toIntExact(Math.min(Integer.MAX_VALUE - 8L, 2L * size)));
            data[size++] = value;
        }
        int[] array() { return Arrays.copyOf(data, size); }
    }

    static void append(float[] positions, int[] face, int[] corners, int n, Indices out, MeshLoadOptions options) throws IOException {
        if (n < 3) throw new IOException("A polygon needs at least three vertices");
        options.geometry(0, out.size + 3L * (n - 2), 0);
        if (n == 3) {
            if (collinear(positions, face[0], face[1], face[2])) out.degenerateTriangles++;
            triangle(out, corners, 0, 1, 2);
            return;
        }
        double nx = 0, ny = 0, nz = 0;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            int a = 3 * face[j], b = 3 * face[i];
            double x = positions[a], y = positions[a+1], z = positions[a+2];
            double u = positions[b], v = positions[b+1], w = positions[b+2];
            nx += (y-v)*(z+w);
            ny += (z-w)*(x+u);
            nz += (x-u)*(y+v);
        }
        int axis = Math.abs(nx) >= Math.abs(ny) ? 0 : 1;
        if (Math.abs(nz) > Math.abs(axis == 0 ? nx : ny)) axis = 2;
        double sign = Math.signum(axis == 0 ? nx : axis == 1 ? ny : nz);
        if (sign == 0) {
            int second = 1;
            while (second < n && samePosition(positions, face[0], face[second])) second++;
            for (int i = second + 1; i < n; i++) {
                if (!collinear(positions, face[0], face[second], face[i])) {
                    fan(corners, n, out);
                    return;
                }
            }
            out.skipped++;
            return;
        }
        var plane = new Plane(positions, face, (axis+1)%3, (axis+2)%3, sign);
        boolean convex = true;
        for (int i = 0; i < n; i++) {
            if (plane.turn((i+n-1)%n, i, (i+1)%n) <= 0) { convex = false; break; }
        }
        if (convex) {
            for (int i = 1; i < n-1; i++) triangle(out, corners, 0, i, i+1);
            return;
        }
        int[] ring = new int[n];
        Arrays.setAll(ring, i -> i);
        int firstOutput = out.size;
        // Remove straight boundary corners while selecting ears. Restore their corner bindings
        // by splitting the boundary triangle, so interpolated UVs and authored draw counts survive.
        int left = n;
        int[] collapsed = new int[n];
        int removed = 0;
        for (int i = 0; left > 3 && i < left;) {
            int a = ring[(i+left-1)%left], b = ring[i], c = ring[(i+1)%left];
            if (plane.turn(a,b,c) == 0 && plane.between(a,b,c)) {
                collapsed[removed++] = b;
                System.arraycopy(ring, i+1, ring, i, --left-i);
                i = 0;
            } else i++;
        }
        // Emit local corner ordinals until all collapsed edges have been restored.
        int[] ordinals = new int[n];
        Arrays.setAll(ordinals, i -> i);
        while (left > 3) {
            boolean clipped = false;
            for (int i = 0; i < left; i++) {
                int a = ring[(i+left-1)%left], b = ring[i], c = ring[(i+1)%left];
                if (plane.turn(a,b,c) <= 0) continue;
                boolean contains = false;
                for (int k = 0; k < left; k++) {
                    int v = ring[k];
                    if (v != a && v != b && v != c && plane.turn(a,b,v) >= 0
                            && plane.turn(b,c,v) >= 0 && plane.turn(c,a,v) >= 0) {
                        contains = true;
                        break;
                    }
                }
                if (contains) continue;
                triangle(out, ordinals, a,b,c);
                System.arraycopy(ring, i+1, ring, i, left-i-1);
                left--;
                clipped = true;
                break;
            }
            if (!clipped) {
                out.size = firstOutput;
                fan(corners, n, out);
                return;
            }
        }
        triangle(out, ordinals, ring[0], ring[1], ring[2]);
        boolean[] absent = new boolean[n];
        for (int i = 0; i < removed; i++) absent[collapsed[i]] = true;
        while (removed > 0) {
            int mid = collapsed[--removed], a = (mid+n-1)%n, b = (mid+1)%n;
            while (absent[a]) a = (a+n-1)%n;
            while (absent[b]) b = (b+1)%n;
            absent[mid] = false;
            splitBoundary(out, firstOutput, a, mid, b);
        }
        for (int i = firstOutput; i < out.size; i++) out.data[i] = corners[out.data[i]];
    }

    private static void splitBoundary(Indices out, int first, int a, int mid, int b) {
        for (int tri = first; tri < out.size; tri += 3) {
            for (int j = 0; j < 3; j++) {
                int next = tri + (j+1)%3;
                if (out.data[tri+j] == a && out.data[next] == b) {
                    int opposite = out.data[tri+(j+2)%3];
                    out.data[next] = mid;
                    out.add(mid);
                    out.add(b);
                    out.add(opposite);
                    return;
                }
            }
        }
        throw new IllegalStateException("Triangulation lost its boundary edge");
    }

    private static void fan(int[] corners, int n, Indices out) {
        out.fallbacks++;
        for (int i = 1; i < n-1; i++) triangle(out, corners, 0, i, i+1);
    }

    private static boolean samePosition(float[] p, int a, int b) {
        return p[3*a] == p[3*b] && p[3*a+1] == p[3*b+1] && p[3*a+2] == p[3*b+2];
    }

    private static boolean collinear(float[] p, int a, int b, int c) {
        for (int k = 0; k < 3; k++) {
            int x = (k+1)%3, y = (k+2)%3;
            if (((double)p[3*b+x]-p[3*a+x])*((double)p[3*c+y]-p[3*a+y])
                != ((double)p[3*b+y]-p[3*a+y])*((double)p[3*c+x]-p[3*a+x])) return false;
        }
        return true;
    }

    private static void triangle(Indices out, int[] corners, int a, int b, int c) {
        out.add(corners[a]);
        out.add(corners[b]);
        out.add(corners[c]);
    }

    private record Plane(float[] p, int[] face, int x, int y, double sign) {
        boolean between(int a, int b, int c) {
            int i = 3*face[a], j = 3*face[b], k = 3*face[c];
            return ((double)p[j+x]-p[i+x])*((double)p[j+x]-p[k+x])
                 + ((double)p[j+y]-p[i+y])*((double)p[j+y]-p[k+y]) <= 0;
        }

        double turn(int a, int b, int c) {
            int i = face[a]*3, j = face[b]*3, k = face[c]*3;
            return sign * (((double)p[j+x]-p[i+x]) * ((double)p[k+y]-p[i+y])
                         - ((double)p[j+y]-p[i+y]) * ((double)p[k+x]-p[i+x]));
        }
    }
}
