package org.dynamisengine.meshforge.ops.optimize;

import org.dynamisengine.meshforge.pack.buffer.Meshlet;

import java.util.Arrays;
import java.util.List;

/** Greedy frontier growth within one draw range. Vertex adjacency is stored in CSR form. */
final class MeshletBuilder {
    private final int[] indices, offsets, degrees, adjacent, remaining, local, frontier, seen;

    /** Reuse global vertex addressing across draws, touching only vertices referenced by each draw. */
    static final class Workspace {
        final int[] offsets, degrees, remaining, local;
        Workspace(int vertices) {
            offsets = new int[vertices];
            degrees = new int[vertices];
            remaining = new int[vertices];
            local = new int[vertices];
            Arrays.fill(local, -1);
        }
    }
    private final int start, stride;
    private final int[] sourceVertices;
    private final float[] positions, centers, normals;
    private final double inverseRadius;
    private final boolean[] emitted;
    private final TriangleSeeds seeds;
    private final int[] vertices;
    private final byte[] triangles;
    private int vertexCount, triangleCount, candidates, generation;
    private double sumX, sumY, sumZ, sumNx, sumNy, sumNz;

    MeshletBuilder(int[] indices, int start, int count, float[] positions, int stride,
                   int vertexLimit, int triangleLimit, Workspace workspace) {
        this(indices, start, count, positions, stride, vertexLimit, triangleLimit, workspace, null);
    }

    MeshletBuilder(int[] indices, int start, int count, float[] positions, int stride,
                   int vertexLimit, int triangleLimit, Workspace workspace, int[] sourceVertices) {
        this.sourceVertices = sourceVertices;
        this.indices = indices;
        this.start = start;
        this.positions = positions;
        this.stride = stride;
        offsets = workspace.offsets;
        remaining = workspace.remaining;
        local = workspace.local;
        degrees = workspace.degrees;
        for (int i = start; i < start + count; i++) degrees[indices[i]] = 0;
        for (int i = start; i < start + count; i++) degrees[indices[i]]++;
        int offset = 0;
        for (int i = start; i < start + count; i++) {
            int v = indices[i];
            if (remaining[v] == 0) {
                int p = sourceVertex(v) * stride;
                if (!Float.isFinite(positions[p]) || !Float.isFinite(positions[p+1]) || !Float.isFinite(positions[p+2])) {
                    throw new IllegalArgumentException("Non-finite meshlet position at vertex " + v);
                }
                remaining[v] = degrees[v];
                offsets[v] = offset;
                offset += degrees[v];
                local[v] = offsets[v]; // insertion cursor until CSR construction completes
            }
        }
        adjacent = new int[count];
        centers = new float[count];
        normals = new float[count];
        double doubledArea = 0;
        for (int i = 0; i < count; i += 3) {
            int a = indices[start+i], b = indices[start+i+1], c = indices[start+i+2];
            adjacent[local[a]++] = i / 3;
            adjacent[local[b]++] = i / 3;
            adjacent[local[c]++] = i / 3;
            int pa = sourceVertex(a)*stride, pb = sourceVertex(b)*stride, pc = sourceVertex(c)*stride;
            double ux = (double)positions[pb]-positions[pa], uy = (double)positions[pb+1]-positions[pa+1], uz = (double)positions[pb+2]-positions[pa+2];
            double vx = (double)positions[pc]-positions[pa], vy = (double)positions[pc+1]-positions[pa+1], vz = (double)positions[pc+2]-positions[pa+2];
            double nx = uy*vz-uz*vy, ny = uz*vx-ux*vz, nz = ux*vy-uy*vx;
            double area = Math.sqrt(nx*nx+ny*ny+nz*nz);
            if (area > 0) {
                normals[i] = (float)(nx/area);
                normals[i+1] = (float)(ny/area);
                normals[i+2] = (float)(nz/area);
                doubledArea += area;
            }
            for (int axis = 0; axis < 3; axis++) {
                centers[i+axis] = (float)(((double)positions[pa+axis] + positions[pb+axis]
                    + positions[pc+axis]) / 3);
            }
        }
        inverseRadius = doubledArea == 0 ? 0 : 2 / Math.sqrt(1.5 * doubledArea / count * triangleLimit);
        emitted = new boolean[count / 3];
        frontier = new int[emitted.length];
        seen = new int[emitted.length];
        for (int i = start; i < start + count; i++) local[indices[i]] = -1;
        seeds = new TriangleSeeds(centers, emitted);
        vertices = new int[vertexLimit];
        triangles = new byte[triangleLimit*3];
    }

    private int sourceVertex(int v) {
        return sourceVertices == null ? v : sourceVertices[v];
    }

