package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;

/** Prune whole disconnected components in ascending bounding-box diameter order. */
final class ComponentPruner {
    private ComponentPruner() {}

    static double prune(LocalMesh m, CollapseTopology topo, int target, double errorLimit, boolean lockBorder) {
        int[] parent = new int[m.vertices], count = new int[m.vertices];
        for (int i = 0; i < parent.length; i++) parent[i] = i;
        for (int c = 0; c < m.size; c += 3) {
            int a = root(parent,topo.point(c)), b = root(parent,topo.point(c+1)), d = root(parent,topo.point(c+2));
            int min = Math.min(a,Math.min(b,d));
            parent[a] = parent[b] = parent[d] = min;
        }
        boolean[] keep = new boolean[m.vertices];
        double[] box = new double[Math.multiplyExact(m.vertices,6)];
        Arrays.fill(box, Double.POSITIVE_INFINITY); // maxima stored negated
        for (int i = 0; i < m.size; i++) {
            int v = topo.point(i), id = root(parent,v);
            count[id]++;
            keep[id] |= m.flags[v] != 0 || lockBorder && topo.loop[m.indices[i]] >= 0;
            for (int k = 0; k < 3; k++) {
                double value = m.xyz[3*v+k];
                box[6*id+k] = Math.min(box[6*id+k], value);
                box[6*id+3+k] = Math.min(box[6*id+3+k], -value);
            }
        }
        long[] order = new long[m.vertices];
        int components = 0;
        for (int id = 0; id < count.length; id++) {
            if (count[id] == 0 || keep[id]) continue;
            double diameter2 = 0;
            for (int k = 0; k < 3; k++) {
                double length = -box[6*id+3+k]-box[6*id+k];
                diameter2 += length*length;
            }
            if (diameter2 <= errorLimit) {
                box[6*id] = diameter2;
                order[components++] = (long) Float.floatToRawIntBits((float) diameter2) << 32 | id;
            }
        }
        Arrays.sort(order,0,components);
        int remaining = m.size;
        double largest = 0;
        for (int i = 0; i < components && remaining > target; i++) {
            int id = (int)order[i];
            if (remaining-count[id] < target) continue;
            remaining -= count[id];
            count[id] = 0;
            largest = Math.max(largest,box[6*id]);
        }
        if (remaining == m.size) return -1;
        int write = 0;
        for (int c = 0; c < m.size; c += 3) {
            if (count[root(parent,topo.point(c))] == 0) continue;
            System.arraycopy(m.indices,c,m.indices,write,3);
            write += 3;
        }
        m.size = write;
        return largest;
    }

    private static int root(int[] parent, int i) {
        while (parent[i] != i) {
            parent[i] = parent[parent[i]];
            i = parent[i];
        }
        return i;
    }
}
