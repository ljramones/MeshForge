package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** Reads PLY elements in declaration order and locates geometry by property name. */
public final class PlyMeshLoader {
    private PlyMeshLoader() {}

    public static MeshData load(Path path) throws IOException { return load(path, MeshLoadOptions.defaults()); }

    static MeshData load(Path path, MeshLoadOptions options) throws IOException {
        try (var input = Files.newInputStream(path)) {
            return load(input, options);
        } catch (IOException | RuntimeException ex) {
            throw new IOException(path + ": " + ex.getMessage(), ex);
        }
    }

    static MeshData load(InputStream stream, MeshLoadOptions options) throws IOException {
        var input = new DataInputStream(new BufferedInputStream(stream));
        // Read ASCII header lines without reading ahead into a binary body.
        Header header = header(() -> asciiLine(input));
        Values values = header.format.equals("ascii")
            ? new TextValues(new BufferedReader(new InputStreamReader(input, StandardCharsets.US_ASCII)))
            : new BinaryValues(input, header.format.equals("binary_little_endian"));
        return read(header, values, options);
    }

    public static MeshData load(Reader reader) throws IOException {
        var buffered = new BufferedReader(reader);
        try {
            Header header = header(buffered::readLine);
            if (!header.format.equals("ascii")) throw new IOException("Binary PLY requires a byte stream or path");
            return read(header, new TextValues(buffered), MeshLoadOptions.defaults());
        } catch (NumberFormatException ex) { throw new IOException("Invalid PLY number", ex); }
    }

    private static String asciiLine(InputStream input) throws IOException {
        var text = new StringBuilder();
        int b;
        while ((b = input.read()) != -1 && b != '\n') text.append((char)b);
        return b == -1 && text.isEmpty() ? null : text.toString().stripTrailing();
    }

    private interface Lines { String next() throws IOException; }
    private record Property(String name, Type type, Type count) {}
    private record Element(String name, int count, List<Property> properties) {}
    private record Header(String format, List<Element> elements) {}

    private static Header header(Lines lines) throws IOException {
        if (!"ply".equals(lines.next())) throw new IOException("Invalid PLY header");
        String format = null, line;
        var elements = new ArrayList<Element>();
        Element element = null;
        while ((line = lines.next()) != null) {
            String[] t = line.trim().split("\\s+");
            switch (t[0]) {
                case "format" -> {
                    if (t.length != 3 || !t[2].equals("1.0") || !List.of("ascii","binary_big_endian","binary_little_endian").contains(t[1]))
                        throw new IOException("Invalid PLY format");
                    format = t[1];
                }
                case "element" -> {
                    if (t.length != 3) throw new IOException("Invalid element declaration");
                    int count = Integer.parseInt(t[2]);
                    if (count < 0) throw new IOException("Negative PLY count");
                    element = new Element(t[1], count, new ArrayList<>());
                    elements.add(element);
                }
                case "property" -> {
                    if (element == null) throw new IOException("Property without element");
                    if (t.length == 3) element.properties.add(new Property(t[2], Type.parse(t[1]), null));
                    else if (t.length == 5 && t[1].equals("list")) {
                        Type count = Type.parse(t[2]);
                        if (!count.integer()) throw new IOException("Invalid PLY list count type");
                        element.properties.add(new Property(t[4], Type.parse(t[3]), count));
                    } else throw new IOException("Invalid property declaration");
                }
                case "end_header" -> {
                    if (format == null) throw new IOException("Missing PLY format");
                    return new Header(format, elements);
                }
                case "comment", "obj_info", "" -> { }
                default -> throw new IOException("Unknown PLY header directive " + t[0]);
            }
        }
        throw new IOException("Incomplete PLY header");
    }

    private enum Type {
        I8(Byte.MAX_VALUE), U8(255), I16(Short.MAX_VALUE), U16(65535),
        I32(Integer.MAX_VALUE), U32(0xffff_ffffL), F32(0), F64(0);

