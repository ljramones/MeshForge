package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;

/** Single-precision face, point, edge and attribute quadrics from meshoptimizer 1.0 (MIT). */
final class CollapseQuadrics {
    // Symmetric matrix diagonal, xy/xz/yz, linear terms, constant, accumulated weight.
    static final int STRIDE = 11, WEIGHT = 10;
    private final LocalMesh m;
    private final float[] geometry, attributes, gradients;
    private final float[] q = new float[STRIDE], plane = new float[STRIDE];

    CollapseQuadrics(LocalMesh mesh, CollapseTopology topology) {
        m = mesh;
        geometry = new float[Math.multiplyExact(m.vertices, STRIDE)];
        attributes = m.width == 0 ? null : new float[geometry.length];
        gradients = m.width == 0 ? null : new float[Math.multiplyExact(m.values.length, 4)];

        for (int i = 0; i < m.size; i += 3) {
            int a = m.indices[i], b = m.indices[i+1], c = m.indices[i+2];
            triangle(q, a, b, c, 1);
            addGeometry(a);
            addGeometry(b);
            addGeometry(c);
        }
        for (int v = 0; v < m.vertices; v++) {
            if (m.position[v] != v) continue;
            int base = STRIDE*v;
            float w = geometry[base+WEIGHT]*1e-7f;
            float x = m.xyz[3*v], y = m.xyz[3*v+1], z = m.xyz[3*v+2];
            geometry[base] += w;
            geometry[base+1] += w;
            geometry[base+2] += w;
            geometry[base+6] += -x*w;
            geometry[base+7] += -y*w;
            geometry[base+8] += -z*w;
            geometry[base+9] += (x*x+y*y+z*z)*w;
            geometry[base+WEIGHT] += w;
        }
        for (int i = 0; i < m.size; i += 3) {
            int a = m.indices[i], b = m.indices[i+1], c = m.indices[i+2];
            edge(topology, a, b, c);
            edge(topology, b, c, a);
            edge(topology, c, a, b);
        }
        if (m.width != 0) {
            for (int i = 0; i < m.size; i += 3)
                attributeTriangle(m.indices[i], m.indices[i+1], m.indices[i+2]);
        }
    }

    private void addGeometry(int v) {
        add(geometry, STRIDE*m.position[v], q, 0, STRIDE);
    }

    static void add(float[] dst, int target, float[] src, int source, int length) {
        for (int k = 0; k < length; k++) dst[target+k] += src[source+k];
    }

    private static float length(float x, float y, float z) {
        return (float)Math.sqrt(x*x+y*y+z*z);
    }

    private static void fromPlane(float[] out, float a, float b, float c, float d, float w) {
        float aw = a*w, bw = b*w, cw = c*w, dw = d*w;
        out[0] = a*aw;
        out[1] = b*bw;
        out[2] = c*cw;
        out[3] = a*bw;
        out[4] = a*cw;
        out[5] = b*cw;
        out[6] = a*dw;
        out[7] = b*dw;
        out[8] = c*dw;
        out[9] = d*dw;
        out[WEIGHT] = w;
    }

    private void triangle(float[] out, int a, int b, int c, float weight) {
        triangle(out, m.xyz, a, b, c, weight);
    }

    static void triangle(float[] out, float[] p, int a, int b, int c, float weight) {
        int i = 3*a, j = 3*b, k = 3*c;
        float x = p[j]-p[i], y = p[j+1]-p[i+1], z = p[j+2]-p[i+2];
        float u = p[k]-p[i], v = p[k+1]-p[i+1], w = p[k+2]-p[i+2];
        float nx = y*w-z*v, ny = z*u-x*w, nz = x*v-y*u;
        float area = length(nx, ny, nz);
        if (area > 0) { nx /= area; ny /= area; nz /= area; }
        float d = nx*p[i]+ny*p[i+1]+nz*p[i+2];
        fromPlane(out, nx, ny, nz, -d, (float)Math.sqrt(area)*weight);
    }

    private void edge(CollapseTopology topo, int a, int b, int c) {
        byte ka = topo.kind[a], kb = topo.kind[b];
        boolean featureA = ka == CollapseTopology.BORDER || ka == CollapseTopology.SEAM;
        boolean featureB = kb == CollapseTopology.BORDER || kb == CollapseTopology.SEAM;
        if ((!featureA && !featureB) || (featureA && topo.loop[a] != b) || (featureB && topo.loopback[b] != a)) return;
        float weight = ka == CollapseTopology.BORDER || kb == CollapseTopology.BORDER ? 10f : .5f;
        float[] p = m.xyz;
        int i = 3*a, j = 3*b, k = 3*c;
        float x = p[j]-p[i], y = p[j+1]-p[i+1], z = p[j+2]-p[i+2];
        float u = p[k]-p[i], v = p[k+1]-p[i+1], w = p[k+2]-p[i+2];
        float lenSq = x*x+y*y+z*z, dot = u*x+v*y+w*z;
        float nx = u*lenSq-x*dot, ny = v*lenSq-y*dot, nz = w*lenSq-z*dot;
        float norm = length(nx, ny, nz);
        if (norm > 0) { nx /= norm; ny /= norm; nz /= norm; }
        float d = nx*p[i]+ny*p[i+1]+nz*p[i+2];
        fromPlane(q, nx, ny, nz, -d, (float)Math.sqrt(lenSq)*weight);
        triangle(plane, a, b, c, weight);
        // Keep the edge weight when combining the two constraints.
        add(q, 0, plane, 0, WEIGHT);
        addGeometry(a);
        addGeometry(b);
    }

