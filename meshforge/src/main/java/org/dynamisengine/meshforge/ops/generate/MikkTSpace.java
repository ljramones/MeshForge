/*
 *  Copyright (C) 2011 by Morten S. Mikkelsen
 *
 *  This software is provided 'as-is', without any express or implied
 *  warranty.  In no event will the authors be held liable for any damages
 *  arising from the use of this software.
 *
 *  Permission is granted to anyone to use this software for any purpose,
 *  including commercial applications, and to alter it and redistribute it
 *  freely, subject to the following restrictions:
 *
 *  1. The origin of this software must not be misrepresented; you must not
 *     claim that you wrote the original software. If you use this software
 *     in a product, an acknowledgment in the product documentation would be
 *     appreciated but is not required.
 *  2. Altered source versions must be plainly marked as such, and must not be
 *     misrepresented as being the original software.
 *  3. This notice may not be removed or altered from any source distribution.
 */
/* Altered Java port of mikktspace.c, genTangSpaceDefault for indexed and unindexed triangles. */
package org.dynamisengine.meshforge.ops.generate;

import java.util.Arrays;
import java.util.concurrent.Executor;
import org.dynamisengine.meshforge.ops.pipeline.MeshRegions;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** Welding, edge-neighbor groups, subgroup evaluation, and degenerate frame inheritance. */
final class MikkTSpace {
    private static final byte DEGENERATE = 1, VALID = 2, POSITIVE = 4, CLAIMED = 8;
    // Interleaved position, normal, UV. All inner loops work on flat primitive arrays.
    private final float[] vertices;
    private final int[] indices, welded, opposite;
    private final int corners;
    private final byte[] flags;
    private final float[] derivatives, frames;
    private final boolean[] assigned;
    private final MeshRegions regions;
    private final Executor executor;

    MikkTSpace(MeshData mesh, Executor executor) {
        this.executor = executor;
        regions = MeshRegions.faces(mesh);
        indices = mesh.indicesOrNull();
        corners = indices == null ? mesh.vertexCount() : indices.length;
        if (corners % 3 != 0) throw new IllegalArgumentException("Incomplete triangle");
        vertices = new float[Math.multiplyExact(8, mesh.vertexCount())];
        load(mesh, AttributeSemantic.POSITION, 0, 3);
        load(mesh, AttributeSemantic.NORMAL, 3, 3);
        load(mesh, AttributeSemantic.UV, 6, 2);
        welded = weld(mesh.vertexCount());
        opposite = new int[corners];
        flags = new byte[corners / 3];
        derivatives = new float[Math.multiplyExact(2, corners)];
        frames = new float[Math.multiplyExact(4, corners)];
        assigned = new boolean[corners];
    }

    private void load(MeshData mesh, AttributeSemantic key, int offset, int width) {
        var attr = mesh.attribute(key, 0);
        if (attr.format().components() < width) throw new IllegalArgumentException(key + " requires " + width + " components");
        for (int v = 0; v < mesh.vertexCount(); v++)
            for (int j = 0; j < width; j++) vertices[v*8+offset+j] = attr.getFloat(v,j);
    }

    private static int capacity(int count) {
        return Math.multiplyExact(Integer.highestOneBit(Math.max(1, count-1)), 2);
    }

    private int[] weld(int count) {
        // Keep load below 0.75 even when count is near a power of two.
        int[] table = new int[capacity(Math.addExact(count, count / 2))];
        int[] representatives = new int[count];
        for (int v = 0; v < count; v++) {
            int hash = 1;
            for (int k = 0; k < 8; k++) hash = (hash ^ Float.floatToIntBits(0f + vertices[v*8+k])) * 0x01000193;
            int slot = (hash ^ (hash >>> 16)) & (table.length - 1);
            while (table[slot] != 0 && !same(v*8, (table[slot]-1)*8, 8)) slot = (slot+1) & (table.length-1);
            if (table[slot] == 0) table[slot] = v+1;
            representatives[v] = table[slot]-1;
        }
        return representatives;
    }

    private boolean same(int a, int b, int width) {
        for (int k = 0; k < width; k++) if (vertices[a+k] != vertices[b+k]) return false;
        return true;
    }

    private int vertex(int corner) { return welded[indices == null ? corner : indices[corner]]; }
    private static int next(int c) { return c % 3 == 2 ? c-2 : c+1; }
    private static int prev(int c) { return c % 3 == 0 ? c+2 : c-1; }