        private final long integerMax;
        Type(long integerMax) { this.integerMax = integerMax; }
        boolean integer() { return integerMax != 0; }
        float color(double value) {
            return integer() ? (float)(Math.clamp(value, 0.0, integerMax) / integerMax) : (float)value;
        }
        static Type parse(String type) throws IOException {
            return switch (type) {
                case "char", "int8" -> I8;
                case "uchar", "uint8" -> U8;
                case "short", "int16" -> I16;
                case "ushort", "uint16" -> U16;
                case "int", "int32" -> I32;
                case "uint", "uint32" -> U32;
                case "float", "float32" -> F32;
                case "double", "float64" -> F64;
                default -> throw new IOException("Unsupported PLY type " + type);
            };
        }
    }

    private interface Values {
        default void begin() throws IOException {}
        double take(Type type) throws IOException;
        default void end() throws IOException {}
    }

    private static final class TextValues implements Values {
        final BufferedReader reader;
        String[] fields;
        int cursor;
        TextValues(BufferedReader reader) { this.reader = reader; }
        public void begin() throws IOException {
            String line = reader.readLine();
            if (line == null) throw new EOFException("Incomplete PLY body");
            fields = line.trim().split("\\s+");
            cursor = 0;
        }
        public double take(Type type) throws IOException {
            if (cursor == fields.length) throw new IOException("Incomplete PLY row");
            String value = fields[cursor++];
            return type.integer() ? Long.parseLong(value) : Double.parseDouble(value);
        }
        public void end() throws IOException {
            if (cursor != fields.length) throw new IOException("Unexpected PLY row fields");
        }
    }

    private record BinaryValues(DataInputStream input, boolean little) implements Values {
        public double take(Type type) throws IOException {
            return switch (type) {
                case I8 -> input.readByte();
                case U8 -> input.readUnsignedByte();
                case I16, U16 -> {
                    short v = input.readShort();
                    if (little) v = Short.reverseBytes(v);
                    yield type == Type.I16 ? v : Short.toUnsignedInt(v);
                }
                case I32, U32, F32 -> {
                    int v = input.readInt();
                    if (little) v = Integer.reverseBytes(v);
                    if (type == Type.F32) yield Float.intBitsToFloat(v);
                    yield type == Type.U32 ? Integer.toUnsignedLong(v) : v;
                }
                case F64 -> {
                    long v = input.readLong();
                    yield Double.longBitsToDouble(little ? Long.reverseBytes(v) : v);
                }
            };
        }
    }

    /** Staged row order matches schema order regardless of how the file orders its properties. */
    private record VertexLayout(VertexSchema schema, int[] slots, int width, int colorOffset) {
        private static final List<List<String>> UV_PAIRS = List.of(List.of("s", "t"), List.of("u", "v"),
            List.of("texture_u", "texture_v"), List.of("texture_s", "texture_t"));

        static VertexLayout from(Element vertex) throws IOException {
            var properties = vertex.properties;
            var names = properties.stream().filter(p -> p.count == null).map(Property::name).toList();
            var channels = new ArrayList<>(List.of("x", "y", "z"));
            if (vertex.count > 0 && !names.containsAll(channels)) throw new IOException("Missing PLY position");
            var schema = VertexSchema.builder().add(POSITION, VertexFormat.F32x3);
            var normals = List.of("nx", "ny", "nz");
            if (names.containsAll(normals)) {
                schema.add(NORMAL, VertexFormat.F32x3);
                channels.addAll(normals);
            }
            for (var pair : UV_PAIRS) {
                if (names.containsAll(pair)) {
                    schema.add(UV, VertexFormat.F32x2);
                    channels.addAll(pair);
                    break;
                }
            }
            int colorOffset = channels.size();
            var rgb = List.of("red", "green", "blue");
            if (names.containsAll(rgb)) {
                schema.add(COLOR, VertexFormat.F32x4);
                channels.addAll(rgb);
                channels.add("alpha");
            }
            int[] slots = new int[properties.size()];
            for (int i = 0; i < slots.length; i++) slots[i] = channels.indexOf(properties.get(i).name);
            return new VertexLayout(schema.build(), slots, channels.size(), colorOffset);
        }

