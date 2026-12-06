import java.util.Arrays;
import java.util.Random;
import java.util.zip.CRC32C;

/** Seeded geometry and attribute measurements for meshopt-compare. Geometry units are source diagonals. */
final class SurfaceMetrics {
    record Surface(float[] positions, int[] indices, float[] normals, float[] uv) {
        Surface {
            if (positions.length % 3 != 0 || indices.length % 3 != 0
                || (normals != null && normals.length != positions.length)
                || (uv != null && uv.length != positions.length/3*2))
                throw new IllegalArgumentException("inconsistent surface streams");
        }
    }
    record Result(double max, double rms, double normalDegreesRms, double uvRms) {}

    static Result measure(Surface source, Surface result) {
        Accumulator total = new Accumulator();
        pass(source, result, total, false);
        pass(result, source, total, true);
        double scale = diagonal(source);
        return new Result(Math.sqrt(total.max)/scale, Math.sqrt(total.distance/total.samples)/scale,
            total.normals == 0 ? Double.NaN : Math.sqrt(total.angle/total.normals),
            total.uvs == 0 ? Double.NaN : Math.sqrt(total.uv/total.uvs));
    }

    private static final class Accumulator {
        double max, distance, angle, uv;
        long samples, normals, uvs;
    }

    private static double component(float[] stream, int stride, int c, int[] indices,
                                    int t, double u, double v) {
        int i = 3*t;
        double a = stream[stride*indices[i]+c];
        return a + u*(stream[stride*indices[i+1]+c]-a) + v*(stream[stride*indices[i+2]+c]-a);
    }

    private static double diagonal(Surface surface) {
        double[] min = {Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY,Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY,Double.NEGATIVE_INFINITY};
        for (int i : surface.indices) for (int c = 0; c < 3; ++c) {
            min[c] = Math.min(min[c], surface.positions[3*i+c]);
            max[c] = Math.max(max[c], surface.positions[3*i+c]);
        }
        double d = Math.hypot(Math.hypot(max[0]-min[0],max[1]-min[1]),max[2]-min[2]);
        if (!(d > 0)) throw new IllegalArgumentException("source has zero extent");
        return d;
    }

    private static double[] cumulativeArea(Surface s) {
        double[] cdf = new double[s.indices.length/3];
        double total = 0;
        for (int t = 0; t < cdf.length; ++t) {
            int a = 3*s.indices[3*t], b = 3*s.indices[3*t+1], c = 3*s.indices[3*t+2];
            double ax = s.positions[a], ay = s.positions[a+1], az = s.positions[a+2];
            double ux = s.positions[b]-ax, uy = s.positions[b+1]-ay, uz = s.positions[b+2]-az;
            double vx = s.positions[c]-ax, vy = s.positions[c+1]-ay, vz = s.positions[c+2]-az;
            double x = uy*vz-uz*vy, y = uz*vx-ux*vz, z = ux*vy-uy*vx;
            total += Math.sqrt(x*x+y*y+z*z);
            cdf[t] = total;
        }
        if (!(total > 0) || !Double.isFinite(total)) throw new IllegalArgumentException("surface has no finite positive area");
        return cdf;
    }

    private static void pass(Surface from, Surface to, Accumulator acc, boolean attributes) {
        TriangleBvh tree = new TriangleBvh(to);
        TriangleBvh.Hit hit = new TriangleBvh.Hit();
        double[] area = cumulativeArea(from);
        int samples = (int)Math.clamp(4L*area.length,100_000,4_000_000);
        Random rng = new Random(42);
        for (int sample = 0; sample < samples; ++sample) {
            double target = rng.nextDouble()*area[area.length-1];
            int lo = 0, hi = area.length-1;
            while (lo < hi) {
                int mid = (lo+hi)>>>1;
                if (area[mid] <= target) lo = mid+1;
                else hi = mid;
            }
            double root = Math.sqrt(rng.nextDouble());
            double u = root*rng.nextDouble(), v = root-u;
            double x = component(from.positions,3,0,from.indices,lo,u,v);
            double y = component(from.positions,3,1,from.indices,lo,u,v);
            double z = component(from.positions,3,2,from.indices,lo,u,v);
            tree.nearest(x,y,z,hit);
            acc.distance += hit.squared;
            acc.max = Math.max(acc.max, hit.squared);
            if (attributes) attributes(from,to,lo,u,v,hit,acc);
        }
        acc.samples += samples;
    }

