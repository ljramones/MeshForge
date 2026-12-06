package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.gltf.GltfAccessor;
import org.dynamisengine.gltf.GltfDocument;
import org.dynamisengine.gltf.GltfLimits;
import org.dynamisengine.gltf.GltfReader;
import org.dynamisengine.gltf.ResourceResolver;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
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

    @Override
    public MeshData load(Path path) throws IOException {
        return load(path, MeshLoadOptions.defaults());
    }

    @Override
    public MeshData load(Path path, MeshLoadOptions options) throws IOException {
        return readMeshes(path, options, true).getFirst();
    }

    /** Reads each mesh definition in local coordinates, in glTF mesh-index order. */
    public List<MeshData> loadMeshes(Path path, MeshLoadOptions options) throws IOException {
        return readMeshes(path, options, false);
    }

    private List<MeshData> readMeshes(Path path, MeshLoadOptions supplied, boolean bakeScene) throws IOException {
        var options = defaults(supplied);
        var name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (!name.endsWith(".gltf") && !name.endsWith(".glb")) throw new IOException("Unsupported glTF extension: " + path);
        ResourceResolver resolver = uri -> {
            Path file = ResourceResolver.resolve(path, uri);
            options.externalBuffer(uri, file);
            return Files.newInputStream(file);
        };
        var doc = GltfReader.read(path, resolver, limits(options));
        try {
            return decode(doc, options, bakeScene);
        } catch (IOException | RuntimeException ex) {
            throw new IOException(path + ": " + ex.getMessage(), ex);
        }
    }

    @Override
    public MeshData load(String name, ByteBuffer bytes, MeshLoadOptions supplied) throws IOException {
        var options = defaults(supplied);
        var doc = GltfReader.read(bytes, options.resourceResolver(), limits(options), name.toLowerCase(Locale.ROOT).endsWith(".glb"));
        return decode(doc, options, true).getFirst();
    }

    @Override
    public MeshData load(String name, InputStream input, MeshLoadOptions supplied) throws IOException {
        var options = defaults(supplied);
        var doc = GltfReader.read(input, options.resourceResolver(), limits(options), name.toLowerCase(Locale.ROOT).endsWith(".glb"));
        return decode(doc, options, true).getFirst();
    }

    private static MeshLoadOptions defaults(MeshLoadOptions options) {
        return options == null ? MeshLoadOptions.defaults() : options;
    }

    private static GltfLimits limits(MeshLoadOptions options) {
        return new GltfLimits(GltfLimits.DEFAULT.maxInputBytes(), options.maxDecodedBytes());
    }

    private List<MeshData> decode(GltfDocument doc, MeshLoadOptions options, boolean singleMesh) throws IOException {
        if (!doc.source().containsKey("accessors")) throw new IOException("Expected JSON array for accessors");
        var definitions = doc.meshes();
        if (definitions.isEmpty()) {
            throw new IOException("glTF has no mesh definitions");
        }
        int materialCount = doc.materials().size();
        List<MeshData> meshes = new ArrayList<>(definitions.size());
        long decoded = 0;
        int skipped = 0;
        for (int m = 0; m < definitions.size(); m++) {
            var primitives = definitions.get(m).primitives();
            if (primitives.isEmpty()) {
                throw new IOException("meshes[" + m + "] has no primitives");
            }
            var parts = new ArrayList<GltfPrimitiveMerger.Draw>(primitives.size());
            var vertices = new java.util.HashMap<VertexStreams, MeshData>();
            for (int i = 0; i < primitives.size(); i++) {
                var ref = new PrimitiveRef(m, i, primitives.get(i));
                int mode = ref.primitive().mode();
                if (mode >= 0 && mode < 4) {
                    skipped++;
                    continue;
                }
                if (mode < 4 || mode > 6) throw new IOException("Invalid primitive mode at " + ref.label());
                var primitive = ref.primitive();
                var attributes = primitive.attributes();
                var streams = new VertexStreams(attributes, primitive.targets(), primitive.skin());
                MeshData shared = vertices.get(streams);
                var draw = readPrimitive(doc, ref, options, materialCount, decoded, shared);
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
            "Skipped {0} point or line primitives", skipped);
        return singleMesh ? List.of(GltfScene.bake(doc, meshes, options)) : List.copyOf(meshes);
    }

    private record VertexStreams(Map<String, Integer> attributes, List<Map<String, Integer>> targets, Integer skin) {}

    private static GltfPrimitiveMerger.Draw readPrimitive(
        GltfDocument doc, PrimitiveRef primitiveRef, MeshLoadOptions options, int materialCount, long previousBytes, MeshData shared
    ) throws IOException {
        var primitive = primitiveRef.primitive();

        int mode = primitive.mode();
        Integer material = primitive.material();
        if (material != null && (material < 0 || material >= materialCount)) {
            throw new IOException("Material index out of range at " + primitiveRef.label() + ": " + material);
        }
        var attrs = primitive.attributes();
        Integer positionAccessorIndex = attrs.get("POSITION");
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
            channels.put(key, attr.getValue());
            stride += format.bytesPerVertex();
            schemaBuilder.add(key.semantic(), key.setIndex(), format);
        }
        int vertexCount = accessor(doc, positionAccessorIndex).count();
        var targets = primitive.targets();
        options.geometry(vertexCount, 0, stride + 36L * targets.size());
        Integer indicesAccessor = primitive.indices();
        int corners = indicesAccessor == null ? vertexCount : accessor(doc, indicesAccessor).count();
        if (mode == 4 && corners % 3 != 0) throw new IOException("Incomplete TRIANGLES primitive at " + primitiveRef.label());
        long indexCount = mode == 4 ? corners : 3L * Math.max(0, corners - 2);
        options.geometry(vertexCount, Math.max(corners, indexCount), stride + 36L * targets.size());
        long vertexBytes = shared == null ? vertexCount * (stride + 36L*targets.size()) : 0;
        long indexBytes = indexCount * Integer.BYTES;
        if (vertexBytes + indexBytes > options.maxDecodedBytes() - previousBytes)
            throw new IOException("Decoded primitives exceed byte limit");
        MeshData mesh = shared;
        if (mesh == null) {
            mesh = readVertices(doc, primitiveRef, channels, schemaBuilder.build(), vertexCount);
        }
        int[] indices = null;
        if (indicesAccessor != null) {
            GltfAccessor idx = accessor(doc, indicesAccessor);
            requireUnsigned(idx);
            if (idx.components() != 1) {
                throw new IOException("glTF indices must be SCALAR at " + primitiveRef.label());
            }
            indices = new int[idx.count()];
            for (int i = 0; i < idx.count(); i++) {
                indices[i] = (int) idx.getInteger(i, 0);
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

    private static MeshData readVertices(GltfDocument doc, PrimitiveRef primitiveRef,
                                         Map<AttributeKey, Integer> channels, VertexSchema schema, int vertexCount) throws IOException {
        var inputs = new LinkedHashMap<AttributeKey, GltfAccessor>();
        for (var entry : channels.entrySet()) {
            var accessor = accessor(doc, entry.getValue());
            if (accessor.count() != vertexCount) throw new IOException(entry.getKey() + " accessor count mismatch");
            inputs.put(entry.getKey(), accessor);
        }
        MeshData mesh = new MeshData(Topology.TRIANGLES, schema, vertexCount, null, List.of());
        for (var entry : inputs.entrySet()) {
            var key = entry.getKey();
            var data = entry.getValue();
            switch (key.semantic()) {
                case JOINTS -> {
                    Integer skin = resolveSkinIndex(doc, primitiveRef);
                    if (skin == null) throw new IOException("JOINTS_0 present but no skin reference could be resolved for primitive");
                    copyJointAttribute(mesh, data, doc.skins().get(skin).joints().size(), key.setIndex());
                }
                case WEIGHTS -> copyWeightsAttribute(mesh, data, key.setIndex());
                case COLOR -> {
                    if (data.components() != 3 && data.components() != 4) throw new IOException("Invalid color accessor");
                    copyFloatAttribute(mesh, key.semantic(), key.setIndex(), data, data.components());
                    if (data.components() == 3) for (int i = 0; i < vertexCount; i++) mesh.attribute(key).setFloat(i, 3, 1);
                }
                default -> copyFloatAttribute(mesh, key.semantic(), key.setIndex(), data,
                    mesh.schema().format(key.semantic(), key.setIndex()).components());
            }
        }
        var weightSets = inputs.keySet().stream().filter(k -> k.semantic() == AttributeSemantic.WEIGHTS)
            .sorted(java.util.Comparator.comparingInt(AttributeKey::setIndex)).toList();
        if (!weightSets.isEmpty()) {
            if (weightSets.getFirst().setIndex() != 0) throw new IOException("Missing WEIGHTS_0");
            float[][] weights = weightSets.stream().map(k -> mesh.attribute(k).rawFloatArrayOrNull()).toArray(float[][]::new);
            for (int v = 0; v < vertexCount; v++) {
                int p = v * 4;
                double sum = 0;
                for (float[] set : weights) for (int k = 0; k < 4; k++) sum += set[p+k];
                if (sum == 0) weights[0][p] = 1;
                else if (sum != 1) {
                    for (float[] set : weights) for (int k = 0; k < 4; k++) set[p+k] = (float)(set[p+k] / sum);
                }
            }
        }
        mesh.setMorphTargets(readMorphTargets(doc, primitiveRef, vertexCount));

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

    private static GltfAccessor accessor(GltfDocument doc, int index) throws IOException {
        if (index < 0 || index >= doc.accessors().size()) throw new IOException("Invalid accessor index " + index);
        return doc.accessors().get(index);
    }

    private static List<MorphTarget> readMorphTargets(GltfDocument doc, PrimitiveRef ref, int vertexCount) throws IOException {
        var out = new ArrayList<MorphTarget>();
        var names = doc.meshes().get(ref.meshIndex()).targetNames();
        for (var target : ref.primitive().targets()) {
            int index = out.size();
            float[] positions = morphDelta(doc, target.get("POSITION"), vertexCount, "POSITION", index);
            float[] normals = morphDelta(doc, target.get("NORMAL"), vertexCount, "NORMAL", index);
            float[] tangents = morphDelta(doc, target.get("TANGENT"), vertexCount, "TANGENT", index);
            if (positions == null && normals == null && tangents == null) throw new IOException("Empty morph target " + index);
            String name = index < names.size() ? names.get(index) : "target_" + index;
            if (name.isBlank()) throw new IOException("Invalid morph target name at " + index);
            out.add(new MorphTarget(name, positions == null ? new float[Math.multiplyExact(vertexCount, 3)] : positions,
                normals, tangents));
        }
        return out;
    }

    private static float[] morphDelta(GltfDocument doc, Integer id, int count, String semantic, int target) throws IOException {
        if (id == null) return null;
        var a = accessor(doc, id);
        if (a.count() != count) throw new IOException("Morph accessor count mismatch");
        if (!a.type().equals("VEC3") || a.componentType() != 5126)
            throw new IOException("Morph target " + target + " " + semantic + " must be VEC3/FLOAT");
        float[] out = new float[Math.multiplyExact(count, 3)];
        for (int i = 0; i < count; i++)
            for (int c = 0; c < 3; c++) out[3 * i + c] = a.getFloat(i, c);
        return out;
    }

    private static Integer resolveSkinIndex(GltfDocument doc, PrimitiveRef ref) {
        if (ref.primitive().skin() != null) return ref.primitive().skin();
        for (var node : doc.nodes())
            if (node.mesh() != null && node.mesh() == ref.meshIndex() && node.skin() != null) return node.skin();
        return null;
    }

    private static void requireUnsigned(GltfAccessor accessor) throws IOException {
        int type = accessor.componentType();
        if (type != 5121 && type != 5123 && type != 5125) throw new IOException("Expected unsigned integer accessor");
    }

    private static void copyFloatAttribute(
        MeshData mesh,
        AttributeSemantic semantic,
        int set,
        GltfAccessor accessor,
        int expectedComponents
    ) throws IOException {
        if (accessor.components() != expectedComponents) {
            throw new IOException(
                semantic + " accessor components mismatch: expected " + expectedComponents + " got " + accessor.components());
        }
        if (accessor.componentType() == 5125) throw new IOException("Unsupported float attribute componentType: 5125");
        var view = mesh.attribute(semantic, set);
        for (int i = 0; i < accessor.count(); i++) {
            for (int c = 0; c < expectedComponents; c++) {
                view.setFloat(i, c, accessor.getFloat(i, c));
            }
        }
    }

    private static void copyJointAttribute(
        MeshData mesh,
        GltfAccessor accessor,
        int skinJointCount, int set
    ) throws IOException {
        requireUnsigned(accessor);
        if (accessor.components() != 4) {
            throw new IOException("JOINTS_0 accessor components mismatch: expected 4 got " + accessor.components());
        }
        var view = mesh.attribute(AttributeSemantic.JOINTS, set);
        for (int i = 0; i < accessor.count(); i++) {
            for (int c = 0; c < 4; c++) {
                int joint = (int) accessor.getInteger(i, c);
                if (joint < 0 || joint >= skinJointCount) {
                    throw new IOException(
                        "JOINTS_0 value out of range at vertex " + i + " component " + c
                            + ": " + joint + " (skin jointCount=" + skinJointCount + ")"
                    );
                }
                view.setInt(i, c, joint);
            }
        }
    }

    private static void copyWeightsAttribute(MeshData mesh, GltfAccessor accessor, int set) throws IOException {
        if (accessor.components() != 4) {
            throw new IOException("WEIGHTS_0 accessor components mismatch: expected 4 got " + accessor.components());
        }
        int type = accessor.componentType();
        if (type != 5126 && type != 5121 && type != 5123) throw new IOException("Unsupported WEIGHTS component type");
        var output = mesh.attribute(AttributeSemantic.WEIGHTS, set).rawFloatArrayOrNull();
        for (int i = 0; i < accessor.count(); i++) {
            for (int k = 0; k < 4; k++) {
                float w = accessor.getFloat(i, k);
                if (!Float.isFinite(w) || w < 0) throw new IOException("Invalid WEIGHTS_" + set + " at vertex " + i);
                output[4*i+k] = w;
            }
        }
    }

    record PrimitiveRef(int meshIndex, int primitiveIndex, GltfDocument.Primitive primitive) {
        String label() {
            return "meshes[" + meshIndex + "].primitives[" + primitiveIndex + "]";
        }
    }
}
