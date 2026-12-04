package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** ASCII Geomview OFF, including homogeneous and attributed vertices. */
public final class OffMeshLoader {
    private OffMeshLoader() {}

    public static MeshData load(Path path) throws IOException {
        return load(path, MeshLoadOptions.defaults());
    }

    static MeshData load(Path path, MeshLoadOptions options) throws IOException {
        try (var reader = Files.newBufferedReader(path)) {
            return read(reader, options);
        } catch (IOException | RuntimeException ex) {
            throw new IOException(path + ": " + ex.getMessage(), ex);
        }
    }

    public static MeshData load(Reader reader) throws IOException {
        try {
            return read(new BufferedReader(reader), MeshLoadOptions.defaults());
        } catch (NumberFormatException ex) {
            throw new IOException("Invalid OFF number", ex);
        }
    }

    private static MeshData read(BufferedReader reader, MeshLoadOptions options) throws IOException {
        String[] header = line(reader);
        String type = header[0];
        if (!type.matches("(ST)?C?N?4?n?OFF")) throw new IOException("Invalid OFF header");
        boolean homogeneous = type.contains("4"), normal = type.contains("N");
        boolean color = type.contains("C"), uv = type.startsWith("ST");
        int start = 1;
        String[] counts = header;
        if (counts.length == start) { counts = line(reader); start = 0; }
        int dimension = 3;
        if (type.contains("n")) {
            dimension = Integer.parseInt(counts[start++]);
            if (dimension < 1) throw new IOException("OFF dimension must be positive");
            if (start == counts.length) { counts = line(reader); start = 0; }
        }
        if (counts.length - start < 2) throw new IOException("Missing OFF counts");
        int vertices = Integer.parseInt(counts[start]), faces = Integer.parseInt(counts[start+1]);
        long stride = 12 + (normal ? 12 : 0) + (color ? 16 : 0) + (uv ? 8 : 0);
        options.geometry(vertices, 3L*faces, stride);
        var schema = VertexSchema.builder().add(POSITION, VertexFormat.F32x3);
        if (normal) schema.add(NORMAL, VertexFormat.F32x3);
        if (color) schema.add(COLOR, VertexFormat.F32x4);
        if (uv) schema.add(UV, VertexFormat.F32x2);
        // Stage only vertex rows actually read, including when the caller supplies a Reader without a known size.
        var rows = new FloatAccumulator();
        float[] row = new float[(int)stride / Float.BYTES];
        for (int i = 0; i < vertices; i++) {
            String[] fields = line(reader);
            long minimum = (long)dimension + (homogeneous ? 1 : 0) + (normal ? 3 : 0) + (color ? 3 : 0) + (uv ? 2 : 0);
            if (fields.length < minimum) throw new IOException("Incomplete OFF vertex");
            float w = homogeneous ? Float.parseFloat(fields[dimension]) : 1;
            if (w == 0) throw new IOException("Zero homogeneous OFF coordinate");
            for (int k = 0; k < Math.min(dimension, 3); k++) row[k] = Float.parseFloat(fields[k]) / w;
            int src = dimension + (homogeneous ? 1 : 0), dst = 3;
            if (normal) for (int k = 0; k < 3; k++) row[dst++] = Float.parseFloat(fields[src++]);
            if (color) {
                int channels = fields.length - src - (uv ? 2 : 0);
                if (channels != 3 && channels != 4) throw new IOException("Invalid OFF color");
                float scale = 1;
                for (int k = 0; k < channels; k++) {
                    row[dst+k] = Float.parseFloat(fields[src++]);
                    if (row[dst+k] > 1) scale = 255;
                }
                for (int k = 0; k < channels; k++) row[dst+k] /= scale;
                if (channels == 3) row[dst+3] = 1;
                dst += 4;
            }
            if (uv) {
                row[dst] = Float.parseFloat(fields[src]);
                row[dst + 1] = 1f - Float.parseFloat(fields[src + 1]);
            }
            rows.add(row);
        }
        var mesh = new MeshData(schema.build(), vertices);
        for (int i = 0; i < vertices; i++) {
            int offset = i * row.length;
            for (var entry : mesh.schema().entries()) {
                int width = entry.getValue().components();
                System.arraycopy(rows.data, offset, mesh.attribute(entry.getKey()).rawFloatArrayOrNull(), i*width, width);
                offset += width;
            }
        }
        var indices = new PolygonFaces.Indices();
        for (int i = 0; i < faces; i++) {
            String[] fields = line(reader);
            int n = Integer.parseInt(fields[0]);
            if (n < 3 || n >= fields.length) throw new IOException("Incomplete OFF face");
            options.geometry(vertices, indices.size + 3L*(n-2), stride);
            int[] face = new int[n];
            for (int j = 0; j < n; j++) {
                face[j] = Integer.parseInt(fields[j+1]);
                if (face[j] < 0 || face[j] >= vertices) throw new IOException("OFF face index out of bounds");
            }
            PolygonFaces.append(mesh.attribute(POSITION,0).rawFloatArrayOrNull(), face, face, n, indices, options);
        }
        mesh.setIndices(indices.array());
        if (indices.size > 0) mesh.setSubmeshes(List.of(new Submesh(0, indices.size, "default")));
        indices.report(options);
        return mesh;
    }

    private static String[] line(BufferedReader reader) throws IOException {
        String line;
        while ((line = reader.readLine()) != null) {
            int comment = line.indexOf('#');
            line = (comment < 0 ? line : line.substring(0, comment)).trim();
            if (!line.isEmpty()) return line.split("\\s+");
        }
        throw new IOException("Unexpected end of OFF input");
    }
}
