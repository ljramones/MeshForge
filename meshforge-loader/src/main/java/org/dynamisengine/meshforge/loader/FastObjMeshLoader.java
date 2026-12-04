package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;

import java.io.IOException;
import java.io.Reader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.ArrayList;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * Faster OBJ loader that parses memory-mapped bytes and avoids regex/string splitting.
 * Resolves independent OBJ position, texture and normal indices at each face corner.
 */
public final class FastObjMeshLoader {
    private static final double[] POW10_POS = new double[20];
    private static final double[] POW10_NEG = new double[20];
    private static final ThreadLocal<MutableParseProfile> LAST_PROFILE = new ThreadLocal<>();
    private static volatile boolean parseProfilingEnabled;

    static {
        POW10_POS[0] = 1.0;
        POW10_NEG[0] = 1.0;
        for (int i = 1; i < POW10_POS.length; i++) {
            POW10_POS[i] = POW10_POS[i - 1] * 10.0;
            POW10_NEG[i] = POW10_NEG[i - 1] * 0.1;
        }
    }

    private FastObjMeshLoader() {
    }

    /**
     * Sets setParseProfilingEnabled.
     * @param enabled parameter value
     */
    public static void setParseProfilingEnabled(boolean enabled) {
        parseProfilingEnabled = enabled;
        if (!enabled) {
            LAST_PROFILE.remove();
        }
    }

    /**
     * Executes lastParseProfile.
     * @return resulting value
     */
    public static ParseProfile lastParseProfile() {
        MutableParseProfile p = LAST_PROFILE.get();
        return p == null ? null : p.snapshot();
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
        try (FileChannel ch = FileChannel.open(path, StandardOpenOption.READ)) {
            int size = MeshLoadOptions.inputLength(ch.size(), "OBJ file");
            return parse(ch.map(FileChannel.MapMode.READ_ONLY, 0, size), options);
        } catch (IOException | RuntimeException ex) {
            throw new IOException(path + ": " + ex.getMessage(), ex);
        }
    }

    public static MeshData load(Reader reader) throws IOException {
        var text = new StringBuilder();
        char[] chunk = new char[8192];
        int read;
        while ((read = reader.read(chunk)) != -1) text.append(chunk, 0, read);
        return parse(StandardCharsets.UTF_8.encode(text.toString()), MeshLoadOptions.defaults());
    }