    void build(int owner, List<Meshlet> result, int[] ordered) {
        build(owner, result, ordered, start);
    }

    void build(int owner, List<Meshlet> result, int[] ordered, int outputStart) {
        int write = outputStart;
        double x = centers[0], y = centers[1], z = centers[2];
        while (write < outputStart + centers.length) {
            generation++;
            int current = seeds.nearest(x,y,z);
            while (true) {
                add(current);
                x = sumX/triangleCount; y = sumY/triangleCount; z = sumZ/triangleCount;
                if (triangleCount * 3 == triangles.length) break;
                current = bestNeighbor(x,y,z);
                if (current < 0) {
                    if (vertexCount + 3 > vertices.length) break;
                    current = seeds.nearest(x,y,z);
                    if (current < 0) break;
                }
            }
            int[] globalVertices = Arrays.copyOf(vertices, vertexCount);
            if (sourceVertices != null) {
                for (int i = 0; i < globalVertices.length; i++) globalVertices[i] = sourceVertices[globalVertices[i]];
            }
            var meshlet = MeshletGeometry.finish(write, owner, globalVertices,
                Arrays.copyOf(triangles, triangleCount*3), positions, stride);
            meshlet.writeGlobalIndices(ordered,write);
            result.add(meshlet);
            write += triangleCount * 3;
            for (int v = 0; v < vertexCount; v++) local[vertices[v]] = -1;
            vertexCount = triangleCount = candidates = 0;
            sumX = sumY = sumZ = sumNx = sumNy = sumNz = 0;
        }
    }

    private void add(int t) {
        emitted[t] = true;
        seeds.remove(t);
        int c = t * 3;
        sumNx += normals[c]; sumNy += normals[c+1]; sumNz += normals[c+2];
        sumX += centers[c]; sumY += centers[c+1]; sumZ += centers[c+2];
        for (int k = 0; k < 3; k++) {
            int v = indices[start+c+k];
            if (local[v] < 0) {
                local[v] = vertexCount;
                vertices[vertexCount++] = v;
                // A high-valence pole is a poor spatial neighborhood. Follow the other corners
                // or the centroid tree to avoid repeatedly scanning the entire fan.
                int end = degrees[v] > 256 ? offsets[v] : offsets[v] + degrees[v];
                for (int a = offsets[v]; a < end; a++) {
                    int neighbor = adjacent[a];
                    if (!emitted[neighbor] && seen[neighbor] != generation) {
                        seen[neighbor] = generation;
                        frontier[candidates++] = neighbor;
                    }
                }
            }
            remaining[v]--;
            triangles[triangleCount*3+k] = (byte)local[v];
        }
        triangleCount++;
    }

    private int bestNeighbor(double x, double y, double z) {
        int best = -1, bestPriority = Integer.MAX_VALUE;
        double bestDistance = Double.POSITIVE_INFINITY;
        double length = Math.sqrt(sumNx*sumNx + sumNy*sumNy + sumNz*sumNz);
        double scale = length == 0 ? 0 : 1/length;
        double nx = sumNx*scale, ny = sumNy*scale, nz = sumNz*scale;
        int count = candidates;
        for (int i = 0; i < count; i++) {
            int t = frontier[i];
            if (emitted[t]) {
                frontier[i--] = frontier[--count];
                continue;
            }
            int p = t*3;
            int a = indices[start+p], b = indices[start+p+1], c = indices[start+p+2];
            // A negative local ID marks a vertex missing from this meshlet.
            int newA = local[a] >>> 31, newB = local[b] >>> 31, newC = local[c] >>> 31;
            int added = newA + (a == b ? 0 : newB) + (c == a || c == b ? 0 : newC);
            if (vertexCount + added > vertices.length) continue;
            int twoRemaining = (remaining[a] == 2 ? 1 : 0) + (remaining[b] == 2 ? 1 : 0) + (remaining[c] == 2 ? 1 : 0);
            int priority = added == 0 ? 0 : remaining[a] == 1 || remaining[b] == 1 || remaining[c] == 1 ? 1 : added
                + (twoRemaining >= 2 ? 1 : 2);
            if (priority > bestPriority) continue;
            double dx = centers[p]-x, dy = centers[p+1]-y, dz = centers[p+2]-z;
            // meshoptimizer's normal-coherence score at cone_weight 0.25.
            double spread = normals[p]*nx + normals[p+1]*ny + normals[p+2]*nz;
            double distance = (1 + .75*inverseRadius*Math.sqrt(dx*dx + dy*dy + dz*dz)) * (1 - .25*spread);
            if (priority < bestPriority || distance < bestDistance) {
                best = t;
                bestPriority = priority;
                bestDistance = distance;
            }
        }
        candidates = count;
        return best;
    }
}
