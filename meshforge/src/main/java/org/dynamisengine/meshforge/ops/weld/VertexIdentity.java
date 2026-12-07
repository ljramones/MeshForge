package org.dynamisengine.meshforge.ops.weld;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.ArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import java.util.function.IntConsumer;
import org.dynamisengine.meshforge.ops.parallel.MeshRegions;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** First-reference remapping adapted from meshoptimizer v1.0 indexgenerator.cpp (Arseny Kapoulkine, MIT). */
final class VertexIdentity {
    // Materializing and hashing rich attribute rows amortizes dispatch; a direct XYZ key does not.
    private static final int PARALLEL_ATTRIBUTE_WORDS = 1 << 20;

    private VertexIdentity() {}

    private static void visitBlocks(Executor executor, int blocks, int materializedWords, IntConsumer job) {
        if (materializedWords >= PARALLEL_ATTRIBUTE_WORDS && !MeshRegions.singleWorker(executor)) {
            MeshRegions.run(executor, blocks, job);
        } else {
            for (int block = 0; block < blocks; block++) job.accept(block);
        }
    }

    static ExactWeldOp.Remap remap(MeshData mesh, boolean positionOnly, int[] shadow) {
        return remap(mesh, positionOnly, shadow, ForkJoinPool.commonPool());
    }

    static ExactWeldOp.Remap remap(MeshData mesh, boolean positionOnly, int[] shadow, Executor executor) {
        int vertices = mesh.vertexCount();
        int[] indices = mesh.indicesOrNull();
        int corners = indices == null ? vertices : indices.length;
        int[] remap = new int[vertices];
        Arrays.fill(remap, -1);
        if (corners == 0) return new ExactWeldOp.Remap(remap, 0);
        Words words = Words.of(mesh, positionOnly, executor);
        int limit = Math.min(corners, vertices);
        long slots = limit + (long)limit / 4;
        if (slots > (1 << 30)) throw new IllegalArgumentException("Vertex hash table too large");
        int capacity = 1;
        while (capacity < slots) capacity <<= 1;
        int[] table = new int[capacity]; // representative index + 1
        int mask = capacity - 1;
        // Hash independently in vertex order. Insert in corner order to preserve the native remap.
        int[] hashes = null;
        int blocks = MeshRegions.vertexBlocks(vertices);
        if (blocks > 1 && !positionOnly) {
            int[] computed = new int[vertices];
            visitBlocks(executor, blocks, words.rows == null ? 0 : words.rows.length, r -> {
                int start = r * MeshRegions.BLOCK;
                int end = start + Math.min(MeshRegions.BLOCK, vertices - start);
                for (int v = start; v < end; v++) computed[v] = words.hash(v);
            });
            hashes = computed;
        }
        int unique = 0;
        for (int i = 0; i < corners; i++) {
            int vertex = indices == null ? i : indices[i];
            int mapped = remap[vertex];
            if (mapped == -1) {
                int slot = (hashes == null ? words.hash(vertex) : hashes[vertex]) & mask;
                for (int step = 1; ; step++) {
                    int other = table[slot] - 1;
                    if (other == -1) {
                        table[slot] = vertex + 1;
                        mapped = positionOnly ? vertex : unique;
                        unique++;
                        break;
                    }
                    if (words.equal(vertex, other)) {
                        mapped = remap[other];
                        break;
                    }
                    slot = (slot + step) & mask;
                }
                remap[vertex] = mapped;
            }
            if (shadow != null) shadow[i] = mapped;
        }
        return new ExactWeldOp.Remap(remap, unique);
    }