    private static MeshData parse(ByteBuffer data, MeshLoadOptions options) throws IOException {
        var tokens = new Tokens(data);
        var positions = new Floats();
        var uvs = new Floats();
        var normals = new Floats();
        var tuples = new Tuples();
        var face = new PolygonFaces.Indices();
        var corners = new PolygonFaces.Indices();
        var indices = new PolygonFaces.Indices();
        var ranges = new ArrayList<Submesh>();
        String material = "default";
        int first = 0;
        var profile = parseProfilingEnabled ? new MutableParseProfile() : null;
        long start = profile == null ? 0 : System.nanoTime();
        while (tokens.nextLine()) {
            if (!tokens.next()) continue;
            if (tokens.is("v") || tokens.is("vt") || tokens.is("vn")) {
                boolean tex = tokens.is("vt"), pos = tokens.is("v");
                Floats values = pos ? positions : tex ? uvs : normals;
                int width = tex ? 2 : 3;
                if (values.size / width >= options.maxVertices()) throw new IOException("OBJ vertex limit exceeded");
                options.arrayLength((long)(positions.size + (long)uvs.size + normals.size + width) * 4, "OBJ attributes");
                long t = profile == null ? 0 : System.nanoTime();
                for (int i = 0; i < width; i++) {
                    if (tokens.next()) values.add(tokens.number());
                    else if (tex && i == 1) values.add(0);
                    else throw new IOException("Incomplete OBJ vertex");
                }
                if (profile != null) {
                    profile.floatParseNs += System.nanoTime() - t;
                    if (pos) profile.vertexLineCount++;
                }
            } else if (tokens.is("f")) {
                long t = profile == null ? 0 : System.nanoTime();
                face.size = corners.size = 0;
                while (tokens.next()) {
                    int position = tokens.index(positions.size / 3);
                    int uv = -1, normal = -1;
                    if (tokens.slash()) {
                        if (!tokens.atEndOrSlash()) uv = tokens.index(uvs.size / 2);
                        if (tokens.slash()) normal = tokens.index(normals.size / 3);
                    }
                    if (tokens.at != tokens.end) throw new IOException("Invalid OBJ face tuple");
                    face.add(position);
                    corners.add(uv == -1 && normal == -1 ? ~position : tuples.get(position, uv, normal));
                    if (tuples.size > options.maxVertices()) throw new IOException("OBJ corner vertex limit exceeded");
                    if (face.size > 3) options.geometry(0, indices.size + (face.size - 2L)*3, 0);
                }
                PolygonFaces.append(positions.data, face.data, corners.data, face.size, indices, options);
                if (profile != null) {
                    profile.faceLineCount++;
                    profile.faceTriangleCount += face.size - 2;
                    profile.faceAssembleNs += System.nanoTime() - t;
                }
            } else if (tokens.is("usemtl") || tokens.is("g") || tokens.is("o")) {
                boolean changeMaterial = tokens.is("usemtl");
                if (indices.size > first) ranges.add(new Submesh(first, indices.size-first, material));
                first = indices.size;
                var name = new StringBuilder();
                while (tokens.next()) {
                    if (!name.isEmpty()) name.append(' ');
                    name.append(tokens.text());
                }
                if (changeMaterial) material = name.toString();
            }
        }
        if (indices.size > first) ranges.add(new Submesh(first, indices.size-first, material));
        int original = positions.size / 3;
        int[] ix = indices.array();
        boolean[] used = new boolean[tuples.size == 0 ? 0 : original];
        if (tuples.size > 0) {
            for (int corner : ix) if (corner < 0) used[~corner] = true;
        }
        int[] remap = new int[tuples.size];
        int vertices = original;
        boolean hasUv = false, hasNormal = false;
        for (int i = 0; i < tuples.size; i++) {
            int pos = tuples.pos[i];
            remap[i] = used[pos] ? vertices++ : pos;
            used[pos] = true;
            hasUv |= tuples.uv[i] >= 0;
            hasNormal |= tuples.normal[i] >= 0;
        }
        options.geometry(vertices, indices.size, 12 + (hasUv ? 8 : 0) + (hasNormal ? 12 : 0));
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION, VertexFormat.F32x3);
        if (hasUv) schema.add(AttributeSemantic.UV, VertexFormat.F32x2);
        if (hasNormal) schema.add(AttributeSemantic.NORMAL, VertexFormat.F32x3);
        for (int i = 0; i < ix.length; i++) ix[i] = ix[i] < 0 ? ~ix[i] : remap[ix[i]];
        var mesh = new MeshData(Topology.TRIANGLES, schema.build(), vertices, ix, ranges);
        float[] dst = mesh.attribute(AttributeSemantic.POSITION, 0).rawFloatArrayOrNull();
        System.arraycopy(positions.data, 0, dst, 0, positions.size);
        var tex = hasUv ? mesh.attribute(AttributeSemantic.UV, 0).rawFloatArrayOrNull() : null;
        var nrm = hasNormal ? mesh.attribute(AttributeSemantic.NORMAL, 0).rawFloatArrayOrNull() : null;
        for (int i = 0; i < tuples.size; i++) {
            if (remap[i] >= original) System.arraycopy(positions.data, 3*tuples.pos[i], dst, 3*remap[i], 3);
            if (tuples.uv[i] >= 0) System.arraycopy(uvs.data, 2*tuples.uv[i], tex, 2*remap[i], 2);
            if (tuples.normal[i] >= 0) System.arraycopy(normals.data, 3*tuples.normal[i], nrm, 3*remap[i], 3);
        }
        if (profile != null) {
            profile.totalNs = System.nanoTime()-start;
            profile.tokenScanNs = profile.totalNs-profile.floatParseNs-profile.faceAssembleNs;
            profile.vertexCount = vertices;
            profile.triangleCount = ix.length/3;
            LAST_PROFILE.set(profile);
        } else LAST_PROFILE.remove();
        indices.report(options);
        return mesh;
    }

    private static final class Floats {
        float[] data = new float[32];
        int size;
        void add(float v) {
            if (size == data.length) data = Arrays.copyOf(data, Math.multiplyExact(size, 2));
            data[size++] = v;
        }
    }

    /** Slots store tuple IDs plus one. Dense component arrays also drive vertex assembly. */
    private static final class Tuples {
        int[] pos = new int[16], uv = new int[16], normal = new int[16], slots = new int[32];
        int size;
        int get(int p, int u, int n) {
            if (size == pos.length) {
                pos = Arrays.copyOf(pos, size*2);
                uv = Arrays.copyOf(uv, size*2);
                normal = Arrays.copyOf(normal, size*2);
                slots = new int[size*4];
                for (int i = 0; i < size; i++) slots[slot(pos[i], uv[i], normal[i])] = i+1;
            }
            int k = slot(p,u,n);
            if (slots[k] != 0) return slots[k]-1;
            pos[size] = p;
            uv[size] = u;
            normal[size] = n;
            slots[k] = size+1;
            return size++;
        }
        private int slot(int p, int u, int n) {
            int hash = p*0x9e3779b1 ^ u*0x85ebca6b ^ n*0xc2b2ae35;
            int mask = slots.length-1, k = (hash ^ hash >>> 16) & mask;
            while (slots[k] != 0) {
                int i = slots[k]-1;
                if (pos[i] == p && uv[i] == u && normal[i] == n) break;
                k = (k+1)&mask;
            }
            return k;
        }
    }

    private static final class Tokens {
        final ByteBuffer data;
        int cursor, limit, at, end;
        Tokens(ByteBuffer data) { this.data = data; }

        boolean nextLine() {
            cursor = limit;
            while (cursor < data.limit() && newline(cursor)) cursor++;
            if (cursor == data.limit()) return false;
            limit = cursor;
            while (limit < data.limit()) {
                if (newline(limit)) {
                    if (limit == cursor || data.get(limit-1) != 92) break;
                    limit++;
                    if (limit < data.limit() && data.get(limit-1) == 13 && data.get(limit) == 10) limit++;
                } else limit++;
            }
            return true;
        }

        boolean newline(int i) { return data.get(i) == 10 || data.get(i) == 13; }
        boolean separator(int i) {
            return (data.get(i) & 255) <= 32 || (data.get(i) == 92 && i+1 < limit && newline(i+1));
        }
        boolean next() {
            while (cursor < limit && separator(cursor)) cursor++;
            if (cursor == limit || data.get(cursor) == '#') return false;
            at = cursor;
            while (cursor < limit && !separator(cursor) && data.get(cursor) != '#') cursor++;
            end = cursor;
            return true;
        }
        boolean is(String value) {
            if (end-at != value.length()) return false;
            for (int i = 0; i < value.length(); i++) if (data.get(at+i) != value.charAt(i)) return false;
            return true;
        }
        String text() {
            byte[] bytes = new byte[end-at];
            data.get(at, bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
        boolean atEndOrSlash() { return at == end || data.get(at) == '/'; }
        boolean slash() {
            if (at == end || data.get(at) != '/') return false;
            at++;
            return true;
        }
        int index(int count) throws IOException {
            int start = at;
            boolean negative = at < end && data.get(at) == '-';
            if (negative || (at < end && data.get(at) == '+')) at++;
            if (at == end || !digit(at)) throw new IOException("Invalid OBJ index at " + start);
            long v = 0;
            while (at < end && digit(at)) {
                v = 10*v + data.get(at++)-'0';
                if (v > count) throw new IOException("OBJ face index out of bounds");
            }
            if (v == 0) throw new IOException("Zero OBJ index");
            return (int)(negative ? count-v : v-1);
        }
        boolean digit(int i) { return data.get(i) >= '0' && data.get(i) <= '9'; }
        float number() throws IOException {
            int i = at;
            boolean negative = data.get(i) == '-';
            if (negative || data.get(i) == '+') i++;
            long mantissa = 0;
            int digits = 0, fractional = 0;
            boolean dot = false;
            while (i < end) {
                if (digit(i)) {
                    if (++digits > 18) return decimal();
                    mantissa = mantissa*10 + data.get(i++)-'0';
                    if (dot) fractional++;
                } else if (!dot && data.get(i) == '.') {
                    dot = true;
                    i++;
                } else break;
            }
            if (digits == 0) throw new IOException("Invalid OBJ number");
            int exponent = 0;
            if (i < end && (data.get(i) == 'e' || data.get(i) == 'E')) {
                i++;
                boolean minus = i < end && data.get(i) == '-';
                if (minus || (i < end && data.get(i) == '+')) i++;
                if (i == end || !digit(i)) throw new IOException("Invalid OBJ exponent");
                while (i < end && digit(i)) {
                    exponent = 10*exponent + data.get(i++)-'0';
                    if (exponent > 350) return decimal();
                }
                if (minus) exponent = -exponent;
            }
            if (i != end) throw new IOException("Invalid OBJ number");
            int power = exponent - fractional;
            if (Math.abs(power) >= POW10_POS.length) return decimal();
            double value = mantissa * (power >= 0 ? POW10_POS[power] : POW10_NEG[-power]);
            return (float)(negative ? -value : value);
        }
        float decimal() throws IOException {
            try {
                float value = (float)Double.parseDouble(text());
                if (!Float.isFinite(value)) throw new IOException("Non-finite OBJ coordinate");
                return value;
            } catch (NumberFormatException ex) { throw new IOException("Invalid OBJ decimal", ex); }
        }
    }

    public record ParseProfile(
        long totalNs,
        long tokenScanNs,
        long floatParseNs,
        long faceAssembleNs,
        int vertexCount,
        int triangleCount,
        int vertexLineCount,
        int faceLineCount,
        int faceTriangleCount
    ) {
    }

    private static final class MutableParseProfile {
        long totalNs;
        long tokenScanNs;
        long floatParseNs;
        long faceAssembleNs;
        int vertexCount;
        int triangleCount;
        int vertexLineCount;
        int faceLineCount;
        int faceTriangleCount;

        ParseProfile snapshot() {
            return new ParseProfile(
                totalNs,
                tokenScanNs,
                floatParseNs,
                faceAssembleNs,
                vertexCount,
                triangleCount,
                vertexLineCount,
                faceLineCount,
                faceTriangleCount
            );
        }
    }
}
