package org.dynamisengine.meshforge.ops.weld;

import java.lang.foreign.MemorySegment;
import static java.lang.foreign.ValueLayout.JAVA_INT;
import java.nio.FloatBuffer;
import java.util.Arrays;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** First-reference remapping adapted from meshoptimizer v1.0 indexgenerator.cpp (Arseny Kapoulkine, MIT). */
final class VertexIdentity {
    private VertexIdentity() {}

    static ExactWeldOp.Remap remap(MeshData mesh, boolean positionOnly, int[] shadow) {
        int vertices = mesh.vertexCount();
        var indices = mesh.indexSegmentOrNull();
        int corners = indices == null ? vertices : Math.toIntExact(indices.byteSize() / Integer.BYTES);
        int[] remap = new int[vertices];
        Arrays.fill(remap, -1);
        if (corners == 0) return new ExactWeldOp.Remap(remap, 0);
        Words words = Words.of(mesh, positionOnly);
        int limit = Math.min(corners, vertices);
        long slots = limit + (long)limit / 4;
        if (slots > (1 << 30)) throw new IllegalArgumentException("Vertex hash table too large");
        int capacity = 1;
        while (capacity < slots) capacity <<= 1;
        int[] table = new int[capacity]; // representative index + 1
        int mask = capacity - 1;
        int unique = 0;
        for (int i = 0; i < corners; i++) {
            int vertex = indices == null ? i : indices.getAtIndex(JAVA_INT, i);
            int mapped = remap[vertex];
            if (mapped == -1) {
                int slot = words.hash(vertex) & mask;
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
    private record Words(MemorySegment xyz, int[] rows, int width) {
        static Words of(MeshData mesh, boolean positionOnly) {
            if (positionOnly || (mesh.schema().attributeCount() == 1 && mesh.morphTargets().isEmpty()
                    && mesh.has(AttributeSemantic.POSITION, 0))) {
                var pos = mesh.attribute(AttributeSemantic.POSITION, 0);
                if (pos.format() == VertexFormat.F32x3) return new Words(pos.segment(), null, 3);
                if (positionOnly) {
                    int count = pos.format().components();
                    int[] rows = new int[Math.multiplyExact(mesh.vertexCount(), count)];
                    writeAttribute(rows, count, 0, pos);
                    return new Words(null, rows, count);
                }
            }
            int width = 0;
            for (var entry : mesh.schema().entries()) width += entry.getValue().components();
            for (var morph : mesh.morphTargets()) {
                width += 3;
                if (morph.normalView() != null) width += 3;
                if (morph.tangentView() != null) width += 3;
            }
            int[] rows = new int[Math.multiplyExact(mesh.vertexCount(), width)];
            int offset = 0;
            for (var entry : mesh.schema().entries()) {
                writeAttribute(rows, width, offset, mesh.attribute(entry.getKey()));
                offset += entry.getValue().components();
            }
            for (var morph : mesh.morphTargets()) {
                offset = writeMorph(rows, width, offset, morph.positionView());
                offset = writeMorph(rows, width, offset, morph.normalView());
                offset = writeMorph(rows, width, offset, morph.tangentView());
            }
            return new Words(null, rows, width);
        }

        static void writeAttribute(int[] rows, int width, int offset, VertexAttributeView attr) {
            int count = attr.format().components();
            var data = attr.segment();
            boolean word = attr.format().kind() == VertexFormat.ScalarKind.FLOAT || attr.format().kind() == VertexFormat.ScalarKind.INT;
            for (int v = 0; v < attr.vertexCount(); v++) {
                int dest = v * width + offset;
                for (int c = 0; c < count; c++) {
                    rows[dest + c] = word ? data.getAtIndex(JAVA_INT, (long) v * count + c) : attr.getInt(v, c);
                }
            }
        }

        static int writeMorph(int[] rows, int width, int offset, FloatBuffer data) {
            if (data == null) return offset;
            for (int i = 0; i < data.remaining(); i++)
                rows[(i / 3) * width + offset + i % 3] = Float.floatToRawIntBits(data.get(i));
            return offset + 3;
        }

        int hash(int v) {
            int p = v * width;
            int h;
            if (xyz != null) {
                h = xyz.getAtIndex(JAVA_INT, p) * 0x8da6b343
                    ^ xyz.getAtIndex(JAVA_INT, p+1) * 0xd8163841
                    ^ xyz.getAtIndex(JAVA_INT, p+2) * 0xcb1ab31f;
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
                return xyz.getAtIndex(JAVA_INT, p) == xyz.getAtIndex(JAVA_INT, q)
                    && xyz.getAtIndex(JAVA_INT, p+1) == xyz.getAtIndex(JAVA_INT, q+1)
                    && xyz.getAtIndex(JAVA_INT, p+2) == xyz.getAtIndex(JAVA_INT, q+2);
            }
            return Arrays.equals(rows, p, p+width, rows, q, q+width);
        }
    }
}
