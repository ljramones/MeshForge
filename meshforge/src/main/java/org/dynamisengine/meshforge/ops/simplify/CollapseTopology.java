package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;

/** A directed corner table in position space. Wedges retain their own attribute indices. */
final class CollapseTopology {
    static final byte MANIFOLD = 0, BORDER = 1, SEAM = 2, COMPLEX = 3, LOCKED = 4;
    final LocalMesh m;
    final int[] offsets, corners, opposite;
    final byte[] kind;
    private final int[] cursor, edgeAt, openEdges, seamEdges, openNeighborSum, neighborMark;
    private final boolean[] changed;
    private final int[] wedgeTarget;
    private long[] originalBoundary;
    private int stamp;

    CollapseTopology(LocalMesh mesh) {
        m = mesh;
        offsets = new int[m.vertices + 1];
        corners = new int[m.size];
        opposite = new int[m.size];
        kind = new byte[m.vertices];
        changed = new boolean[m.vertices];
        cursor = new int[m.vertices];
        edgeAt = new int[m.vertices];
        Arrays.fill(edgeAt, -1);
        openEdges = new int[m.vertices];
        seamEdges = new int[m.vertices];
        openNeighborSum = new int[m.vertices];
        neighborMark = new int[m.vertices];
        wedgeTarget = new int[m.vertices];
    }

    static int next(int c) { return c % 3 == 2 ? c - 2 : c + 1; }
    static int prev(int c) { return c % 3 == 0 ? c + 2 : c - 1; }
    int point(int c) { return m.position[m.indices[c]]; }

    void rebuild() {
        Arrays.fill(offsets, 0);
        Arrays.fill(opposite, 0, m.size, -1);
        Arrays.fill(changed, false);
        Arrays.fill(kind, MANIFOLD);
        Arrays.fill(openEdges, 0);
        Arrays.fill(seamEdges, 0);
        Arrays.fill(openNeighborSum, 0);
        for (int c = 0; c < m.size; c++) offsets[point(c) + 1]++;
        for (int v = 0; v < m.vertices; v++) offsets[v + 1] += offsets[v];
        System.arraycopy(offsets, 0, cursor, 0, m.vertices);
        for (int c = 0; c < m.size; c++) corners[cursor[point(c)]++] = c;

        for (int v = 0; v < m.vertices; v++) {
            for (int j = offsets[v]; j < offsets[v + 1]; j++) {
                int c = corners[j], n = point(next(c)), p = point(prev(c));
                if (v < n) pair(v, n, c);
                if (v < p) pair(v, p, prev(c));
            }
            for (int j = offsets[v]; j < offsets[v + 1]; j++) {
                int c = corners[j];
                edgeAt[point(next(c))] = -1;
                edgeAt[point(prev(c))] = -1;
            }
        }
        for (int c = 0; c < m.size; c++) {
            int a = point(c), b = point(next(c)), pair = opposite[c];
            if (a == b) kind[a] = COMPLEX;
            if (pair == -1) {
                openEdges[a]++;
                openEdges[b]++;
                openNeighborSum[a] += b;
                openNeighborSum[b] += a;
            } else if (pair > c && isSeam(c)) {
                seamEdges[a]++;
                seamEdges[b]++;
            }
        }
        for (int v = 0; v < m.vertices; v++) {
            if (offsets[v] == offsets[v + 1]) continue;
            if (m.flags[v] != 0) kind[v] = LOCKED;
            else if (kind[v] == COMPLEX || !oneFan(v)) kind[v] = COMPLEX;
            else if (openEdges[v] == 2 && seamEdges[v] == 0 && m.sibling[v] == v) kind[v] = BORDER;
            else if (openEdges[v] == 0 && seamEdges[v] == 2 && m.sibling[m.sibling[v]] == v) kind[v] = SEAM;
            else if (openEdges[v] != 0 || seamEdges[v] != 0 || m.sibling[v] != v) kind[v] = COMPLEX;
        }
        if (originalBoundary == null) {
            int n = 0;
            for (int c = 0; c < m.size; c++) if (opposite[c] == -1) n++;
            originalBoundary = new long[n];
            n = 0;
            for (int c = 0; c < m.size; c++)
                if (opposite[c] == -1) originalBoundary[n++] = edgeKey(point(c), point(next(c)));
            Arrays.sort(originalBoundary);
        }
    }

    private static long edgeKey(int a, int b) {
        return ((long) Math.min(a,b) << 32) | Math.max(a,b);
    }

    private void pair(int a, int b, int corner) {
        int first = edgeAt[b];
        if (first == -1) {
            edgeAt[b] = corner;
        } else if (first >= 0 && point(first) != point(corner)) {
            opposite[first] = corner;
            opposite[corner] = first;
            edgeAt[b] = -2;
        } else {
            kind[a] = kind[b] = COMPLEX;
            edgeAt[b] = -2;
        }
    }

