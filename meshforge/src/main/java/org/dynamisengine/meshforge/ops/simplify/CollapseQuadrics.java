package org.dynamisengine.meshforge.ops.simplify;

/*
 * Plane and attribute quadrics adapted from meshoptimizer v1.0, by Arseny Kapoulkine.
 * MIT license, see META-INF/LICENSE-meshoptimizer.txt. Based on Garland–Heckbert
 * plane quadrics and Hoppe's appearance attributes.
 */
final class CollapseQuadrics {
    private static final int WIDTH = 11; // xx, yy, zz, xy, yz, zx, xw, yw, zw, ww, weight
    private final LocalMesh m;
    private final double[] geometry, appearance, gradient;
    private final double[] face = new double[WIDTH], attrFace = new double[WIDTH], attrGradient;

    CollapseQuadrics(LocalMesh mesh, CollapseTopology topology) {
        m = mesh;
        geometry = new double[Math.multiplyExact(m.vertices, WIDTH)];
        appearance = new double[m.width == 0 ? 0 : geometry.length];
        gradient = new double[Math.multiplyExact(m.values.length, 4)];
        attrGradient = new double[4 * m.width];
        for (int c = 0; c < m.size; c += 3) accumulateFace(c, topology);
        for (int v = 0; v < m.vertices; v++) {
            if (m.position[v] != v) continue;
            // The reference's small point quadric breaks ties on coplanar patches.
            int q = WIDTH*v, p = 3*v;
            double w = geometry[q+10]*1e-7, x = m.xyz[p], y = m.xyz[p+1], z = m.xyz[p+2];
            geometry[q] += w; geometry[q+1] += w; geometry[q+2] += w;
            geometry[q+6] -= w*x; geometry[q+7] -= w*y; geometry[q+8] -= w*z;
            geometry[q+9] += w*(x*x+y*y+z*z); geometry[q+10] += w;
        }
    }

    private void accumulateFace(int c, CollapseTopology topology) {
        int a = m.indices[c], b = m.indices[c+1], d = m.indices[c+2];
        int pa = 3*a, pb = 3*b, pd = 3*d;
        double[] p = m.xyz;
        double x = p[pa], y = p[pa+1], z = p[pa+2];
        double ux = p[pb]-x, uy = p[pb+1]-y, uz = p[pb+2]-z;
        double vx = p[pd]-x, vy = p[pd+1]-y, vz = p[pd+2]-z;
        double nx = uy*vz-uz*vy, ny = uz*vx-ux*vz, nz = ux*vy-uy*vx;
        double twiceArea = Math.sqrt(nx*nx+ny*ny+nz*nz);
        if (twiceArea == 0) return;
        double inverseArea = 1/twiceArea;
        nx *= inverseArea; ny *= inverseArea; nz *= inverseArea;
        double offset = -(nx*x+ny*y+nz*z);
        plane(face, nx, ny, nz, offset, Math.sqrt(twiceArea));
        for (int j = c; j < c+3; j++) add(geometry, WIDTH*topology.point(j), face, 0, WIDTH);
        for (int j = c; j < c+3; j++) {
            boolean border = topology.opposite[j] == -1;
            if (!border && !topology.isSeam(j)) continue;
            int k = CollapseTopology.next(j), i0 = 3*m.indices[j], i1 = 3*m.indices[k];
            double ex = p[i1]-p[i0], ey = p[i1+1]-p[i0+1], ez = p[i1+2]-p[i0+2];
            double length = Math.sqrt(ex*ex+ey*ey+ez*ez), weight = border ? 10 : .5;
            double px = (ny*ez-nz*ey)/length, py = (nz*ex-nx*ez)/length, pz = (nx*ey-ny*ex)/length;
            plane(face, px, py, pz, -(px*p[i0]+py*p[i0+1]+pz*p[i0+2]), weight*length);
            add(geometry, WIDTH*topology.point(j), face, 0, WIDTH);
            add(geometry, WIDTH*topology.point(k), face, 0, WIDTH);
            plane(face, nx, ny, nz, offset, weight*Math.sqrt(twiceArea));
            add(geometry, WIDTH*topology.point(j), face, 0, WIDTH-1);
            add(geometry, WIDTH*topology.point(k), face, 0, WIDTH-1);
        }
        if (m.width == 0) return;
        // Gradients of the two nonconstant barycentric coordinates in the face plane.
        double gx1 = (vy*nz-vz*ny)*inverseArea, gy1 = (vz*nx-vx*nz)*inverseArea, gz1 = (vx*ny-vy*nx)*inverseArea;
        double gx2 = (ny*uz-nz*uy)*inverseArea, gy2 = (nz*ux-nx*uz)*inverseArea, gz2 = (nx*uy-ny*ux)*inverseArea;
        double area = twiceArea*.5;
        java.util.Arrays.fill(attrFace, 0);
        for (int k = 0; k < m.width; k++) {
            double va = m.values[a*m.width+k], ab = m.values[b*m.width+k]-va, ad = m.values[d*m.width+k]-va;
            double gx = gx1*ab+gx2*ad, gy = gy1*ab+gy2*ad, gz = gz1*ab+gz2*ad;
            double intercept = va-gx*x-gy*y-gz*z;
            plane(face, gx, gy, gz, intercept, area);
            add(attrFace, 0, face, 0, WIDTH-1);
            attrGradient[4*k] = area*gx;
            attrGradient[4*k+1] = area*gy;
            attrGradient[4*k+2] = area*gz;
            attrGradient[4*k+3] = area*intercept;
        }
        attrFace[10] = area;
        for (int j = c; j < c+3; j++) {
            int v = m.indices[j];
            add(appearance, WIDTH*v, attrFace, 0, WIDTH);
            add(gradient, v*attrGradient.length, attrGradient, 0, attrGradient.length);
        }
    }

