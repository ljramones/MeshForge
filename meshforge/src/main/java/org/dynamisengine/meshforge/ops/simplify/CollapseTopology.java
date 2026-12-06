package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;

/** Port of meshoptimizer 1.0 simplifier.cpp (MIT, Arseny Kapoulkine). */
final class CollapseTopology {
    static final byte MANIFOLD = 0, BORDER = 1, SEAM = 2, COMPLEX = 3, LOCKED = 4;
    // Rows are source kinds, columns are destination kinds. COMPLEX is selected only
    // by upstream's permissive option. The MeshForge API uses the strict seam policy.
    static final boolean[][] CAN_COLLAPSE = {
        {true, true, true, true, true},
        {false, true, false, false, true},
        {false, false, true, false, true},
        {false, false, false, true, true},
        {false, false, false, false, false}
    };
    static final boolean[][] HAS_OPPOSITE = {
        {true, true, true, true, true},
        {true, false, true, false, false},
        {true, true, true, false, true},
        {true, false, false, false, false},
        {true, false, true, false, false}
    };
    final LocalMesh mesh;
    final int[] loop, loopback, offsets, nextVertex, prevVertex;
    private final int[] cursor;
    final byte[] kind;

    CollapseTopology(LocalMesh mesh, boolean lockBorder) {
        this.mesh = mesh;
        int n = mesh.vertices;
        offsets = new int[n + 1];
        cursor = new int[n];
        nextVertex = new int[mesh.size];
        prevVertex = new int[mesh.size];
        loop = new int[n];
        loopback = new int[n];
        kind = new byte[n];
        adjacency(false);
        Arrays.fill(loop, -1);
        Arrays.fill(loopback, -1);
        for (int v = 0; v < n; v++) {
            for (int e = offsets[v]; e < offsets[v+1]; e++) {
                int dst = nextVertex[e];
                if (dst == v) {
                    loop[v] = loopback[v] = v;
                } else if (!hasEdge(dst, v)) {
                    loop[v] = loop[v] == -1 ? dst : v;
                    loopback[dst] = loopback[dst] == -1 ? v : dst;
                }
            }
        }
        for (int v = 0; v < n; v++) {
            int root = mesh.position[v];
            byte type = (v == root ? classify(v) : kind[root]);
            kind[v] = mesh.flags[root] != 0 || (lockBorder && type == BORDER) ? LOCKED : type;
        }
    }

    private byte classify(int v) {
        int w = mesh.sibling[v], in = loopback[v], out = loop[v];
        int[] pos = mesh.position;
        if (w == v) {
            if (in < 0 && out < 0) return MANIFOLD;
            if (in >= 0 && out >= 0 && pos[in] == pos[out] && in != v) return SEAM;
            return in != v && out != v ? BORDER : LOCKED;
        }
        // Full seams have two wedges with mutually reversed open edges.
        if (mesh.sibling[w] != v) return LOCKED;
        int wi = loopback[w], wo = loop[w];
        if (in < 0 || in == v || out < 0 || out == v || wi < 0 || wi == w || wo < 0 || wo == w) return LOCKED;
        return pos[in] == pos[wo] && pos[out] == pos[wi] && pos[in] != pos[out] ? SEAM : LOCKED;
    }

    int point(int corner) { return mesh.position[mesh.indices[corner]]; }

    boolean onOpenEdge(int corner) {
        int nextCorner = corner % 3 == 2 ? corner-2 : corner+1;
        return !hasEdge(point(nextCorner), point(corner));
    }

    void adjacency(boolean welded) {
        Arrays.fill(offsets, 0);
        for (int i = 0; i < mesh.size; i++) offsets[(welded ? point(i) : mesh.indices[i]) + 1]++;
        for (int v = 0; v < mesh.vertices; v++) offsets[v+1] += offsets[v];
        System.arraycopy(offsets, 0, cursor, 0, cursor.length);
        for (int i = 0; i < mesh.size; i += 3) {
            int a = mesh.indices[i], b = mesh.indices[i+1], c = mesh.indices[i+2];
            if (welded) {
                a = mesh.position[a];
                b = mesh.position[b];
                c = mesh.position[c];
            }
            add(a, b, c);
            add(b, c, a);
            add(c, a, b);
        }
    }

