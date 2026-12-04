package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.loader.gltf.read.MiniJson;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Imports triangle geometry from glTF 2.0 and GLB assets.
 */
public final class GltfMeshLoader implements MeshFileLoader {

    /** Resolves a relative glTF buffer URI within the source directory, including symlinks. */
    public static Path resolveExternalBuffer(Path source, String uri) throws IOException {
        try {
            var ref = java.net.URI.create(uri);
            if (ref.isAbsolute() || ref.getAuthority() != null || ref.getQuery() != null || ref.getFragment() != null
                    || Path.of(ref.getPath()).isAbsolute()) throw new IOException("Expected relative buffer URI");
            Path directory = source.toAbsolutePath().getParent().toRealPath();
            Path file = directory.resolve(ref.getPath()).toRealPath();
            if (!file.startsWith(directory)) throw new IOException("External buffer outside asset directory");
            return file;
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid external buffer URI", ex);
        }
    }

    @Override
    /**
     * Loads load.
     * @param path parameter value
     * @return resulting value
     */
    public MeshData load(Path path) throws IOException {
        return load(path, MeshLoadOptions.defaults());
    }

    @Override
    /**
     * Loads load.
     * @param path parameter value
     * @param options parameter value
     * @return resulting value
     */
    public MeshData load(Path path, MeshLoadOptions options) throws IOException {
        List<MeshData> meshes = readMeshes(path, options, true);
        return meshes.getFirst();
    }

    /**
     * Reads each mesh definition in its own local coordinate space, in glTF mesh-index order.
     * Each mesh contains a submesh range for every primitive with an index or material binding.
     *
     * @param path glTF or GLB file
     * @param options import options, or null to use defaults
     * @return geometry definitions in file order
     * @throws IOException if the file cannot be decoded
     */
    public List<MeshData> loadMeshes(Path path, MeshLoadOptions options) throws IOException {
        return readMeshes(path, options, false);
    }

    private List<MeshData> readMeshes(Path path, MeshLoadOptions options, boolean singleMesh) throws IOException {
        try {
            return decode(path, options == null ? MeshLoadOptions.defaults() : options, singleMesh);
        } catch (IOException | RuntimeException ex) {
            throw new IOException(path + ": " + ex.getMessage(), ex);
        }
    }

    private List<MeshData> decode(Path path, MeshLoadOptions options, boolean singleMesh) throws IOException {
        MeshLoadOptions.inputLength(Files.size(path), "glTF file");
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        String json;
        byte[] embeddedBin = null;
        if (name.endsWith(".glb")) {
            var glb = GltfBufferOps.parseGlb(path, Files.readAllBytes(path), options);
            json = glb.json();
            embeddedBin = glb.binChunk();
        } else if (name.endsWith(".gltf")) {
            json = Files.readString(path, StandardCharsets.UTF_8);
        } else {
            throw new IOException("Unsupported glTF extension: " + path);
        }
        Map<String, Object> root;
        try {
            root = MiniJson.parseObject(json);
        } catch (IllegalArgumentException ex) {
            throw new IOException("Invalid glTF JSON: " + path + " (" + ex.getMessage() + ")", ex);
        }

        List<Map<String, Object>> bufferViews = listOfObjects(root.getOrDefault("bufferViews", List.of()), "bufferViews");
        GltfBufferOps.checkExtensions(root, bufferViews);
        List<byte[]> buffers = GltfBufferOps.decodeBuffers(root, path, embeddedBin, options);
        List<Map<String, Object>> accessors = listOfObjects(root.get("accessors"), "accessors");
        var definitions = listOfObjects(root.get("meshes"), "meshes");
        if (definitions.isEmpty()) {
            throw new IOException("glTF has no mesh definitions");
        }
        int materialCount = root.containsKey("materials") ? listOfObjects(root.get("materials"), "materials").size() : 0;
        List<MeshData> meshes = new ArrayList<>(definitions.size());
        long decoded = 0;
        int skipped = 0;
        for (int m = 0; m < definitions.size(); m++) {
            var primitives = listOfObjects(definitions.get(m).get("primitives"), "meshes[" + m + "].primitives");
            if (primitives.isEmpty()) {
                throw new IOException("meshes[" + m + "] has no primitives");
            }
            var parts = new ArrayList<GltfPrimitiveMerger.Draw>(primitives.size());
            var vertices = new java.util.HashMap<VertexStreams, MeshData>();
            for (int i = 0; i < primitives.size(); i++) {
                var ref = new PrimitiveRef(m, i, primitives.get(i));
                int mode = numberAsInt(ref.primitive().get("mode"), "mode", 4);
                if (mode >= 0 && mode < 4) {
                    skipped++;
                    continue;
                }
                if (mode < 4 || mode > 6) throw new IOException("Invalid primitive mode at " + ref.label());
                var primitive = ref.primitive();
                var attributes = asObject(primitive.get("attributes"), "attributes");
                var streams = new VertexStreams(attributes, primitive.getOrDefault("targets", List.of()), primitive.get("skin"));
                MeshData shared = vertices.get(streams);
                var draw = readPrimitive(root, ref, accessors, bufferViews, buffers, options, materialCount, decoded, shared);
                if (shared == null) {
                    vertices.put(streams, draw.mesh());
                    decoded += GltfScene.byteSize(draw.mesh());
                }
                if (draw.indices() != null) decoded += 4L * draw.indices().length;
                parts.add(draw);
            }
            if (parts.isEmpty()) {
                meshes.add(new MeshData(VertexSchema.builder().add(AttributeSemantic.POSITION, VertexFormat.F32x3).build(), 0));
            } else if (parts.size() == 1) {
                var draw = parts.getFirst();
                draw.mesh().setIndices(draw.indices());
                draw.mesh().setSubmeshes(draw.ranges());
                meshes.add(draw.mesh());
            } else {
                meshes.add(GltfPrimitiveMerger.mergeDraws(parts, options, false));
            }
        }
        if (skipped != 0) System.getLogger(GltfMeshLoader.class.getName()).log(System.Logger.Level.DEBUG,
            "Skipped {0} point or line primitives in {1}", skipped, path);
        return singleMesh ? List.of(GltfScene.bake(root, meshes, options)) : List.copyOf(meshes);
    }

