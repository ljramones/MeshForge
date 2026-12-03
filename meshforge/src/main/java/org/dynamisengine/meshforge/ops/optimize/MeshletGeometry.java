package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.core.bounds.MeshletCullBounds;
import org.dynamisengine.meshforge.pack.buffer.Meshlet;

final class MeshletGeometry {
    private MeshletGeometry() {}

    static Meshlet finish(int first, int owner, int[] vertices, byte[] triangles, float[] p, int stride) {
        float minX = Float.POSITIVE_INFINITY, minY = minX, minZ = minX;
        float maxX = Float.NEGATIVE_INFINITY, maxY = maxX, maxZ = maxX;
        for (int v : vertices) {
            int k = v * stride;
            minX = Math.min(minX,p[k]); maxX = Math.max(maxX,p[k]);
            minY = Math.min(minY,p[k+1]); maxY = Math.max(maxY,p[k+1]);
            minZ = Math.min(minZ,p[k+2]); maxZ = Math.max(maxZ,p[k+2]);
        }
        var box = new Aabbf(minX,minY,minZ,maxX,maxY,maxZ);
        float x = minX * .5f + maxX * .5f, y = minY * .5f + maxY * .5f, z = minZ * .5f + maxZ * .5f;
        double radius2 = 0;
        for (int v : vertices) {
            int k = v * stride;
            double dx = (double)p[k]-x, dy = (double)p[k+1]-y, dz = (double)p[k+2]-z;
            radius2 = Math.max(radius2, dx*dx + dy*dy + dz*dz);
        }
        float radius = (float)Math.sqrt(radius2);
        if ((double)radius * radius < radius2) radius = Math.nextUp(radius);
        double[] normals = new double[triangles.length];
        double sx = 0, sy = 0, sz = 0;
        for (int i = 0; i < triangles.length; i += 3) {
            int a = vertices[Byte.toUnsignedInt(triangles[i])] * stride;
            int b = vertices[Byte.toUnsignedInt(triangles[i+1])] * stride;
            int c = vertices[Byte.toUnsignedInt(triangles[i+2])] * stride;
            double ux = (double)p[b]-p[a], uy = (double)p[b+1]-p[a+1], uz = (double)p[b+2]-p[a+2];
            double vx = (double)p[c]-p[a], vy = (double)p[c+1]-p[a+1], vz = (double)p[c+2]-p[a+2];
            double nx = uy*vz-uz*vy, ny = uz*vx-ux*vz, nz = ux*vy-uy*vx;
            double length = Math.sqrt(nx*nx + ny*ny + nz*nz);
            if (length == 0) continue;
            sx += normals[i] = nx / length;
            sy += normals[i+1] = ny / length;
            sz += normals[i+2] = nz / length;
        }
        double len = Math.sqrt(sx*sx + sy*sy + sz*sz);
        float ax = 0, ay = 0, az = 0, cutoff = 1;
        double distance = 0;
        if (len > 0) {
            ax = (float)(sx/len); ay = (float)(sy/len); az = (float)(sz/len);
            double minDot = 1;
            for (int i = 0; i < triangles.length; i += 3) {
                double nx = normals[i], ny = normals[i+1], nz = normals[i+2];
                if (nx == 0 && ny == 0 && nz == 0) continue;
                double dot = nx*ax + ny*ay + nz*az;
                minDot = Math.min(minDot, dot);
                if (dot <= 0.1) break;
                int k = vertices[Byte.toUnsignedInt(triangles[i])] * stride;
                // Place the apex behind every triangle plane.
                distance = Math.max(distance, ((x-(double)p[k])*nx + (y-(double)p[k+1])*ny + (z-(double)p[k+2])*nz) / dot);
            }
            if (minDot > 0.1) cutoff = (float)Math.sqrt(Math.max(0, 1 - minDot*minDot));
            else distance = 0;
        }
        var cull = new MeshletCullBounds(x,y,z,radius, (float)(x-ax*distance),(float)(y-ay*distance),
            (float)(z-az*distance), ax,ay,az,cutoff);
        return new Meshlet(first/3, triangles.length/3, first, triangles.length, vertices.length,
            box, owner, cull, vertices, triangles);
    }
}