        MeshData mesh(int count, FloatAccumulator rows) {
            var mesh = new MeshData(schema, count);
            int offset = 0;
            for (var entry : schema.entries()) {
                int components = entry.getValue().components();
                float[] out = mesh.attribute(entry.getKey()).rawFloatArrayOrNull();
                for (int i = 0; i < count; i++)
                    System.arraycopy(rows.data, i * width + offset, out, i * components, components);
                if (entry.getKey().semantic() == UV) {
                    for (int v = 1; v < out.length; v += 2) out[v] = 1f - out[v];
                }
                offset += components;
            }
            return mesh;
        }
    }

    private static MeshData read(Header header, Values in, MeshLoadOptions options) throws IOException {
        Element vertexElement = null;
        for (var element : header.elements) {
            if (element.name.equals("vertex")) {
                if (vertexElement != null) throw new IOException("Duplicate PLY vertex element");
                vertexElement = element;
            }
            if (element.name.equals("face")) options.geometry(0, 3L*element.count, 0);
            if (element.count > 0 && element.properties.isEmpty()) throw new IOException("Missing PLY element properties");
        }
        if (vertexElement == null) vertexElement = new Element("vertex", 0, List.of());
        int vertices = vertexElement.count;
        var layout = VertexLayout.from(vertexElement);
        int stride = layout.width * Float.BYTES;
        options.geometry(vertices, 0, stride);
        var rows = new FloatAccumulator();
        float[] vertex = new float[layout.width];
        if (layout.colorOffset < layout.width) vertex[layout.colorOffset + 3] = 1f;
        // PLY may declare faces before vertices. Store each length followed by its indices.
        var faces = new PolygonFaces.Indices();
        long indices = 0;
        for (var element : header.elements) {
            for (int i = 0; i < element.count; i++) {
                in.begin();
                boolean vertexRow = element == vertexElement;
                boolean faceRead = false;
                for (int j = 0; j < element.properties.size(); j++) {
                    var p = element.properties.get(j);
                    if (p.count == null) {
                        double value = in.take(p.type);
                        if (vertexRow) {
                            int slot = layout.slots[j];
                            if (slot >= 0) vertex[slot] = slot >= layout.colorOffset ? p.type.color(value) : (float)value;
                        }
                    } else {
                        double count = in.take(p.count);
                        if (count < 0 || count > Integer.MAX_VALUE) throw new IOException("Invalid PLY list count");
                        boolean geometry = element.name.equals("face") && (p.name.equals("vertex_indices") || p.name.equals("vertex_index"));
                        if (geometry) {
                            if (count < 3 || !p.type.integer() || faceRead) throw new IOException("Invalid PLY face");
                            indices += 3L*((long)count-2);
                            options.geometry(vertices, indices, stride);
                            faces.add((int)count);
                            faceRead = true;
                        }
                        for (int item = 0; item < (int)count; item++) {
                            double value = in.take(p.type);
                            if (geometry) {
                                if (value < 0 || value >= vertices) throw new IOException("PLY face index out of bounds");
                                faces.add((int)value);
                            }
                        }
                    }
                }
                in.end();
                if (vertexRow) rows.add(vertex);
                if (element.name.equals("face") && !faceRead) throw new IOException("Missing PLY face indices");
            }
        }
        var mesh = layout.mesh(vertices, rows);
        float[] pos = mesh.attribute(POSITION, 0).rawFloatArrayOrNull();
        var triangles = new PolygonFaces.Indices();
        int[] face = new int[3];
        for (int cursor = 0; cursor < faces.size;) {
            int count = faces.data[cursor++];
            if (count > face.length) face = new int[count];
            System.arraycopy(faces.data, cursor, face, 0, count);
            PolygonFaces.append(pos, face, face, count, triangles, options);
            cursor += count;
        }
        mesh.setIndices(triangles.array());
        if (triangles.size > 0) mesh.setSubmeshes(List.of(new Submesh(0, triangles.size, "default")));
        triangles.report(options);
        return mesh;
    }
}