    private record VertexStreams(Map<String, Object> attributes, Object targets, Object skin) {}

    private static GltfPrimitiveMerger.Draw readPrimitive(
        Map<String, Object> root, PrimitiveRef primitiveRef, List<Map<String, Object>> accessors,
        List<Map<String, Object>> bufferViews, List<byte[]> buffers, MeshLoadOptions options, int materialCount, long previousBytes, MeshData shared
    ) throws IOException {
        Map<String, Object> primitive = primitiveRef.primitive();

        int mode = numberAsInt(primitive.get("mode"), "primitive.mode", 4);
        Integer material = numberAsInt(primitive.get("material"), "primitive.material");
        if (material != null && (material < 0 || material >= materialCount)) {
            throw new IOException("Material index out of range at " + primitiveRef.label() + ": " + material);
        }
        Map<String, Object> attrs = asObject(primitive.get("attributes"), primitiveRef.label() + ".attributes");
        Integer positionAccessorIndex = numberAsInt(attrs.get("POSITION"), "POSITION accessor index");
        if (positionAccessorIndex == null) {
            throw new IOException("glTF primitive is missing POSITION attribute");
        }

        var channels = new LinkedHashMap<AttributeKey, Integer>();
        VertexSchema.Builder schemaBuilder = VertexSchema.builder();
        long stride = 0;
        for (var attr : attrs.entrySet()) {
            AttributeKey key = attributeKey(attr.getKey());
            if (key == null) continue;
            VertexFormat format = switch (key.semantic()) {
                case POSITION, NORMAL -> VertexFormat.F32x3;
                case UV -> VertexFormat.F32x2;
                case JOINTS -> VertexFormat.I32x4;
                default -> VertexFormat.F32x4;
            };
            channels.put(key, requiredInt(attrs, attr.getKey()));
            stride += format.bytesPerVertex();
            schemaBuilder.add(key.semantic(), key.setIndex(), format);
        }
        int vertexCount = accessorCount(accessors, positionAccessorIndex);
        var targets = listOfObjects(primitive.getOrDefault("targets", List.of()), "targets");
        options.geometry(vertexCount, 0, stride + 36L * targets.size());
        Integer indicesAccessor = numberAsInt(primitive.get("indices"), "indices accessor");
        int corners = indicesAccessor == null ? vertexCount : accessorCount(accessors, indicesAccessor);
        if (mode == 4 && corners % 3 != 0) throw new IOException("Incomplete TRIANGLES primitive at " + primitiveRef.label());
        long indexCount = mode == 4 ? corners : 3L * Math.max(0, corners - 2);
        options.geometry(vertexCount, Math.max(corners, indexCount), stride + 36L * targets.size());
        long vertexBytes = shared == null ? vertexCount * (stride + 36L*targets.size()) : 0;
        long indexBytes = indexCount * Integer.BYTES;
        if (vertexBytes + indexBytes > options.maxDecodedBytes() - previousBytes)
            throw new IOException("Decoded primitives exceed byte limit");
        MeshData mesh = shared;
        if (mesh == null) {
            mesh = readVertices(root, primitiveRef, accessors, bufferViews, buffers, options, channels, schemaBuilder.build(), vertexCount);
        }
        int[] indices = null;
        if (indicesAccessor != null) {
            GltfAccessorOps.AccessorData idx = GltfAccessorOps.readAccessor(accessors, bufferViews, buffers, indicesAccessor, options);
            if (idx.components() != 1) {
                throw new IOException("glTF indices must be SCALAR at " + primitiveRef.label());
            }
            indices = new int[idx.count()];
            for (int i = 0; i < idx.count(); i++) {
                indices[i] = GltfAccessorOps.readUnsignedIntComponent(idx, i, 0);
                if (indices[i] < 0 || indices[i] >= vertexCount) {
                    throw new IOException("Vertex index out of range at " + primitiveRef.label() + ": " + indices[i]);
                }
            }
        } else {
            indices = new int[vertexCount];
            Arrays.setAll(indices, i -> i);
        }
        if (mode != 4) {
            int[] input = indices;
            int[] triangles = new int[(int) indexCount];
            for (int i = 0; i < corners - 2; i++) {
                int odd = mode == 5 ? i & 1 : 0;
                triangles[3*i] = input[mode == 6 ? 0 : i + odd];
                triangles[3*i+1] = input[i + 1 - odd];
                triangles[3*i+2] = input[i + 2];
            }
            indices = triangles;
        }
        var ranges = indices == null ? List.<Submesh>of()
            : List.of(new Submesh(0, indices.length, material == null ? "default" : material));
        return new GltfPrimitiveMerger.Draw(mesh, indices, ranges);
    }