    float[] generate() {
        MeshRegions.run(executor, regions.count(), r -> {
            for (int f = regions.start(r); f < regions.end(r); f++) initFace(3 * f);
        });
        buildNeighbors();
        var work = new Group();
        if (regions.count() == 1) {
            for (int c = 0; c < corners; c++) {
                if (assigned[c] || (flags[c/3] & VALID) == 0) continue;
                work.collect(c);
                work.finish();
            }
        } else {
            // Invalid UV faces take the orientation of the first claiming group. Resolve claims
            // in source order, then evaluate disjoint groups on the executor.
            int[] packed = new int[corners];
            int[] offsets = new int[regions.count() + 1];
            int used = 0;
            for (int r = 0; r < regions.count(); r++) {
                for (int c = 3 * regions.start(r); c < 3 * regions.end(r); c++) {
                    if (assigned[c] || (flags[c/3] & VALID) == 0) continue;
                    work.collect(c);
                    System.arraycopy(work.group, 0, packed, used, work.members);
                    used += work.members;
                    packed[used - 1] = ~packed[used - 1];
                }
                offsets[r + 1] = used;
            }
            MeshRegions.run(executor, regions.count(), r -> {
                var local = new Group();
                for (int i = offsets[r]; i < offsets[r + 1]; i++) {
                    int c = packed[i];
                    local.append(c < 0 ? ~c : c);
                    if (c < 0) {
                        local.finish();
                        local.members = 0;
                    }
                }
            });
        }
        inheritDegenerateFrames();
        return frames;
    }

    private void initFace(int c) {
        int a = vertex(c)*8, b = vertex(c+1)*8, d = vertex(c+2)*8, f = c/3;
        if (same(a,b,3) || same(b,d,3) || same(d,a,3)) {
            flags[f] = DEGENERATE;
            return;
        }
        float u1 = vertices[b+6]-vertices[a+6], v1 = vertices[b+7]-vertices[a+7];
        float u2 = vertices[d+6]-vertices[a+6], v2 = vertices[d+7]-vertices[a+7];
        float det = u1*v2 - v1*u2;
        flags[f] = det > 0 ? POSITIVE : 0;
        if (Math.abs(det) <= Float.MIN_NORMAL) return;
        int s = 2*c, t = s+3;
        for (int k = 0; k < 3; k++) {
            float e1 = vertices[b+k]-vertices[a+k], e2 = vertices[d+k]-vertices[a+k];
            derivatives[s+k] = v2*e1 - v1*e2;
            derivatives[t+k] = -u2*e1 + u1*e2;
        }
        float ls = length(derivatives,s), lt = length(derivatives,t);
        float sign = det > 0 ? 1 : -1;
        scale(derivatives,s,ls > Float.MIN_NORMAL ? sign/ls : 0);
        scale(derivatives,t,lt > Float.MIN_NORMAL ? sign/lt : 0);
        if (ls/Math.abs(det) > Float.MIN_NORMAL && lt/Math.abs(det) > Float.MIN_NORMAL) flags[f] |= VALID;
    }

    private static int edgeBucket(int a, int b, int mask) {
        int hash = Math.min(a,b)*0x9e3779b9 ^ Integer.rotateLeft(Math.max(a,b)*0x85ebca6b, 17);
        return (hash ^ (hash >>> 16)) & mask;
    }

    private void buildNeighbors() {
        int[] heads = new int[capacity(corners)], links = new int[corners];
        int mask = heads.length-1;
        Arrays.fill(opposite, -1);
        // Descending insertion puts incident edges in source-face order, including nonmanifold fans.
        for (int c = corners-1; c >= 0; c--) {
            if ((flags[c/3] & DEGENERATE) != 0) continue;
            int bucket = edgeBucket(vertex(c),vertex(next(c)),mask);
            links[c] = heads[bucket];
            heads[bucket] = c+1;
        }
        for (int c = 0; c < corners; c++) {
            if (opposite[c] >= 0 || (flags[c/3] & DEGENERATE) != 0) continue;
            int a = vertex(c), b = vertex(next(c));
            for (int i = heads[edgeBucket(a,b,mask)]-1; i >= 0; i = links[i]-1) {
                if (i > c && opposite[i] < 0 && vertex(i) == b && vertex(next(i)) == a) {
                    opposite[c] = i;
                    opposite[i] = c;
                    break;
                }
            }
        }
    }

    private final class Group {
        private int[] group = new int[16];
        // Each group member has projected unit S and T, and a projected corner angle.
        private float[] projected = new float[7 * 16];
        private final float[] edges = new float[6];
        private int members;

