package org.dynamisengine.meshforge.loader;

import java.io.IOException;
import java.util.Arrays;

/** Triangulation preserves the input winding and the vertex bindings at each corner. */
final class PolygonFaces {
    private PolygonFaces() {}

    static final class Indices {
        int[] data = new int[16];
        int size;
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
        if (sign == 0) throw new IOException("Polygon has zero projected area");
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
        int left = n;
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
                triangle(out, corners, a,b,c);
                System.arraycopy(ring, i+1, ring, i, left-i-1);
                left--;
                clipped = true;
                break;
            }
            if (!clipped) throw new IOException("Polygon cannot be triangulated");
        }
        triangle(out, corners, ring[0], ring[1], ring[2]);
    }

    private static void triangle(Indices out, int[] corners, int a, int b, int c) {
        out.add(corners[a]);
        out.add(corners[b]);
        out.add(corners[c]);
    }

    private record Plane(float[] p, int[] face, int x, int y, double sign) {
        double turn(int a, int b, int c) {
            int i = face[a]*3, j = face[b]*3, k = face[c]*3;
            return sign * (((double)p[j+x]-p[i+x]) * ((double)p[k+y]-p[i+y])
                         - ((double)p[j+y]-p[i+y]) * ((double)p[k+x]-p[i+x]));
        }
    }
}