    private static MeshData readVertices(Map<String, Object> root, PrimitiveRef primitiveRef, List<Map<String, Object>> accessors,
                                         List<Map<String, Object>> bufferViews, List<byte[]> buffers, MeshLoadOptions options,
                                         Map<AttributeKey, Integer> channels, VertexSchema schema, int vertexCount) throws IOException {
        var inputs = new LinkedHashMap<AttributeKey, GltfAccessorOps.AccessorData>();
        for (var entry : channels.entrySet()) {
            if (accessorCount(accessors, entry.getValue()) != vertexCount) throw new IOException(entry.getKey() + " accessor count mismatch");
            inputs.put(entry.getKey(), GltfAccessorOps.readAccessor(accessors, bufferViews, buffers, entry.getValue(), options));
        }
        MeshData mesh = new MeshData(Topology.TRIANGLES, schema, vertexCount, null, List.of());
        for (var entry : inputs.entrySet()) {
            var key = entry.getKey();
            var data = entry.getValue();
            switch (key.semantic()) {
                case JOINTS -> {
                    Integer skin = resolveSkinIndex(root, primitiveRef);
                    if (skin == null) throw new IOException("JOINTS_0 present but no skin reference could be resolved for primitive");
                    GltfAccessorOps.copyJointAttribute(mesh, data, skinJointCount(root, skin), key.setIndex());
                }
                case WEIGHTS -> GltfAccessorOps.copyWeightsAttribute(mesh, data, key.setIndex());
                case COLOR -> {
                    if (data.components() != 3 && data.components() != 4) throw new IOException("Invalid color accessor");
                    GltfAccessorOps.copyFloatAttribute(mesh, key.semantic(), key.setIndex(), data, data.components());
                    if (data.components() == 3) for (int i = 0; i < vertexCount; i++) mesh.attribute(key).setFloat(i, 3, 1);
                }
                default -> GltfAccessorOps.copyFloatAttribute(mesh, key.semantic(), key.setIndex(), data,
                    mesh.schema().format(key.semantic(), key.setIndex()).components());
            }
        }
        mesh.setMorphTargets(readMorphTargets(root, primitiveRef, primitiveRef.primitive(), accessors, bufferViews, buffers, options, vertexCount));

        return mesh;
    }

    private static AttributeKey attributeKey(String name) throws IOException {
        return switch (name) {
            case "POSITION", "NORMAL", "TANGENT" -> new AttributeKey(AttributeSemantic.valueOf(name), 0);
            default -> {
                int split = name.lastIndexOf('_');
                if (split < 1) yield null;
                AttributeSemantic semantic = switch (name.substring(0, split)) {
                    case "TEXCOORD" -> AttributeSemantic.UV;
                    case "COLOR" -> AttributeSemantic.COLOR;
                    case "WEIGHTS" -> AttributeSemantic.WEIGHTS;
                    case "JOINTS" -> AttributeSemantic.JOINTS;
                    default -> null;
                };
                if (semantic == null) yield null;
                int set = Integer.parseInt(name.substring(split + 1));
                if (set < 0) throw new IOException("Invalid attribute set " + name);
                yield new AttributeKey(semantic, set);
            }
        };
    }