    // Read the common three-float key directly. For mixed formats, build one raw word per
    // authoring component in schema order, followed by the available morph triples.
    private record Words(float[] xyz, int[] rows, int width) {
        static Words of(MeshData mesh, boolean positionOnly, Executor executor) {
            if (positionOnly || (mesh.schema().attributeCount() == 1 && mesh.morphTargets().isEmpty()
                    && mesh.has(AttributeSemantic.POSITION, 0))) {
                var pos = mesh.attribute(AttributeSemantic.POSITION, 0);
                if (pos.format() == VertexFormat.F32x3) return new Words(pos.rawFloatArrayOrNull(), null, 3);
                if (positionOnly) {
                    int count = pos.format().components();
                    int[] rows = new int[Math.multiplyExact(mesh.vertexCount(), count)];
                    writeAttribute(rows, count, 0, pos, 0, mesh.vertexCount());
                    return new Words(null, rows, count);
                }
            }
            var attributes = mesh.schema().entries().stream().map(e -> mesh.attribute(e.getKey()))
                .toArray(VertexAttributeView[]::new);
            var deltas = new ArrayList<FloatBuffer>();
            for (var morph : mesh.morphTargets()) {
                deltas.add(morph.positionView());
                var normals = morph.normalView();
                var tangents = morph.tangentView();
                if (normals != null) deltas.add(normals);
                if (tangents != null) deltas.add(tangents);
            }
            int components = 3 * deltas.size();
            for (var attr : attributes) components += attr.format().components();
            int width = components;
            int vertices = mesh.vertexCount();
            int[] rows = new int[Math.multiplyExact(vertices, width)];
            int blocks = MeshRegions.vertexBlocks(vertices);
            visitBlocks(executor, blocks, rows.length, r -> {
                int start = r * MeshRegions.BLOCK;
                int end = blocks == 1 ? vertices : start + Math.min(MeshRegions.BLOCK, vertices - start);
                int offset = 0;
                for (var attr : attributes) {
                    writeAttribute(rows, width, offset, attr, start, end);
                    offset += attr.format().components();
                }
                for (var delta : deltas) {
                    for (int v = start; v < end; v++) {
                        for (int c = 0; c < 3; c++)
                            rows[v * width + offset + c] = Float.floatToRawIntBits(delta.get(3 * v + c));
                    }
                    offset += 3;
                }
            });
            return new Words(null, rows, width);
        }

        static void writeAttribute(int[] rows, int width, int offset, VertexAttributeView attr, int start, int end) {
            int count = attr.format().components();
            float[] floats = attr.rawFloatArrayOrNull();
            int[] ints = attr.rawIntArrayOrNull();
            for (int v = start; v < end; v++) {
                int dest = v * width + offset;
                for (int c = 0; c < count; c++) {
                    rows[dest + c] = floats != null ? Float.floatToRawIntBits(floats[v * count + c])
                        : ints != null ? ints[v * count + c] : attr.getInt(v, c);
                }
            }
        }

        int hash(int v) {
            int p = v * width;
            int h;
            if (xyz != null) {
                h = Float.floatToRawIntBits(xyz[p]) * 0x8da6b343
                    ^ Float.floatToRawIntBits(xyz[p+1]) * 0xd8163841
                    ^ Float.floatToRawIntBits(xyz[p+2]) * 0xcb1ab31f;
            } else {
                h = 0;
                for (int c = 0; c < width; c++) h = Integer.rotateLeft(h, 5) ^ rows[p+c] * 0x9e3779b1;
            }
            h ^= h >>> 16;
            h *= 0x85ebca6b;
            return h ^ (h >>> 13);
        }

        boolean equal(int v, int other) {
            int p = v * width, q = other * width;
            if (xyz != null) {
                return Float.floatToRawIntBits(xyz[p]) == Float.floatToRawIntBits(xyz[q])
                    && Float.floatToRawIntBits(xyz[p+1]) == Float.floatToRawIntBits(xyz[q+1])
                    && Float.floatToRawIntBits(xyz[p+2]) == Float.floatToRawIntBits(xyz[q+2]);
            }
            return Arrays.equals(rows, p, p+width, rows, q, q+width);
        }
    }
}
