package org.dynamisengine.meshforge.ops.optimize;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.JAVA_FLOAT;
import java.util.Arrays;
import java.util.List;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/** Orders cache-coherent triangle clusters front to back. Adapted from meshoptimizer v1.0
 * (Arseny Kapoulkine, MIT), based on Sander, Nehab and Barczak (2007). */
public record OptimizeOverdrawOp(float threshold) implements MeshOp {
    public OptimizeOverdrawOp {
        if (!Float.isFinite(threshold) || threshold < 1)
            throw new IllegalArgumentException("Overdraw threshold must be finite and at least 1");
    }

    @Override public String identity() { return getClass().getName() + "(threshold=" + threshold + ")"; }

    @Override public MeshData apply(MeshData mesh, MeshContext context) {
        if (mesh.topology() != Topology.TRIANGLES)
            throw new IllegalArgumentException("Overdraw ordering requires triangle lists");
        int[] indices = mesh.indicesOrNull();
        if (indices == null || indices.length == 0) return mesh;
        var attribute = mesh.attribute(AttributeSemantic.POSITION, 0);
        var positions = attribute.segment();
        int stride = attribute.format().components();
        if (attribute.format().kind() != org.dynamisengine.meshforge.core.attr.VertexFormat.ScalarKind.FLOAT || stride < 3) throw new IllegalArgumentException("Expected float XYZ positions");
        var levels = mesh.lodLevels();
        mesh.setIndices(optimizeOrder(indices, positions, stride, mesh.submeshes()));
        // Only the base triangle order changed. All LODs still address the same vertices.
        if (!levels.isEmpty()) mesh.setLodLevels(levels);
        return mesh;
    }

    /** Returns reordered oriented triangles with unchanged vertex IDs, draw ranges and gaps. */
    public int[] optimizeOrder(int[] indices, float[] positions, int stride, List<Submesh> draws) {
        return optimizeOrder(indices, MemorySegment.ofArray(positions), stride, draws);
    }

    private int[] optimizeOrder(int[] indices, MemorySegment positions, int stride, List<Submesh> draws) {
        if (stride < 3 || (positions.byteSize() / Float.BYTES) % stride != 0 || indices.length % 3 != 0)
            throw new IllegalArgumentException("Expected complete positions and triangles");
        var sorted = SubmeshRanges.ordered(draws, indices.length, true);
        int maxCount = sorted.isEmpty() ? indices.length : 0;
        for (var draw : sorted) maxCount = Math.max(maxCount, draw.indexCount());
        int[] result = indices.clone();
        if (maxCount == 0) return result;
        var work = new Clusters(positions, stride, maxCount / 3);
        if (sorted.isEmpty()) work.order(indices, result, 0, indices.length, threshold);
        else for (var draw : sorted)
            if (draw.indexCount() > 0)
                work.order(indices, result, draw.firstIndex(), draw.indexCount(), threshold);
        return result;
    }

    private static final class Clusters {
        private static final int CACHE = 16;
        final MemorySegment positions;
        final int stride;
        final float centerX, centerY, centerZ;
        final long[] stamps;
        long clock = CACHE + 1;
        final int[] hard, soft, sorted, keys;
        final float[] scores;
        final int[] histogram = new int[2048];

        Clusters(MemorySegment positions, int stride, int faces) {
            this.positions = positions;
            this.stride = stride;
            int vertexCount = Math.toIntExact(positions.byteSize() / Float.BYTES / stride);
            stamps = new long[vertexCount];
            float x = 0, y = 0, z = 0;
            for (int i = 0; i < (positions.byteSize() / Float.BYTES); i += stride) {
                x += positions.getAtIndex(JAVA_FLOAT, i);
                y += positions.getAtIndex(JAVA_FLOAT, i+1);
                z += positions.getAtIndex(JAVA_FLOAT, i+2);
            }
            centerX = x / vertexCount;
            centerY = y / vertexCount;
            centerZ = z / vertexCount;
            hard = new int[faces + 1];
            soft = new int[faces + 1];
            keys = new int[faces];
            sorted = new int[faces];
            scores = new float[faces];
        }

        int visit(int[] indices, int i) {
            long start = clock;
            int a = indices[i], b = indices[i+1], c = indices[i+2];
            if (clock - stamps[a] > CACHE) stamps[a] = clock++;
            if (clock - stamps[b] > CACHE) stamps[b] = clock++;
            if (clock - stamps[c] > CACHE) stamps[c] = clock++;
            return (int)(clock - start);
        }

