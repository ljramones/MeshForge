package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * STL loader. Supports ASCII and binary STL in v1.
 */
public final class StlMeshLoader {
    private static final int BINARY_HEADER_BYTES = 80;
    private static final int BINARY_TRIANGLE_RECORD_BYTES = 50;

    private StlMeshLoader() {
    }

    /**
     * Loads load.
     * @param path parameter value
     * @return resulting value
     */
    public static MeshData load(Path path) throws IOException {
        return load(path, MeshLoadOptions.defaults());
    }

    static MeshData load(Path path, MeshLoadOptions options) throws IOException {
        try (var input = new BufferedInputStream(Files.newInputStream(path))) {
            long size = Files.size(path);
            input.mark(84);
            byte[] prefix = input.readNBytes(84);
            input.reset();
            if (prefix.length == 84 && size == 84L + 50L * Integer.toUnsignedLong(
                    ByteBuffer.wrap(prefix).order(ByteOrder.LITTLE_ENDIAN).getInt(80))) {
                return loadBinary(input, options);
            }
            for (byte b : prefix) if (b == 0) throw new IOException("Binary STL size differs from record count");
            return load(new InputStreamReader(input, StandardCharsets.UTF_8), options);
        } catch (IOException | RuntimeException ex) { throw new IOException(path + ": " + ex.getMessage(), ex); }
    }

    /**
     * Loads load.
     * @param input parameter value
     * @return resulting value
     */
    public static MeshData load(InputStream input) throws IOException {
        BufferedInputStream in = input instanceof BufferedInputStream buffered
            ? buffered
            : new BufferedInputStream(input);

        in.mark(BINARY_HEADER_BYTES + 4);
        byte[] prefix = in.readNBytes(BINARY_HEADER_BYTES + 4);
        in.reset();

        if (looksLikeBinaryStl(prefix)) {
            return loadBinary(in, MeshLoadOptions.defaults());
        }

        return load(new InputStreamReader(in, StandardCharsets.UTF_8));
    }

    /**
     * Loads load.
     * @param reader parameter value
     * @return resulting value
     */
    public static MeshData load(Reader reader) throws IOException {
        return load(reader, MeshLoadOptions.defaults());
    }

    private static MeshData load(Reader reader, MeshLoadOptions options) throws IOException {
        BufferedReader br = reader instanceof BufferedReader buffered ? buffered : new BufferedReader(reader);

        List<Float> positions = new ArrayList<>();
        List<Integer> indices = new ArrayList<>();

        int facetStart = -1;
        String line;
        while ((line = br.readLine()) != null) {
            line = line.trim();
            if (line.startsWith("facet ")) {
                if (facetStart >= 0) throw new IOException("Unclosed STL facet");
                facetStart = indices.size();
            } else if (line.equals("endfacet")) {
                if (facetStart < 0 || indices.size() - facetStart != 3) throw new IOException("Incomplete STL facet");
                facetStart = -1;
            } else if (line.length() > 6 && line.startsWith("vertex") && Character.isWhitespace(line.charAt(6))) {
                String[] t = line.split("\\s+");
                if (t.length < 4) {
                    throw new IOException("Invalid STL vertex line: " + line);
                }
                options.geometry(indices.size()+1L, indices.size()+1L, 12);
                positions.add(Float.parseFloat(t[1]));
                positions.add(Float.parseFloat(t[2]));
                positions.add(Float.parseFloat(t[3]));
                indices.add(positions.size() / 3 - 1);
            }
        }

        if (facetStart >= 0 || indices.size() % 3 != 0) throw new IOException("Incomplete STL triangle");
        return createMesh(toFloatArray(positions), toIntArray(indices));
    }

    private static MeshData loadBinary(InputStream input, MeshLoadOptions options) throws IOException {
        byte[] header = input.readNBytes(BINARY_HEADER_BYTES);
        if (header.length != BINARY_HEADER_BYTES) {
            throw new EOFException("Unexpected EOF while reading STL header");
        }

        int triangleCount = readIntLE(input);
        if (triangleCount < 0) {
            throw new IOException("Invalid STL triangle count: " + triangleCount);
        }

        options.geometry(3L*triangleCount, 3L*triangleCount, 12);
        final int components;
        try {
            components = Math.multiplyExact(triangleCount, 9);
        } catch (ArithmeticException ex) {
            throw new IOException("STL triangle count is too large: " + triangleCount, ex);
        }

        // The stream may end before its declared count. Grow only as complete records arrive.
        float[] positions = new float[Math.min(components, 9 * 1024)];
        byte[] triRecord = new byte[BINARY_TRIANGLE_RECORD_BYTES];
        ByteBuffer bb = ByteBuffer.wrap(triRecord).order(ByteOrder.LITTLE_ENDIAN);

        int vertex = 0;
        for (int t = 0; t < triangleCount; t++) {
            int read = input.readNBytes(triRecord, 0, BINARY_TRIANGLE_RECORD_BYTES);
            if (read != BINARY_TRIANGLE_RECORD_BYTES) {
                throw new EOFException("Unexpected EOF while reading STL triangle data");
            }

            if (vertex * 3 + 9 > positions.length) {
                int capacity = (int) Math.min(components, 2L * positions.length);
                positions = Arrays.copyOf(positions, capacity);
            }
            bb.position(12); // skip normal
            for (int i = 0; i < 3; i++) {
                positions[vertex * 3] = bb.getFloat();
                positions[vertex * 3 + 1] = bb.getFloat();
                positions[vertex * 3 + 2] = bb.getFloat();
                vertex++;
            }
            bb.getShort(); // attribute byte count
            bb.rewind();
        }

        int[] indices = new int[vertex];
        Arrays.setAll(indices, i -> i);
        return createMesh(positions, indices);
    }

    private static int readIntLE(InputStream input) throws IOException {
        byte[] bytes = input.readNBytes(4);
        if (bytes.length != 4) {
            throw new EOFException("Unexpected EOF while reading STL triangle count");
        }
        return ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private static boolean looksLikeBinaryStl(byte[] prefix) {
        if (prefix.length < BINARY_HEADER_BYTES + 4) {
            return false;
        }

        String firstBytes = new String(prefix, 0, Math.min(5, prefix.length), StandardCharsets.US_ASCII);
        if (!"solid".equalsIgnoreCase(firstBytes)) {
            return true;
        }

        for (byte value : prefix) if (value == 0) return true;
        return false;
    }

    private static MeshData createMesh(float[] positions, int[] indices) {
        VertexSchema schema = VertexSchema.builder()
            .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .build();

        int vertexCount = positions.length / 3;
        MeshData mesh = new MeshData(
            Topology.TRIANGLES,
            schema,
            vertexCount,
            indices,
            indices.length == 0 ? List.of() : List.of(new Submesh(0, indices.length, "default"))
        );

        var pos = mesh.attribute(AttributeSemantic.POSITION, 0);
        for (int i = 0; i < vertexCount; i++) {
            int p = i * 3;
            pos.set3f(i, positions[p], positions[p + 1], positions[p + 2]);
        }
        return mesh;
    }

    private static float[] toFloatArray(List<Float> values) {
        float[] out = new float[values.size()];
        for (int i = 0; i < values.size(); i++) {
            out[i] = values.get(i);
        }
        return out;
    }

    private static int[] toIntArray(List<Integer> values) {
        int[] out = new int[values.size()];
        for (int i = 0; i < values.size(); i++) {
            out[i] = values.get(i);
        }
        return out;
    }
}