    private static void plane(double[] q, double a, double b, double c, double d, double w) {
        q[0]=a*a*w; q[1]=b*b*w; q[2]=c*c*w;
        q[3]=a*b*w; q[4]=b*c*w; q[5]=c*a*w;
        q[6]=a*d*w; q[7]=b*d*w; q[8]=c*d*w; q[9]=d*d*w; q[10]=w;
    }

    private static void add(double[] dest, int to, double[] source, int from, int count) {
        for (int i = 0; i < count; i++) dest[to+i] += source[from+i];
    }

    private double evaluate(double[] q, int v, int target) {
        int at = WIDTH*v, p = 3*target;
        double x = m.xyz[p], y = m.xyz[p+1], z = m.xyz[p+2];
        return q[at+9] + x*(q[at]*x+2*(q[at+3]*y+q[at+6]))
                + y*(q[at+1]*y+2*(q[at+4]*z+q[at+7]))
                + z*(q[at+2]*z+2*(q[at+5]*x+q[at+8]));
    }

    double positionError(int from, int to) {
        double w = geometry[WIDTH*from+10];
        return w == 0 ? 0 : Math.abs(evaluate(geometry, from, to))/w;
    }

    double attributeError(int from, int to) {
        int p = 3*to, g = 4*m.width*from;
        double error = evaluate(appearance, from, to), w = appearance[WIDTH*from+10];
        for (int k = 0; k < m.width; k++, g += 4) {
            double value = m.values[m.width*to+k];
            double predicted = m.xyz[p]*gradient[g] + m.xyz[p+1]*gradient[g+1] + m.xyz[p+2]*gradient[g+2] + gradient[g+3];
            error += value * (value*w-2*predicted);
        }
        return Math.abs(error);
    }

    void absorbPosition(int from, int to) { add(geometry, WIDTH*to, geometry, WIDTH*from, WIDTH); }
    void absorbAttributes(int from, int to) {
        if (m.width == 0) return;
        add(appearance, WIDTH*to, appearance, WIDTH*from, WIDTH);
        int n = 4*m.width;
        add(gradient, n*to, gradient, n*from, n);
    }
}