    private static void attributes(Surface a, Surface b, int tri, double u, double v,
                                   TriangleBvh.Hit hit, Accumulator acc) {
        if (a.uv != null && b.uv != null) {
            for (int c=0; c<2; ++c) {
                double delta = component(a.uv,2,c,a.indices,tri,u,v)
                             - component(b.uv,2,c,b.indices,hit.triangle,hit.u,hit.v);
                acc.uv += delta*delta;
            }
            acc.uvs++;
        }
        if (a.normals != null && b.normals != null) {
            double dot=0, na=0, nb=0;
            for (int c=0; c<3; ++c) {
                double x = component(a.normals,3,c,a.indices,tri,u,v);
                double y = component(b.normals,3,c,b.indices,hit.triangle,hit.u,hit.v);
                dot += x*y; na += x*x; nb += y*y;
            }
            if (na > 0 && nb > 0) {
                double degrees = Math.toDegrees(Math.acos(Math.clamp(dot/Math.sqrt(na*nb),-1,1)));
                acc.angle += degrees*degrees;
                acc.normals++;
            }
        }
    }

    static long crc(Surface surface) {
        CRC32C crc = new CRC32C();
        for (int i : surface.indices) word(crc, i);
        for (float[] stream : new float[][]{surface.positions, surface.normals, surface.uv}) {
            if (stream != null) for (float value : stream) word(crc, Float.floatToRawIntBits(value));
        }
        return crc.getValue();
    }

    private static void word(CRC32C crc, int value) {
        crc.update(value); crc.update(value>>>8); crc.update(value>>>16); crc.update(value>>>24);
    }

    record EdgeChanges(int newBoundary, int newNonManifold) {}
    private record EdgeSets(long[] boundary, long[] nonManifold) {}

    static int newBoundaryEdges(Surface source, Surface output) {
        return edgeChanges(source, output).newBoundary();
    }

    static EdgeChanges edgeChanges(Surface source, Surface output) {
        // Compare undirected edges by position, including across attribute seams.
        Positions positions = new Positions(source.positions, output.positions);
        EdgeSets before = classifyEdges(source.indices, positions.ids(0));
        int[] ids = source.positions == output.positions ? positions.firstIds : positions.ids(1);
        EdgeSets after = classifyEdges(output.indices, ids);
        return new EdgeChanges(newEdges(before.boundary, after.boundary),
                newEdges(before.nonManifold, after.nonManifold));
    }

    private static int newEdges(long[] before, long[] after) {
        int missing = 0, j = 0;
        for (long edge : after) {
            while (j < before.length && before[j] < edge) j++;
            if (j == before.length || before[j] != edge) missing++;
        }
        return missing;
    }

    private static EdgeSets classifyEdges(int[] indices, int[] ids) {
        long[] edges = new long[indices.length];
        int n = 0;
        for (int i = 0; i < indices.length; i += 3) {
            int a = ids[indices[i]], b = ids[indices[i+1]], c = ids[indices[i+2]];
            if (a == b || b == c || a == c) continue;
            edges[n++] = edge(a,b); edges[n++] = edge(b,c); edges[n++] = edge(c,a);
        }
        Arrays.sort(edges, 0, n);
        int out = 0, singular = 0;
        long[] nonManifold = new long[16];
        for (int i = 0; i < n;) {
            int j = i+1;
            while (j < n && edges[j] == edges[i]) ++j;
            if (j == i+1) edges[out++] = edges[i];
            if (j-i > 2) {
                if (singular == nonManifold.length) nonManifold = Arrays.copyOf(nonManifold, 2*singular);
                nonManifold[singular++] = edges[i];
            }
            i = j;
        }
        return new EdgeSets(Arrays.copyOf(edges,out), Arrays.copyOf(nonManifold,singular));
    }

    private static long edge(int a, int b) {
        return (long)Math.min(a,b)<<32 | Integer.toUnsignedLong(Math.max(a,b));
    }

    private static final class Positions {
        final float[] first, second;
        final int[] slots;
        int[] firstIds;
        Positions(float[] first, float[] second) {
            this.first = first; this.second = second;
            int n = first.length/3 + (first == second ? 0 : second.length/3);
            int capacity = 2;
            while (capacity*0.7 < n) capacity = Math.multiplyExact(capacity,2);
            slots = new int[capacity];
        }
        int[] ids(int which) {
            float[] data = which == 0 ? first : second;
            int[] ids = new int[data.length/3];
            for (int i=0; i<ids.length; ++i) {
                int p = 3*i;
                float x=data[p], y=data[p+1], z=data[p+2];
                int h = (bits(x)*0x9e3779b9 + bits(y))*0x85ebca6b + bits(z);
                h = (h ^ (h>>>16))*0x7feb352d;
                int k = (h ^ (h>>>15)) & (slots.length-1);
                while (slots[k] != 0) {
                    int id=slots[k]-1, split=first.length/3;
                    float[] stored = id < split ? first : second;
                    int other = 3*(id < split ? id : id-split);
                    if (stored[other] == x && stored[other+1] == y && stored[other+2] == z) break;
                    k = (k+1) & (slots.length-1);
                }
                if (slots[k] == 0) slots[k] = 1+i+(which == 0 ? 0 : first.length/3);
                ids[i] = slots[k]-1;
            }
            if (which == 0) firstIds = ids;
            return ids;
        }
        static int bits(float v) { return v == 0 ? 0 : Float.floatToRawIntBits(v); }
    }
}
