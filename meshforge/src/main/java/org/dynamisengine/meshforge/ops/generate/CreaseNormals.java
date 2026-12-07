package org.dynamisengine.meshforge.ops.generate;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import java.util.Arrays;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** Positions in different ranges are independent. Within a position, visit faces in source order. */
final class CreaseNormals {
    final MemorySegment positions;
    final int stride, shift, cornerCount;
    final int[] shadow, indices, heads, firstGroup, splitHeads, remapped;
    final double threshold;
    final NormalWeighting weighting;
    final Range[] ranges;

    static MeshData generate(MeshData mesh, MemorySegment points, int stride, int[] shadow, int[] indices,
                             int count, double threshold, NormalWeighting weighting) {
        var pass = new CreaseNormals(points, stride, shadow, indices, count, threshold, weighting);
        pass.compute();
        return pass.finish(mesh);
    }

    private CreaseNormals(MemorySegment points, int stride, int[] shadow, int[] indices, int count, double threshold, NormalWeighting weighting) {
        this.positions = points;
        this.stride = stride;
        this.shadow = shadow;
        this.indices = indices;
        cornerCount = count;
        this.threshold = threshold;
        this.weighting = weighting;
        // Coarse vertex ranges amortize task dispatch and keep neighboring triangle data local.
        int tasks = Math.min(Runtime.getRuntime().availableProcessors(), Math.max(1, shadow.length / 8192));
        int block = Math.max(1, Math.ceilDiv(shadow.length, tasks));
        shift = 32 - Integer.numberOfLeadingZeros(block - 1);
        int size = 1 << shift;
        ranges = new Range[Math.max(1, Math.ceilDiv(shadow.length, size))];
        for (int i = 0; i < ranges.length; i++)
            ranges[i] = new Range(i, Math.min(size, shadow.length - i * size), count / (3 * ranges.length));
        heads = new int[shadow.length];
        firstGroup = new int[shadow.length];
        splitHeads = new int[shadow.length];
        remapped = indices == null ? null : indices.clone();
    }

    private void compute() {
        if (ranges.length == 1) {
            for (int k = 0; k + 2 < cornerCount; k += 3) ranges[0].face(k);
            ranges[0].normalize();
            return;
        }
        for (int k = 0; k + 2 < cornerCount; k += 3) {
            int a = shadow[vertex(k)] >>> shift;
            int b = shadow[vertex(k+1)] >>> shift;
            int c = shadow[vertex(k+2)] >>> shift;
            ranges[a].enqueue(k);
            if (b != a) ranges[b].enqueue(k);
            if (c != a && c != b) ranges[c].enqueue(k);
        }
        Arrays.stream(ranges).parallel().forEach(range -> {
            for (int f = 0; f < range.faceCount; f++) range.face(range.faces[f]);
            range.normalize();
        });
    }

    private int vertex(int corner) { return indices == null ? corner : indices[corner]; }

    private MeshData finish(MeshData mesh) {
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
        var output = normals.segment();
        int width = normals.format().components();
        for (int v = 0; v < shadow.length; v++)
            ranges[shadow[v] >>> shift].writeNormal(output, v * width, firstGroup[v]);
        for (var range : ranges) {
            for (int i = 0; i < range.splitCount; i++)
                range.writeNormal(output, remapped[range.firstCorners[i]] * width, range.splitGroups[i]);
        }
        return mesh;
    }

    private final class Range {
        final int id;
        int[] faces, next;
        double[] frames;
        int faceCount, groupCount, splitCount;
        int[] firstCorners = new int[16], splitGroups = new int[16], splitNext = new int[16];

        Range(int id, int vertices, int faceCapacity) {
            this.id = id;
            faces = ranges.length > 1 ? new int[Math.max(1, faceCapacity)] : null;
            int capacity = 1 + vertices + vertices / 8;
            next = new int[capacity];
            frames = new double[Math.multiplyExact(6, capacity)];
            frames[4] = 1; // Unused group zero supplies the normal for isolated vertices.
        }

        void enqueue(int corner) {
            if (faceCount == faces.length) faces = Arrays.copyOf(faces, faceCount + 1 + faceCount / 2);
            faces[faceCount++] = corner;
        }

        void face(int k) {
            int a = vertex(k), b = vertex(k+1), c = vertex(k+2);
            int pa = a*stride, pb = b*stride, pc = c*stride;
            double ux = (double)positions.getAtIndex(JAVA_FLOAT, pb)-positions.getAtIndex(JAVA_FLOAT, pa), uy = (double)positions.getAtIndex(JAVA_FLOAT, pb+1)-positions.getAtIndex(JAVA_FLOAT, pa+1), uz = (double)positions.getAtIndex(JAVA_FLOAT, pb+2)-positions.getAtIndex(JAVA_FLOAT, pa+2);
            double vx = (double)positions.getAtIndex(JAVA_FLOAT, pc)-positions.getAtIndex(JAVA_FLOAT, pa), vy = (double)positions.getAtIndex(JAVA_FLOAT, pc+1)-positions.getAtIndex(JAVA_FLOAT, pa+1), vz = (double)positions.getAtIndex(JAVA_FLOAT, pc+2)-positions.getAtIndex(JAVA_FLOAT, pa+2);
            double x = uy*vz-uz*vy, y = uz*vx-ux*vz, z = ux*vy-uy*vx;
            double length = Math.sqrt(x*x + y*y + z*z);
            if (length == 0) return;
            double nx = x/length, ny = y/length, nz = z/length;
            if (weighting == NormalWeighting.AREA) {
                corner(a, k, nx, ny, nz, x, y, z);
                corner(b, k+1, nx, ny, nz, x, y, z);
                corner(c, k+2, nx, ny, nz, x, y, z);
            } else {
                double dot = ux*vx + uy*vy + uz*vz;
                double sa = weighting.cornerScale(length, dot);
                double sb = weighting.cornerScale(length, ux*ux + uy*uy + uz*uz - dot);
                double sc = weighting.cornerScale(length, vx*vx + vy*vy + vz*vz - dot);
                corner(a, k, nx, ny, nz, sa*x, sa*y, sa*z);
                corner(b, k+1, nx, ny, nz, sb*x, sb*y, sb*z);
                corner(c, k+2, nx, ny, nz, sc*x, sc*y, sc*z);
            }
        }

        void corner(int vertex, int corner, double nx, double ny, double nz, double x, double y, double z) {
            int position = shadow[vertex];
            if (position >>> shift != id) return;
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

        void writeNormal(MemorySegment output, int offset, int group) {
            int p = group*6 + 3;
            output.setAtIndex(JAVA_FLOAT, offset, (float)frames[p]);
            output.setAtIndex(JAVA_FLOAT, offset+1, (float)frames[p+1]);
            output.setAtIndex(JAVA_FLOAT, offset+2, (float)frames[p+2]);
        }
    }
}