        void order(int[] indices, int[] output, int start, int count, float threshold) {
            int end = start + count;
            int hardCount = 0;
            clock += CACHE + 1;
            for (int i = start; i < end; i += 3) {
                int misses = visit(indices, i);
                if (i == start || misses == 3) hard[hardCount++] = i;
            }
            hard[hardCount] = end;
            int clusters = 0;
            for (int h = 0; h < hardCount; h++) {
                int begin = hard[h], limit = hard[h+1];
                clock += CACHE + 1;
                long before = clock;
                for (int i = begin; i < limit; i += 3) visit(indices, i);
                float allowed = threshold * ((float)(clock - before) / ((limit - begin) / 3));
                soft[clusters++] = begin;
                clock += CACHE + 1;
                int misses = 0, faces = 0;
                for (int i = begin; i < limit; i += 3) {
                    misses += visit(indices, i);
                    if ((float) misses / ++faces <= allowed) {
                        soft[clusters++] = i + 3;
                        clock += CACHE + 1;
                        misses = faces = 0;
                    }
                }
                // Attach the incomplete tail to the preceding cluster.
                if (soft[clusters-1] != begin) clusters--;
            }
            soft[clusters] = end;
            float largest = 1e-3f;
            for (int c = 0; c < clusters; c++) {
                scores[c] = score(indices, soft[c], soft[c+1]);
                largest = Math.max(largest, Math.abs(scores[c]));
            }
            Arrays.fill(histogram, 0);
            for (int c = 0; c < clusters; c++) {
                keys[c] = (int)((0.5f - 0.5f * (scores[c] / largest)) * 2047 + 0.5f);
                histogram[keys[c]]++;
            }
            int offset = 0;
            for (int k = 0; k < histogram.length; k++) {
                int n = histogram[k];
                histogram[k] = offset;
                offset += n;
            }
            for (int c = 0; c < clusters; c++) sorted[histogram[keys[c]]++] = c;
            offset = start;
            for (int i = 0; i < clusters; i++) {
                int c = sorted[i], length = soft[c+1] - soft[c];
                System.arraycopy(indices, soft[c], output, offset, length);
                offset += length;
            }
        }

        float score(int[] indices, int start, int end) {
            float x = 0, y = 0, z = 0, nx = 0, ny = 0, nz = 0, area = 0;
            var p = positions;
            for (int i = start; i < end; i += 3) {
                int a = indices[i] * stride, b = indices[i+1] * stride, c = indices[i+2] * stride;
                float ux = p.getAtIndex(JAVA_FLOAT, b) - p.getAtIndex(JAVA_FLOAT, a), uy = p.getAtIndex(JAVA_FLOAT, b+1) - p.getAtIndex(JAVA_FLOAT, a+1), uz = p.getAtIndex(JAVA_FLOAT, b+2) - p.getAtIndex(JAVA_FLOAT, a+2);
                float vx = p.getAtIndex(JAVA_FLOAT, c) - p.getAtIndex(JAVA_FLOAT, a), vy = p.getAtIndex(JAVA_FLOAT, c+1) - p.getAtIndex(JAVA_FLOAT, a+1), vz = p.getAtIndex(JAVA_FLOAT, c+2) - p.getAtIndex(JAVA_FLOAT, a+2);
                float ax = uy*vz - uz*vy, ay = uz*vx - ux*vz, az = ux*vy - uy*vx;
                float weight = (float)Math.sqrt(ax*ax + ay*ay + az*az);
                area += weight;
                float third = weight / 3;
                x += (p.getAtIndex(JAVA_FLOAT, a) + p.getAtIndex(JAVA_FLOAT, b) + p.getAtIndex(JAVA_FLOAT, c)) * third;
                y += (p.getAtIndex(JAVA_FLOAT, a+1) + p.getAtIndex(JAVA_FLOAT, b+1) + p.getAtIndex(JAVA_FLOAT, c+1)) * third;
                z += (p.getAtIndex(JAVA_FLOAT, a+2) + p.getAtIndex(JAVA_FLOAT, b+2) + p.getAtIndex(JAVA_FLOAT, c+2)) * third;
                nx += ax;
                ny += ay;
                nz += az;
            }
            float invArea = area == 0 ? 0 : 1 / area;
            float length = (float)Math.sqrt(nx*nx + ny*ny + nz*nz);
            float invLength = length == 0 ? 0 : 1 / length;
            return (x*invArea - centerX) * (nx*invLength)
                 + (y*invArea - centerY) * (ny*invLength)
                 + (z*invArea - centerZ) * (nz*invLength);
        }
    }
}
