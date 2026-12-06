import java.util.Arrays;

/** Median-split triangle BVH. The nearest query reuses its caller's result and allocates nothing. */
final class TriangleBvh {
    static final class Hit {
        double squared, u, v;
        int triangle;
        void reset() { squared = Double.POSITIVE_INFINITY; triangle = -1; }
        void consider(double d, int t, double b, double c) {
            if (d < squared || (d == squared && t < triangle)) {
                squared = d; triangle = t; u = b; v = c;
            }
        }
    }

    private final float[] xyz;
    private final int[] indices, order, start, count, right;
    private final float[] bounds;
    private int used;

    TriangleBvh(SurfaceMetrics.Surface s) {
        xyz = s.positions(); indices = s.indices();
        int size = indices.length / 3;
        if (size == 0) throw new IllegalArgumentException("distance needs a nonempty surface");
        order = new int[size];
        Arrays.setAll(order, i -> i);
        int leaves = Math.ceilDiv(size, 8);
        int nodes = 2 * Integer.highestOneBit(Math.max(1, leaves-1)) * 2;
        start = new int[nodes]; count = new int[nodes]; right = new int[nodes];
        bounds = new float[6*nodes];
        build(0, size);
    }

    private int build(int first, int end) {
        int node = used++, box = 6*node;
        Arrays.fill(bounds, box, box + 3, Float.POSITIVE_INFINITY);
        Arrays.fill(bounds, box + 3, box + 6, Float.NEGATIVE_INFINITY);
        for (int i = first; i < end; ++i) {
            int corner = 3*order[i];
            for (int k = 0; k < 3; ++k) {
                int p = 3*indices[corner+k];
                for (int a = 0; a < 3; ++a) {
                    bounds[box+a] = Math.min(bounds[box+a], xyz[p+a]);
                    bounds[box+3+a] = Math.max(bounds[box+3+a], xyz[p+a]);
                }
            }
        }
        if (end-first <= 8) {
            start[node] = first; count[node] = end-first;
        } else {
            int axis = 0;
            for (int a = 1; a < 3; ++a) {
                if (bounds[box+3+a]-bounds[box+a] > bounds[box+3+axis]-bounds[box+axis]) axis = a;
            }
            int mid = (first+end)>>>1;
            partition(first, end, mid, axis);
            build(first, mid);
            right[node] = build(mid, end);
        }
        return node;
    }

    private double centroid(int triangle, int axis) {
        int i = 3*triangle;
        return (double)xyz[3*indices[i]+axis] + xyz[3*indices[i+1]+axis] + xyz[3*indices[i+2]+axis];
    }

    private void partition(int lo, int hi, int mid, int axis) {
        while (hi - lo > 1) {
            double pivot = centroid(order[(lo+hi)>>>1], axis);
            // Three-way partition handles repeated centroids and planar meshes in linear time.
            int lower = lo, i = lo, upper = hi;
            while (i < upper) {
                double value = centroid(order[i], axis);
                if (value < pivot) swap(i++, lower++);
                else if (value > pivot) swap(i, --upper);
                else ++i;
            }
            if (mid < lower) hi = lower;
            else if (mid >= upper) lo = upper;
            else return;
        }
    }

    private void swap(int a, int b) { int t = order[a]; order[a] = order[b]; order[b] = t; }

    void nearest(double x, double y, double z, Hit hit) {
        hit.reset();
        visit(0, x, y, z, hit);
    }

    private double boxDistance(int node, double x, double y, double z) {
        int b = 6*node;
        double dx = Math.max(0, Math.max(bounds[b]-x, x-bounds[b+3]));
        double dy = Math.max(0, Math.max(bounds[b+1]-y, y-bounds[b+4]));
        double dz = Math.max(0, Math.max(bounds[b+2]-z, z-bounds[b+5]));
        return dx*dx + dy*dy + dz*dz;
    }

    private void visit(int node, double x, double y, double z, Hit hit) {
        if (count[node] > 0) {
            int end = start[node] + count[node];
            for (int i = start[node]; i < end; ++i) closest(order[i], x, y, z, hit);
            return;
        }
        int near = node+1, far = right[node];
        double dn = boxDistance(near,x,y,z), df = boxDistance(far,x,y,z);
        if (df < dn) {
            int t = near; near = far; far = t;
            double d = dn; dn = df; df = d;
        }
        if (dn <= hit.squared) visit(near,x,y,z,hit);
        if (df <= hit.squared) visit(far,x,y,z,hit);
    }

    private void closest(int t, double x, double y, double z, Hit hit) {
        int a = 3*indices[3*t], b = 3*indices[3*t+1], c = 3*indices[3*t+2];
        double ax = xyz[a], ay = xyz[a+1], az = xyz[a+2];
        double bx = xyz[b]-ax, by = xyz[b+1]-ay, bz = xyz[b+2]-az;
        double cx = xyz[c]-ax, cy = xyz[c+1]-ay, cz = xyz[c+2]-az;
        double px = x-ax, py = y-ay, pz = z-az;
        double nx = by*cz-bz*cy, ny = bz*cx-bx*cz, nz = bx*cy-by*cx;
        double n2 = nx*nx+ny*ny+nz*nz;
        if (n2 != 0) {
            double u = ((py*cz-pz*cy)*nx + (pz*cx-px*cz)*ny + (px*cy-py*cx)*nz)/n2;
            double v = ((by*pz-bz*py)*nx + (bz*px-bx*pz)*ny + (bx*py-by*px)*nz)/n2;
            if (u >= 0 && v >= 0 && u+v <= 1) {
                double dot = px*nx+py*ny+pz*nz;
                hit.consider(dot*dot/n2, t, u, v);
                return;
            }
        }
        edge(hit,t,0,px,py,pz,bx,by,bz);
        edge(hit,t,1,px-bx,py-by,pz-bz,cx-bx,cy-by,cz-bz);
        edge(hit,t,2,px-cx,py-cy,pz-cz,-cx,-cy,-cz);
    }

    private static void edge(Hit hit, int t, int edge, double x, double y, double z, double dx, double dy, double dz) {
        double length = dx*dx+dy*dy+dz*dz;
        double u = length == 0 ? 0 : Math.clamp((x*dx+y*dy+z*dz)/length,0,1);
        x -= u*dx; y -= u*dy; z -= u*dz;
        hit.consider(x*x+y*y+z*z, t, edge == 0 ? u : edge == 1 ? 1-u : 0, edge == 1 ? u : edge == 2 ? 1-u : 0);
    }
}