    private void add(int v, int next, int prev) {
        int e = cursor[v]++;
        nextVertex[e] = next;
        prevVertex[e] = prev;
    }

    private boolean hasEdge(int v, int target) {
        for (int e = offsets[v]; e < offsets[v+1]; e++) if (nextVertex[e] == target) return true;
        return false;
    }

    int seamTarget(int from, int to) {
        int sibling = mesh.sibling[from];
        int target = loop[from] == to ? loopback[sibling] : loop[sibling];
        return target < 0 ? mesh.sibling[to] : target;
    }

    void remapLoops(int[] remap) {
        remapLoop(loop, remap);
        remapLoop(loopback, remap);
    }

    private static void remapLoop(int[] loop, int[] remap) {
        for (int i = 0; i < loop.length; i++) {
            int edge = loop[i];
            if (edge < 0) continue;
            int dst = remap[edge];
            loop[i] = dst != i ? dst : loop[edge] < 0 ? -1 : remap[loop[edge]];
        }
    }

    boolean rejects(int src, int dst, int[] remap) {
        for (int e = offsets[src]; e < offsets[src+1]; e++) {
            int a = remap[nextVertex[e]], b = remap[prevVertex[e]];
            if (a == dst || b == dst || a == b) continue;
            if (flips(mesh.xyz, 3*a, 3*b, 3*src, 3*dst)) return true;
            // MeshForge also retains a closed tetrahedral shell. Both surviving faces would coincide.
            if (offsets[src+1]-offsets[src] == 3 && offsets[dst+1]-offsets[dst] == 3) {
                for (int j = offsets[dst]; j < offsets[dst+1]; j++)
                    if (remap[nextVertex[j]] == b && remap[prevVertex[j]] == a) return true;
            }
        }
        return false;
    }

    boolean keepsSourceWinding(int src, int dst, int[] remap) {
        for (int e = offsets[src]; e < offsets[src+1]; e++) {
            int a = remap[nextVertex[e]], b = remap[prevVertex[e]];
            if (a == dst || b == dst || a == b) continue;
            if (!keepsWinding(mesh.sourcePositions, 3*mesh.original[a], 3*mesh.original[b],
                    3*mesh.original[src], 3*mesh.original[dst])) {
                throw new AssertionError("collapse " + mesh.original[src] + " -> " + mesh.original[dst]
                        + " reverses or flattens face opposite " + mesh.original[a] + ", " + mesh.original[b]);
            }
        }
        return true;
    }

    // Check the original positions: normalization can round away the height of a sliver.
    // The adjacent vertices already include
    // every collapse accepted earlier in this pass. Enabled with Java assertions.
    private static boolean keepsWinding(float[] p, int a, int b, int c, int d) {
        double x = (double)p[b]-p[a], y = (double)p[b+1]-p[a+1], z = (double)p[b+2]-p[a+2];
        double cx = (double)p[c]-p[a], cy = (double)p[c+1]-p[a+1], cz = (double)p[c+2]-p[a+2];
        double dx = (double)p[d]-p[a], dy = (double)p[d+1]-p[a+1], dz = (double)p[d+2]-p[a+2];
        double nx = y*cz-z*cy, ny = z*cx-x*cz, nz = x*cy-y*cx;
        // A face already collinear in the source has no winding to preserve.
        if (nx == 0 && ny == 0 && nz == 0) return true;
        return nx*(y*dz-z*dy) + ny*(z*dx-x*dz) + nz*(x*dy-y*dx) > 0;
    }

    private static boolean flips(float[] p, int a, int b, int c, int d) {
        float x = p[b]-p[a], y = p[b+1]-p[a+1], z = p[b+2]-p[a+2];
        float cx = p[c]-p[a], cy = p[c+1]-p[a+1], cz = p[c+2]-p[a+2];
        float dx = p[d]-p[a], dy = p[d+1]-p[a+1], dz = p[d+2]-p[a+2];
        float nx = y*cz-z*cy, ny = z*cx-x*cz, nz = x*cy-y*cx;
        float mx = y*dz-z*dy, my = z*dx-x*dz, mz = x*dy-y*dx;
        float dot = nx*mx+ny*my+nz*mz;
        return dot <= .25f*(float)Math.sqrt((nx*nx+ny*ny+nz*nz)*(mx*mx+my*my+mz*mz));
    }
}