    private static int accessorCount(List<Map<String, Object>> accessors, int index) throws IOException {
        if (index < 0 || index >= accessors.size()) throw new IOException("Invalid accessor index " + index);
        return requiredInt(accessors.get(index), "count");
    }

    private static List<MorphTarget> readMorphTargets(
        Map<String, Object> root,
        PrimitiveRef primitiveRef,
        Map<String, Object> primitive,
        List<Map<String, Object>> accessors,
        List<Map<String, Object>> bufferViews,
        List<byte[]> buffers,
        MeshLoadOptions options,
        int vertexCount
    ) throws IOException {
        Object rawTargets = primitive.get("targets");
        if (rawTargets == null) {
            return List.of();
        }
        List<Map<String, Object>> targets = listOfObjects(rawTargets, primitiveRef.label() + ".targets");
        if (targets.isEmpty()) {
            return List.of();
        }

        List<String> targetNames = morphTargetNames(root, primitiveRef.meshIndex());
        List<MorphTarget> out = new ArrayList<>(targets.size());
        for (int i = 0; i < targets.size(); i++) {
            Map<String, Object> target = targets.get(i);
            Integer posAccessor = numberAsInt(target.get("POSITION"), "targets[" + i + "].POSITION");
            if (posAccessor == null && !target.containsKey("NORMAL") && !target.containsKey("TANGENT"))
                throw new IOException("Empty morph target " + i);
            float[] posDeltas = posAccessor == null ? new float[Math.multiplyExact(vertexCount, 3)] : readMorphDelta(accessors, bufferViews, buffers, posAccessor, options, vertexCount, "POSITION", i);

            Integer normalAccessor = numberAsInt(target.get("NORMAL"), "targets[" + i + "].NORMAL");
            float[] nrm = normalAccessor == null
                ? null
                : readMorphDelta(accessors, bufferViews, buffers, normalAccessor, options, vertexCount, "NORMAL", i);

            Integer tangentAccessor = numberAsInt(target.get("TANGENT"), "targets[" + i + "].TANGENT");
            float[] tan = tangentAccessor == null
                ? null
                : readMorphDelta(accessors, bufferViews, buffers, tangentAccessor, options, vertexCount, "TANGENT", i);

            String targetName = i < targetNames.size() ? targetNames.get(i) : "target_" + i;
            out.add(new MorphTarget(targetName, posDeltas, nrm, tan));
        }
        return out;
    }

    private static float[] readMorphDelta(
        List<Map<String, Object>> accessors,
        List<Map<String, Object>> bufferViews,
        List<byte[]> buffers,
        int accessorIndex,
        MeshLoadOptions options,
        int vertexCount,
        String semantic,
        int targetIndex
    ) throws IOException {
        if (accessorCount(accessors, accessorIndex) != vertexCount) throw new IOException("Morph accessor count mismatch");
        GltfAccessorOps.AccessorData accessor = GltfAccessorOps.readAccessor(accessors, bufferViews, buffers, accessorIndex, options);
        if (accessor.count() != vertexCount) {
            throw new IOException(
                "Morph target " + targetIndex + " " + semantic + " count mismatch: " + accessor.count() + " != " + vertexCount);
        }
        if (accessor.components() != 3 || accessor.componentType() != GltfAccessorOps.COMPONENT_FLOAT) {
            throw new IOException(
                "Morph target " + targetIndex + " " + semantic + " must be VEC3/FLOAT");
        }
        final float[] out;
        try {
            out = new float[Math.multiplyExact(vertexCount, 3)];
        } catch (ArithmeticException ex) {
            throw new IOException(
                "Morph target " + targetIndex + " " + semantic + " allocation overflow for vertexCount=" + vertexCount,
                ex
            );
        }
        for (int i = 0; i < vertexCount; i++) {
            int o = i * 3;
            out[o] = GltfAccessorOps.readFloatComponent(accessor, i, 0);
            out[o + 1] = GltfAccessorOps.readFloatComponent(accessor, i, 1);
            out[o + 2] = GltfAccessorOps.readFloatComponent(accessor, i, 2);
        }
        return out;
    }