    private void attributeTriangle(int a, int b, int c) {
        float[] p = m.xyz;
        int i = 3*a, j = 3*b, k = 3*c;
        float x = p[j]-p[i], y = p[j+1]-p[i+1], z = p[j+2]-p[i+2];
        float u = p[k]-p[i], v = p[k+1]-p[i+1], w = p[k+2]-p[i+2];
        float area = .5f*length(y*w-z*v, z*u-x*w, x*v-y*u);
        float d00 = x*x+y*y+z*z, d01 = x*u+y*v+z*w, d11 = u*u+v*v+w*w;
        float det = d00*d11-d01*d01, inv = det == 0 ? 0 : 1f/det;
        float x1 = (d11*x-d01*u)*inv, x2 = (d00*u-d01*x)*inv;
        float y1 = (d11*y-d01*v)*inv, y2 = (d00*v-d01*y)*inv;
        float z1 = (d11*z-d01*w)*inv, z2 = (d00*w-d01*z)*inv;
        Arrays.fill(q, 0);
        q[WEIGHT] = area;
        for (int h = 0; h < m.width; h++) {
            float va = m.values[a*m.width+h];
            float ab = m.values[b*m.width+h]-va, ac = m.values[c*m.width+h]-va;
            float gx = x1*ab+x2*ac, gy = y1*ab+y2*ac, gz = z1*ab+z2*ac;
            float gw = va-p[i]*gx-p[i+1]*gy-p[i+2]*gz;
            q[0] += area*(gx*gx);
            q[1] += area*(gy*gy);
            q[2] += area*(gz*gz);
            q[3] += area*(gy*gx);
            q[4] += area*(gz*gx);
            q[5] += area*(gz*gy);
            q[6] += area*(gx*gw);
            q[7] += area*(gy*gw);
            q[8] += area*(gz*gw);
            q[9] += area*(gw*gw);
            addGradient(a*m.width+h, area*gx, area*gy, area*gz, area*gw);
            addGradient(b*m.width+h, area*gx, area*gy, area*gz, area*gw);
            addGradient(c*m.width+h, area*gx, area*gy, area*gz, area*gw);
        }
        add(attributes, STRIDE*a, q, 0, STRIDE);
        add(attributes, STRIDE*b, q, 0, STRIDE);
        add(attributes, STRIDE*c, q, 0, STRIDE);
    }

    private void addGradient(int offset, float x, float y, float z, float w) {
        int i = offset*4;
        gradients[i] += x;
        gradients[i+1] += y;
        gradients[i+2] += z;
        gradients[i+3] += w;
    }

    static float evaluate(float[] quad, int i, float x, float y, float z) {
        float rx = 2*(quad[i+6]+quad[i+3]*y)+quad[i]*x;
        float ry = 2*(quad[i+7]+quad[i+5]*z)+quad[i+1]*y;
        float rz = 2*(quad[i+8]+quad[i+4]*x)+quad[i+2]*z;
        return quad[i+9]+rx*x+ry*y+rz*z;
    }

    float positionError(int a, int b) {
        int base = STRIDE*m.position[a], v = 3*b;
        float w = geometry[base+WEIGHT];
        return Math.abs(evaluate(geometry, base, m.xyz[v], m.xyz[v+1], m.xyz[v+2])) * (w == 0 ? 0 : 1f/w);
    }

    float attributeError(int a, int b) {
        int i = STRIDE*a, v = 3*b;
        float x = m.xyz[v], y = m.xyz[v+1], z = m.xyz[v+2];
        float r = evaluate(attributes, i, x, y, z);
        for (int k = 0; k < m.width; k++) {
            int g = 4*(a*m.width+k);
            float value = m.values[b*m.width+k];
            float grad = x*gradients[g]+y*gradients[g+1]+z*gradients[g+2]+gradients[g+3];
            r += value*(value*attributes[i+WEIGHT]-2*grad);
        }
        return Math.abs(r);
    }

    void update(int[] remap) {
        for (int v = 0; v < m.vertices; v++) {
            int dst = remap[v];
            if (dst == v) continue;
            if (m.position[v] == v) add(geometry, STRIDE*m.position[dst], geometry, STRIDE*v, STRIDE);
            if (m.width != 0) {
                add(attributes, STRIDE*dst, attributes, STRIDE*v, STRIDE);
                add(gradients, 4*m.width*dst, gradients, 4*m.width*v, 4*m.width);
            }
        }
    }
}