        private void collect(int seed) {
            int orientation = flags[seed/3] & POSITIVE;
            members = 0;
            add(seed,orientation);
            for (int i = 0; i < members; i++) {
                int c = group[i], left = opposite[c], right = opposite[prev(c)];
                if (left >= 0) add(next(left),orientation);
                if (right >= 0) add(right,orientation);
            }
        }

        private void finish() {
            int orientation = flags[group[0]/3] & POSITIVE;
            // EvalTspace sums contributions in ascending face order.
            Arrays.sort(group,0,members);
            if (projected.length / 7 < members) projected = new float[Math.multiplyExact(group.length,7)];
            for (int i = 0; i < members; i++) projectMember(i);
            for (int i = 0; i < members; i++) evaluate(i,orientation);
        }

        private void add(int corner, int orientation) {
            if (assigned[corner]) return;
            int f = corner/3;
            if ((flags[f] & (VALID|CLAIMED)) == 0) flags[f] = (byte)((flags[f] & ~POSITIVE) | orientation);
            if ((flags[f] & POSITIVE) != orientation) return;
            flags[f] |= CLAIMED;
            assigned[corner] = true;
            append(corner);
        }

        private void append(int corner) {
            if (members == group.length) group = Arrays.copyOf(group, Math.multiplyExact(2,members));
            group[members++] = corner;
        }

        private void projectMember(int i) {
            int c = group[i], f = c/3, a = 8*vertex(c), n = a+3, base = i*7;
            for (int axis = 0; axis < 2; axis++) {
                int src = f*6 + axis*3;
                project(projected,base+axis*3,n,derivatives[src],derivatives[src+1],derivatives[src+2]);
                int p = 8*vertex(axis == 0 ? prev(c) : next(c));
                project(edges,axis*3,n,vertices[p]-vertices[a],vertices[p+1]-vertices[a+1],vertices[p+2]-vertices[a+2]);
            }
            projected[base+6] = (float)StrictMath.acos(Math.clamp(dot(edges,0,3),-1f,1f));
        }

        private void evaluate(int member, int orientation) {
            int corner = group[member], dst = corner*4, basis = member*7;
            boolean any = (flags[corner/3] & VALID) == 0;
            for (int i = 0; i < members; i++) {
                if ((flags[group[i]/3] & VALID) == 0) continue;
                int src = i*7;
                if (!any && i != member && (dot(projected,basis,src) <= -1f ||
                        dot(projected,basis+3,src+3) <= -1f)) continue;
                float angle = projected[src+6];
                for (int k = 0; k < 3; k++) frames[dst+k] += angle*projected[src+k];
            }
            normalize(frames,dst);
            frames[dst+3] = orientation == 0 ? 1 : -1;
        }
    }

    private void project(float[] out, int dst, int n, float x, float y, float z) {
        float projection = vertices[n]*x + vertices[n+1]*y + vertices[n+2]*z;
        out[dst] = x - projection*vertices[n];
        out[dst+1] = y - projection*vertices[n+1];
        out[dst+2] = z - projection*vertices[n+2];
        normalize(out,dst);
    }

    private void inheritDegenerateFrames() {
        int[] first = null;
        for (int c = 0; c < corners; c++) {
            if (!assigned[c]) {
                frames[4*c] = 1;
                frames[4*c+3] = 1;
            }
            if ((flags[c/3] & DEGENERATE) != 0 && first == null) first = new int[welded.length];
        }
        if (first == null) return;
        for (int c = 0; c < corners; c++) {
            int v = vertex(c);
            if ((flags[c/3] & DEGENERATE) == 0 && first[v] == 0) first[v] = c+1;
        }
        for (int c = 0; c < corners; c++) {
            int src = first[vertex(c)]-1;
            if ((flags[c/3] & DEGENERATE) != 0 && src >= 0) System.arraycopy(frames,4*src,frames,4*c,4);
        }
    }

    private static float dot(float[] a, int i, int j) {
        return a[i]*a[j] + a[i+1]*a[j+1] + a[i+2]*a[j+2];
    }

    private static float length(float[] data, int index) {
        return (float)Math.sqrt(dot(data,index,index));
    }

    private static void scale(float[] a, int i, float s) {
        a[i] *= s; a[i+1] *= s; a[i+2] *= s;
    }

    private static void normalize(float[] a, int i) {
        if (Math.abs(a[i]) > Float.MIN_NORMAL || Math.abs(a[i+1]) > Float.MIN_NORMAL || Math.abs(a[i+2]) > Float.MIN_NORMAL)
            scale(a,i,1f/length(a,i));
    }
}