    private static List<String> morphTargetNames(Map<String, Object> root, int meshIndex) throws IOException {
        Object meshesValue = root.get("meshes");
        if (meshesValue == null) {
            return List.of();
        }
        List<Map<String, Object>> meshes = listOfObjects(meshesValue, "meshes");
        if (meshIndex < 0 || meshIndex >= meshes.size()) {
            return List.of();
        }
        Map<String, Object> mesh = meshes.get(meshIndex);
        Object extrasValue = mesh.get("extras");
        if (extrasValue == null) {
            return List.of();
        }
        Map<String, Object> extras = asObject(extrasValue, "meshes[" + meshIndex + "].extras");
        Object namesValue = extras.get("targetNames");
        if (namesValue == null) {
            return List.of();
        }
        if (!(namesValue instanceof List<?> rawNames)) {
            throw new IOException("Expected JSON array for meshes[" + meshIndex + "].extras.targetNames");
        }
        List<String> names = new ArrayList<>(rawNames.size());
        for (Object value : rawNames) {
            if (!(value instanceof String s) || s.isBlank()) {
                throw new IOException("Invalid morph target name in meshes[" + meshIndex + "].extras.targetNames");
            }
            names.add(s);
        }
        return names;
    }

    private static Integer resolveSkinIndex(Map<String, Object> root, PrimitiveRef primitiveRef) throws IOException {
        Integer primitiveSkin = numberAsInt(primitiveRef.primitive().get("skin"), "primitive.skin");
        if (primitiveSkin != null) {
            return primitiveSkin;
        }

        Object nodesValue = root.get("nodes");
        if (nodesValue == null) {
            return null;
        }
        List<Map<String, Object>> nodes = listOfObjects(nodesValue, "nodes");
        for (int i = 0; i < nodes.size(); i++) {
            Map<String, Object> node = nodes.get(i);
            Integer nodeMesh = numberAsInt(node.get("mesh"), "nodes[" + i + "].mesh");
            if (nodeMesh == null || nodeMesh != primitiveRef.meshIndex()) {
                continue;
            }
            Integer nodeSkin = numberAsInt(node.get("skin"), "nodes[" + i + "].skin");
            if (nodeSkin != null) {
                return nodeSkin;
            }
        }
        return null;
    }

    private static Integer skinJointCount(Map<String, Object> root, int skinIndex) throws IOException {
        Object skinsValue = root.get("skins");
        if (skinsValue == null) {
            return null;
        }
        List<Map<String, Object>> skins = listOfObjects(skinsValue, "skins");
        if (skinIndex < 0 || skinIndex >= skins.size()) {
            throw new IOException("skin index out of range: " + skinIndex);
        }
        if (skins.isEmpty()) {
            return null;
        }
        Object jointsValue = skins.get(skinIndex).get("joints");
        if (jointsValue == null) {
            return null;
        }
        if (!(jointsValue instanceof List<?> list)) {
            throw new IOException("Expected JSON array for skins[" + skinIndex + "].joints");
        }
        return list.size();
    }

    @SuppressWarnings("unchecked")
    static List<Map<String, Object>> listOfObjects(Object value, String label) throws IOException {
        if (!(value instanceof List<?> list)) {
            throw new IOException("Expected JSON array for " + label);
        }
        List<Map<String, Object>> out = new ArrayList<>(list.size());
        for (Object item : list) {
            out.add(asObject(item, label + " item"));
        }
        return out;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> asObject(Object value, String label) throws IOException {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IOException("Expected JSON object for " + label);
        }
        return (Map<String, Object>) map;
    }

    static String asString(Object value, String label) throws IOException {
        if (!(value instanceof String s)) {
            throw new IOException("Expected string for " + label);
        }
        return s;
    }

    static int requiredInt(Map<String, Object> object, String key) throws IOException {
        Integer value = numberAsInt(object.get(key), key);
        if (value == null) throw new IOException("Missing required field " + key);
        return value;
    }

    static Integer numberAsInt(Object value, String label) throws IOException {
        if (value == null) {
            return null;
        }
        if (!(value instanceof Number n)) {
            throw new IOException("Expected number for " + label);
        }
        if (n.doubleValue() != n.intValue()) throw new IOException("Expected 32-bit integer for " + label);
        return n.intValue();
    }

    static int numberAsInt(Object value, String label, int defaultValue) throws IOException {
        Integer v = numberAsInt(value, label);
        return v == null ? defaultValue : v;
    }

    record PrimitiveRef(int meshIndex, int primitiveIndex, Map<String, Object> primitive) {
        String label() {
            return "meshes[" + meshIndex + "].primitives[" + primitiveIndex + "]";
        }
    }
}