    private boolean oneFan(int v) {
        int start = corners[offsets[v]];
        for (int j = offsets[v]; j < offsets[v + 1]; j++) {
            int c = corners[j];
            if (opposite[c] < 0) { start = c; break; }
        }
        int c = start, n = 0, degree = offsets[v + 1] - offsets[v];
        do {
            c = opposite[prev(c)];
            n++;
        } while (c >= 0 && c != start && n <= degree);
        return n == degree;
    }

    boolean isSeam(int c) {
        int other = opposite[c];
        return other >= 0 && (m.indices[c] != m.indices[next(other)] || m.indices[next(c)] != m.indices[other]);
    }

    boolean allows(int from, int to, int corner, SimplifyOptions.Constraints limits) {
        if (from == to || kind[to] == COMPLEX) return false;
        return switch (kind[from]) {
            case MANIFOLD -> true;
            case SEAM -> isSeam(corner) && (kind[to] == SEAM || kind[to] == LOCKED);
            case BORDER -> !limits.lockBorder() && opposite[corner] < 0 && openEdges[to] == 2
                && (limits.prune() || Arrays.binarySearch(originalBoundary, edgeKey(openNeighborSum[from] - to, to)) >= 0);
            default -> false;
        };
    }

    boolean available(int from, int to) { return !changed[from] && !changed[to]; }

    // Check the link condition in position space, and match wedges on both sides of a seam.
    int removableFaces(int from, int to) {
        int left = -1, right = -1, removed = 0;
        for (int wedge = from;;) {
            wedgeTarget[wedge] = -1;
            wedge = m.sibling[wedge];
            if (wedge == from) break;
        }
        if (++stamp == 0) { Arrays.fill(neighborMark, 0); stamp = 1; }
        for (int j = offsets[from]; j < offsets[from + 1]; j++) {
            int c = corners[j], n = next(c), p = prev(c);
            int a = point(n), b = point(p);
            neighborMark[a] = neighborMark[b] = stamp;
            if (a == to || b == to) {
                int third = a == to ? b : a;
                if (third == from || third == to || third == left || removed == 2) return 0;
                if (removed++ == 0) left = third; else right = third;
                int wedge = m.indices[c], target = m.indices[a == to ? n : p];
                if (wedgeTarget[wedge] != -1 && wedgeTarget[wedge] != target) return 0;
                wedgeTarget[wedge] = target;
            } else if (!oriented(from, to, a, b)) return 0;
        }
        if (removed == 0 || offsets[to + 1] - offsets[to] == removed && offsets[from + 1] - offsets[from] == removed) return 0;
        for (int w = from;;) {
            if (wedgeTarget[w] < 0) return 0;
            w = m.sibling[w];
            if (w == from) break;
        }
        boolean targetCap = false;
        for (int j = offsets[to]; j < offsets[to + 1]; j++) {
            int c = corners[j], a = point(next(c)), b = point(prev(c));
            if (a != from && a != left && a != right && neighborMark[a] == stamp) return 0;
            if (b != from && b != left && b != right && neighborMark[b] == stamp) return 0;
            if (a == left && b == right || a == right && b == left) targetCap = true;
        }
        if (targetCap) {
            // Collapsing an edge of a tetrahedron would overlay its two remaining faces.
            for (int j = offsets[from]; j < offsets[from + 1]; j++) {
                int c = corners[j], a = point(next(c)), b = point(prev(c));
                if (a == left && b == right || a == right && b == left) return 0;
            }
        }
        return removed;
    }

    private boolean oriented(int from, int to, int a, int b) {
        double[] p = m.xyz;
        int base = 3*a, edge = 3*b, old = 3*from, moved = 3*to;
        double x = p[edge]-p[base], y = p[edge+1]-p[base+1], z = p[edge+2]-p[base+2];
        double ox = p[old]-p[base], oy = p[old+1]-p[base+1], oz = p[old+2]-p[base+2];
        double tx = p[moved]-p[base], ty = p[moved+1]-p[base+1], tz = p[moved+2]-p[base+2];
        return (y*oz-z*oy)*(y*tz-z*ty) + (z*ox-x*oz)*(z*tx-x*tz) + (x*oy-y*ox)*(x*ty-y*tx) > 0;
    }

    int targetWedge(int wedge) { return wedgeTarget[wedge]; }

    void reserveRing(int v) {
        changed[v] = true;
        for (int j = offsets[v]; j < offsets[v + 1]; j++) {
            int c = corners[j];
            changed[point(next(c))] = true;
            changed[point(prev(c))] = true;
        }
    }
}
