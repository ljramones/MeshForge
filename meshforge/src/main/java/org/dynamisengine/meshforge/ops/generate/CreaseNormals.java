package org.dynamisengine.meshforge.ops.generate;

import java.util.Arrays;
import java.util.concurrent.Executor;
import org.dynamisengine.meshforge.ops.parallel.MeshRegions;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** Positions in different ranges are independent. Within a position, visit faces in source order. */
final class CreaseNormals {
    final float[] positions;
    final int stride, cornerCount;
    final int[] shadow, indices, heads, firstGroup;
    final VertexFaceRanges.Owners owners;
    final MeshRegions draws;
    private int[] remapped, splitHeads;
    final double threshold;
    final NormalWeighting weighting;
    final Range[] ranges;

    static MeshData generate(MeshData mesh, float[] points, int stride, int[] shadow, int[] indices,
                             int count, double threshold, NormalWeighting weighting, Executor executor) {
        var pass = new CreaseNormals(mesh, points, stride, shadow, indices, count, threshold, weighting);
        pass.compute(executor);
        return pass.finish(mesh, executor);
    }

    private CreaseNormals(MeshData mesh, float[] points, int stride, int[] shadow, int[] indices, int count, double threshold, NormalWeighting weighting) {
        this.positions = points;
        this.stride = stride;
        this.shadow = shadow;
        owners = new VertexFaceRanges.Owners(mesh, shadow);
        draws = MeshRegions.faces(mesh);
        this.indices = indices;
        cornerCount = count;
        this.threshold = threshold;
        this.weighting = weighting;
        ranges = new Range[owners.count];
        for (int i = 0; i < ranges.length; i++)
            ranges[i] = new Range(i, owners.vertices(i));
        heads = new int[shadow.length];
        firstGroup = new int[shadow.length];
    }

    private void compute(Executor executor) {
        if (ranges.length == 1 || MeshRegions.singleWorker(executor)) {
            // Same draw regions and position owners. With one writer the source-order traversal
            // can deliver corners directly, without materializing the per-owner face lists.
            for (int draw = 0; draw < draws.count(); draw++)
                for (int k = 3 * draws.start(draw); k < 3 * draws.end(draw); k += 3) face(k, null);
            for (var range : ranges) range.normalize();
            return;
        }
        var incident = new VertexFaceRanges(shadow, indices, cornerCount, owners, draws);
        MeshRegions.run(executor, ranges.length, r -> {
            int[] faces = incident.faces(r);
            Range range = ranges[r];
            for (int f = 0; f < incident.sizes[r]; f++) face(faces[f], range);
            range.normalize();
        });
    }

    private int vertex(int corner) { return indices == null ? corner : indices[corner]; }

    private MeshData finish(MeshData mesh, Executor executor) {
        int splits = 0;
        for (var range : ranges) splits += range.splitCount;
        if (splits != 0) {
            int[] originals = new int[splits];
            int added = 0;
            // A negative marker points to the first corner requiring this duplicate. Number
            // duplicates in index order, independently of task scheduling.
            for (int k = 0; k < cornerCount; k++) {
                if (remapped[k] >= 0) continue;
                int first = ~remapped[k];
                if (first == k) {
                    originals[added] = indices[k];
                    remapped[k] = shadow.length + added++;
                } else remapped[k] = remapped[first];
            }
            mesh = CornerGroups.duplicateVertices(mesh, remapped, originals);
        }
        var normals = RecalculateNormalsOp.normals(mesh);
        float[] output = normals.rawFloatArrayOrNull();
        int width = normals.format().components();
        int blocks = MeshRegions.vertexBlocks(shadow.length);
        MeshRegions.run(executor, blocks, r -> {
            int start = r * MeshRegions.BLOCK;
            int end = blocks == 1 ? shadow.length : start + Math.min(MeshRegions.BLOCK, shadow.length - start);
            for (int v = start; v < end; v++)
                ranges[owners.region(shadow[v])].writeNormal(output, v * width, firstGroup[v]);
        });
        for (var range : ranges) {
            for (int i = 0; i < range.splitCount; i++)
                range.writeNormal(output, remapped[range.firstCorners[i]] * width, range.splitGroups[i]);
        }
        return mesh;
    }

    private synchronized void prepareSplits() {
        if (remapped == null) {
            remapped = indices.clone();
            splitHeads = new int[shadow.length];
        }
    }

