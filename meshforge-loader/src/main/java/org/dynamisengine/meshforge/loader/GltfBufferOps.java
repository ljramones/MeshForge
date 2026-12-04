package org.dynamisengine.meshforge.loader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Package-private utility class for glTF/GLB buffer decoding and parsing.
 */
final class GltfBufferOps {
    static final int GLB_MAGIC = 0x46546C67;
    static final int GLB_VERSION_2 = 2;
    static final int GLB_CHUNK_JSON = 0x4E4F534A;
    static final int GLB_CHUNK_BIN = 0x004E4942;

    private GltfBufferOps() {
    }

    record GlbDocument(String json, byte[] binChunk) {
    }

    static void checkExtensions(Map<String, Object> root, List<Map<String, Object>> views) throws IOException {
        for (String field : List.of("extensionsRequired", "extensionsUsed")) {
            if (!(root.getOrDefault(field, List.of()) instanceof List<?> names)) throw new IOException("Expected array for " + field);
            for (Object name : names) {
                rejectMeshopt(name);
                if (field.equals("extensionsRequired") && !"KHR_mesh_quantization".equals(name))
                    throw new IOException("Unsupported required extension " + name);
            }
        }
        for (var view : views) {
            if (view.containsKey("extensions")) {
                for (String name : GltfMeshLoader.asObject(view.get("extensions"), "bufferView.extensions").keySet()) rejectMeshopt(name);
            }
        }
    }

    private static void rejectMeshopt(Object name) throws IOException {
        if ("KHR_meshopt_compression".equals(name) || "EXT_meshopt_compression".equals(name)) {
            throw new IOException("meshopt compression is not supported yet");
        }
    }

    static List<byte[]> decodeBuffers(Map<String, Object> root, Path path, byte[] embeddedBin, MeshLoadOptions options) throws IOException {
        var buffers = GltfMeshLoader.listOfObjects(root.getOrDefault("buffers", List.of()), "buffers");
        List<byte[]> out = new ArrayList<>(buffers.size());
        long total = 0;
        for (var buffer : buffers) {
            if (buffer.containsKey("extensions")) {
                for (String name : GltfMeshLoader.asObject(buffer.get("extensions"), "buffer.extensions").keySet()) rejectMeshopt(name);
            }
            int length = options.arrayLength(GltfMeshLoader.requiredInt(buffer, "byteLength"), "buffer");
            total += length;
            if (total > options.maxDecodedBytes()) throw new IOException("Buffers exceed decoded byte limit");
            byte[] bytes;
            if (!buffer.containsKey("uri")) {
                if (!out.isEmpty() || embeddedBin == null || embeddedBin.length < length || embeddedBin.length - length > 3)
                    throw new IOException("Invalid embedded BIN buffer");
                bytes = embeddedBin.length == length ? embeddedBin : java.util.Arrays.copyOf(embeddedBin, length);
            } else {
                String uri = GltfMeshLoader.asString(buffer.get("uri"), "uri");
                if (uri.startsWith("data:")) {
                    int comma = uri.indexOf(',');
                    if (comma < 0 || !uri.substring(0, comma).endsWith(";base64")
                            || uri.length() - comma - 1L > 4L * ((length + 2L) / 3))
                        throw new IOException("Invalid data URI or buffer length");
                    bytes = Base64.getDecoder().decode(uri.substring(comma + 1));
                } else {
                    var ref = java.net.URI.create(uri);
                    if (ref.isAbsolute() || ref.getAuthority() != null || ref.getQuery() != null || ref.getFragment() != null
                            || Path.of(ref.getPath()).isAbsolute()) throw new IOException("Expected relative buffer URI");
                    Path directory = path.toAbsolutePath().getParent().toRealPath();
                    Path file = directory.resolve(ref.getPath()).toRealPath();
                    if (!file.startsWith(directory)) throw new IOException("External buffer outside asset directory");
                    if (java.nio.file.Files.size(file) != length) throw new IOException("External buffer length mismatch");
                    bytes = java.nio.file.Files.readAllBytes(file);
                }
            }
            if (bytes.length != length) throw new IOException("Buffer byteLength mismatch");
            out.add(bytes);
        }
        return out;
    }

    static GltfAccessorOps.ViewData resolveViewData(List<Map<String, Object>> views, List<byte[]> buffers,
                                                    int index) throws IOException {
        if (index < 0 || index >= views.size()) throw new IOException("Invalid bufferView index " + index);
        var view = views.get(index);
        byte[] source = bufferAt(buffers, GltfMeshLoader.requiredInt(view, "buffer"));
        int offset = GltfMeshLoader.numberAsInt(view.get("byteOffset"), "byteOffset", 0);
        int length = GltfMeshLoader.requiredInt(view, "byteLength");
        checkViewRange(source.length, offset, length);
        int stride = GltfMeshLoader.numberAsInt(view.get("byteStride"), "byteStride", 0);
        if (stride < 0) throw new IOException("Invalid bufferView stride");
        return new GltfAccessorOps.ViewData(source, offset, length, stride);
    }

    static void checkViewRange(int available, int offset, int length) throws IOException {
        if (offset < 0 || length < 0 || (long) offset + length > available) throw new IOException("bufferView range is out of bounds");
    }

    static GlbDocument parseGlb(Path path, byte[] bytes, MeshLoadOptions options) throws IOException {
        if (bytes.length < 20) {
            throw new IOException("Invalid GLB (too small): " + path);
        }
        ByteBuffer bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        int magic = bb.getInt();
        int version = bb.getInt();
        int totalLength = bb.getInt();
        if (magic != GLB_MAGIC) {
            throw new IOException("Invalid GLB magic: " + path);
        }
        if (version != GLB_VERSION_2) {
            throw new IOException("Unsupported GLB version " + version + ": " + path);
        }
        if (totalLength != bytes.length) {
            throw new IOException("GLB length mismatch: header=" + totalLength + " actual=" + bytes.length);
        }

        byte[] jsonChunk = null;
        byte[] binChunk = null;
        while (bb.remaining() >= 8) {
            int chunkLength = bb.getInt();
            int chunkType = bb.getInt();
            if (chunkLength < 0 || chunkLength > bb.remaining()) {
                throw new IOException("Invalid GLB chunk length: " + chunkLength);
            }
            if (chunkType == GLB_CHUNK_BIN) options.arrayLength(chunkLength, "GLB binary chunk");
            byte[] chunkData = new byte[chunkLength];
            bb.get(chunkData);
            if (chunkType == GLB_CHUNK_JSON && jsonChunk == null) {
                jsonChunk = chunkData;
            } else if (chunkType == GLB_CHUNK_BIN && binChunk == null) {
                binChunk = chunkData;
            }
        }
        if (jsonChunk == null) {
            throw new IOException("GLB missing JSON chunk: " + path);
        }
        String json = decodeJsonChunk(jsonChunk);
        return new GlbDocument(json, binChunk);
    }

    static String decodeJsonChunk(byte[] jsonChunk) {
        int end = jsonChunk.length;
        while (end > 0) {
            int b = jsonChunk[end - 1] & 0xFF;
            if (b == 0 || b == 0x20 || b == 0x09 || b == 0x0A || b == 0x0D) {
                end--;
            } else {
                break;
            }
        }
        return new String(jsonChunk, 0, end, StandardCharsets.UTF_8);
    }

    static byte[] bufferAt(List<byte[]> buffers, int index) throws IOException {
        if (index < 0 || index >= buffers.size()) {
            throw new IOException("buffer index out of range: " + index);
        }
        return buffers.get(index);
    }
}