    private void face(int k, Range owner) {
        int a = vertex(k), b = vertex(k+1), c = vertex(k+2);
        int pa = a*stride, pb = b*stride, pc = c*stride;
        double ux = (double)positions[pb]-positions[pa], uy = (double)positions[pb+1]-positions[pa+1], uz = (double)positions[pb+2]-positions[pa+2];
        double vx = (double)positions[pc]-positions[pa], vy = (double)positions[pc+1]-positions[pa+1], vz = (double)positions[pc+2]-positions[pa+2];
        double x = uy*vz-uz*vy, y = uz*vx-ux*vz, z = ux*vy-uy*vx;
        double length = Math.sqrt(x*x + y*y + z*z);
        if (length == 0) return;
        double nx = x/length, ny = y/length, nz = z/length;
        if (weighting == NormalWeighting.AREA) {
            deliver(owner, a, k, nx, ny, nz, x, y, z);
            deliver(owner, b, k+1, nx, ny, nz, x, y, z);
            deliver(owner, c, k+2, nx, ny, nz, x, y, z);
        } else {
            double dot = ux*vx + uy*vy + uz*vz;
            double sa = weighting.cornerScale(length, dot);
            double sb = weighting.cornerScale(length, ux*ux + uy*uy + uz*uz - dot);
            double sc = weighting.cornerScale(length, vx*vx + vy*vy + vz*vz - dot);
            deliver(owner, a, k, nx, ny, nz, sa*x, sa*y, sa*z);
            deliver(owner, b, k+1, nx, ny, nz, sb*x, sb*y, sb*z);
            deliver(owner, c, k+2, nx, ny, nz, sc*x, sc*y, sc*z);
        }
    }

    private void deliver(Range owner, int vertex, int corner, double nx, double ny, double nz,
                         double x, double y, double z) {
        int position = shadow[vertex];
        int id = owners.region(position);
        if (owner == null) owner = ranges[id];
        else if (owner.id != id) return;
        owner.corner(position, vertex, corner, nx, ny, nz, x, y, z);
    }

    private final class Range {
        final int id;
        int[] next;
        double[] frames;
        int groupCount, splitCount;
        int[] firstCorners = new int[16], splitGroups = new int[16], splitNext = new int[16];

        Range(int id, int vertices) {
            this.id = id;
            int capacity = 1 + vertices + vertices / 8;
            next = new int[capacity];
            frames = new double[Math.multiplyExact(6, capacity)];
            frames[4] = 1; // Unused group zero supplies the normal for isolated vertices.
        }

        void corner(int position, int vertex, int corner, double nx, double ny, double nz, double x, double y, double z) {
            int group = heads[position];
            while (group != 0) {
                int p = group * 6;
                if (!(frames[p]*nx + frames[p+1]*ny + frames[p+2]*nz < threshold)) break;
                group = next[group];
            }
            if (group == 0) group = newGroup(position, nx, ny, nz);
            int p = group * 6 + 3;
            frames[p] += x;
            frames[p+1] += y;
            frames[p+2] += z;
            if (firstGroup[vertex] == group) return;
            if (firstGroup[vertex] == 0) firstGroup[vertex] = group;
            else split(vertex, group, corner);
        }

        private int newGroup(int position, double x, double y, double z) {
            int group = ++groupCount;
            if (group == next.length) {
                int size = Math.addExact(group, 1 + group / 2);
                next = Arrays.copyOf(next, size);
                frames = Arrays.copyOf(frames, Math.multiplyExact(6, size));
            }
            next[group] = heads[position];
            heads[position] = group;
            frames[group*6] = x;
            frames[group*6+1] = y;
            frames[group*6+2] = z;
            return group;
        }

        private void split(int vertex, int group, int corner) {
            if (splitCount == 0) prepareSplits();
            int split = splitHeads[vertex] - 1;
            while (split >= 0 && splitGroups[split] != group) split = splitNext[split];
            if (split < 0) {
                split = splitCount++;
                if (split == firstCorners.length) {
                    int size = Math.multiplyExact(split, 2);
                    firstCorners = Arrays.copyOf(firstCorners, size);
                    splitGroups = Arrays.copyOf(splitGroups, size);
                    splitNext = Arrays.copyOf(splitNext, size);
                }
                firstCorners[split] = corner;
                splitGroups[split] = group;
                splitNext[split] = splitHeads[vertex] - 1;
                splitHeads[vertex] = split + 1;
            }
            remapped[corner] = ~firstCorners[split];
        }

        void normalize() {
            for (int g = 1; g <= groupCount; g++) {
                int p = g*6+3;
                double x = frames[p], y = frames[p+1], z = frames[p+2];
                double length = Math.sqrt(x*x + y*y + z*z);
                if (length > 0) {
                    frames[p] = x/length;
                    frames[p+1] = y/length;
                    frames[p+2] = z/length;
                } else frames[p+1] = 1;
            }
        }

        void writeNormal(float[] output, int offset, int group) {
            int p = group*6 + 3;
            output[offset] = (float)frames[p];
            output[offset+1] = (float)frames[p+1];
            output[offset+2] = (float)frames[p+2];
        }
    }
}
