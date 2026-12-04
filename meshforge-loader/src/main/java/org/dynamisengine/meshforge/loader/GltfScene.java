package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.vectrix.core.Matrix4f;
import org.dynamisengine.vectrix.core.Vector3f;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;

/** Flattens the selected node tree while leaving the local mesh definitions intact. */
final class GltfScene {
    private GltfScene() {}

    private record Visit(int node, Matrix4f parent) {}

    static MeshData bake(Map<String, Object> document, List<MeshData> meshes, MeshLoadOptions options) throws IOException {
        if (!document.containsKey("scenes") && !document.containsKey("nodes")) {
            return combine(meshes, options);
        }
        var nodes = GltfMeshLoader.listOfObjects(document.getOrDefault("nodes", List.of()), "nodes");
        List<Integer> roots;
        if (document.containsKey("scenes")) {
            var scenes = GltfMeshLoader.listOfObjects(document.get("scenes"), "scenes");
            int scene = GltfMeshLoader.numberAsInt(document.get("scene"), "scene", 0);
            if (scene < 0 || scene >= scenes.size()) throw new IOException("Invalid default scene");
            roots = references(scenes.get(scene), "nodes", nodes.size());
        } else {
            boolean[] child = new boolean[nodes.size()];
            for (var node : nodes) for (int id : references(node, "children", nodes.size())) child[id] = true;
            roots = new ArrayList<>();
            for (int id = 0; id < nodes.size(); id++) if (!child[id]) roots.add(id);
            if (!nodes.isEmpty() && roots.isEmpty()) throw new IOException("Cyclic glTF nodes");
        }

        var queue = new ArrayDeque<Visit>();
        var identity = new Matrix4f();
        for (int i = roots.size() - 1; i >= 0; i--) queue.push(new Visit(roots.get(i), identity));
        boolean[] seen = new boolean[nodes.size()];
        List<MeshData> parts = new ArrayList<>();
        long bytes = 0, vertices = 0, indices = 0;
        while (!queue.isEmpty()) {
            var visit = queue.pop();
            if (seen[visit.node()]) throw new IOException("Repeated node in scene tree");
            seen[visit.node()] = true;
            var node = nodes.get(visit.node());
            var world = new Matrix4f(visit.parent()).mul(localTransform(node));
            if (node.containsKey("mesh")) {
                int index = GltfMeshLoader.requiredInt(node, "mesh");
                if (index < 0 || index >= meshes.size()) throw new IOException("Invalid node mesh index");
                var mesh = meshes.get(index);
                vertices += mesh.vertexCount();
                indices += mesh.indicesOrNull() == null ? mesh.vertexCount() : mesh.indicesOrNull().length;
                options.geometry(vertices, indices, 0);
                bytes += byteSize(mesh);
                if (bytes > options.maxDecodedBytes()) throw new IOException("Scene exceeds decoded byte limit");
                parts.add(transform(mesh, world, options));
            }
            var children = references(node, "children", nodes.size());
            for (int i = children.size() - 1; i >= 0; i--) queue.push(new Visit(children.get(i), world));
        }
        return combine(parts, options);
    }

    private static MeshData combine(List<MeshData> parts, MeshLoadOptions options) throws IOException {
        parts = parts.stream().filter(m -> m.vertexCount() > 0 && (m.indicesOrNull() == null || m.indicesOrNull().length > 0)).toList();
        if (parts.isEmpty()) return new MeshData(VertexSchema.builder().add(POSITION, VertexFormat.F32x3).build(), 0);
        if (parts.size() == 1) return parts.getFirst();
        return GltfPrimitiveMerger.mergeScene(parts, options);
    }

    static long byteSize(MeshData mesh) {
        long stride = 36L * mesh.morphTargets().size();
        for (var entry : mesh.schema().entries()) stride += entry.getValue().bytesPerVertex();
        return mesh.vertexCount() * stride + (mesh.indicesOrNull() == null ? 0 : 4L * mesh.indicesOrNull().length);
    }

    private static List<Integer> references(Map<String, Object> object, String field, int size) throws IOException {
        if (!(object.getOrDefault(field, List.of()) instanceof List<?> values)) throw new IOException("Expected node references");
        var refs = new ArrayList<Integer>(values.size());
        for (var value : values) {
            Integer id = GltfMeshLoader.numberAsInt(value, field);
            if (id == null || id < 0 || id >= size) throw new IOException("Invalid node reference");
            refs.add(id);
        }
        return refs;
    }

    private static Matrix4f localTransform(Map<String, Object> node) throws IOException {
        if (node.containsKey("matrix")) return new Matrix4f().set(vector(node, "matrix", new float[16]));
        float[] t = vector(node, "translation", new float[3]);
        float[] r = vector(node, "rotation", new float[]{0,0,0,1});
        float[] s = vector(node, "scale", new float[]{1,1,1});
        return new Matrix4f().translationRotateScale(t[0], t[1], t[2], r[0], r[1], r[2], r[3], s[0], s[1], s[2]);
    }

    private static float[] vector(Map<String, Object> node, String field, float[] out) throws IOException {
        if (!node.containsKey(field)) return out;
        if (!(node.get(field) instanceof List<?> values) || values.size() != out.length) throw new IOException("Invalid " + field);
        for (int i = 0; i < out.length; i++) {
            if (!(values.get(i) instanceof Number n) || !Float.isFinite(n.floatValue())) throw new IOException("Invalid " + field);
            out[i] = n.floatValue();
        }
        return out;
    }

    private static MeshData transform(MeshData source, Matrix4f world, MeshLoadOptions options) throws IOException {
        float det = world.determinant3x3();
        if ((world.properties() & Matrix4f.PROPERTY_IDENTITY) != 0) return source;
        int[] indices = source.indicesOrNull();
        if (det < 0) {
            if (indices == null) {
                options.geometry(source.vertexCount(), source.vertexCount(), 12);
                indices = new int[source.vertexCount()];
                Arrays.setAll(indices, i -> i);
            } else {
                indices = indices.clone();
            }
            for (int i = 0; i < indices.length; i += 3) {
                int b = indices[i + 1];
                indices[i + 1] = indices[i + 2];
                indices[i + 2] = b;
            }
        }
        var result = new MeshData(source.topology(), source.schema(), source.vertexCount(), indices, source.submeshes());
        var normal = det == 0 ? new Matrix4f().zero() : world.normal(new Matrix4f());
        for (var entry : source.schema().entries()) {
            var key = entry.getKey();
            var src = source.attribute(key);
            var dst = result.attribute(key);
            if (src.rawFloatArrayOrNull() == null) {
                System.arraycopy(src.rawIntArrayOrNull(), 0, dst.rawIntArrayOrNull(), 0, src.rawIntArrayOrNull().length);
                continue;
            }
            var data = dst.rawFloatArrayOrNull();
            System.arraycopy(src.rawFloatArrayOrNull(), 0, data, 0, data.length);
            switch (key.semantic()) {
                case POSITION -> apply(data, 3, world, true, false);
                case NORMAL -> apply(data, 3, normal, false, true);
                case TANGENT -> {
                    apply(data, 4, world, false, true);
                    if (det < 0) for (int i = 3; i < data.length; i += 4) data[i] = -data[i];
                }
                default -> { }
            }
        }
        for (var target : source.morphTargets()) {
            float[] p = target.positionDeltas(), n = target.normalDeltas(), t = target.tangentDeltas();
            apply(p, 3, world, false, false);
            if (n != null) apply(n, 3, normal, false, false);
            if (t != null) apply(t, 3, world, false, false);
            result.addMorphTarget(new MorphTarget(target.name(), p, n, t));
        }
        return result;
    }

    private static void apply(float[] data, int stride, Matrix4f matrix, boolean point, boolean normalize) {
        var v = new Vector3f();
        for (int i = 0; i < data.length; i += stride) {
            v.set(data[i], data[i+1], data[i+2]);
            if (point) matrix.transformPosition(v);
            else matrix.transformDirection(v);
            if (normalize && v.lengthSquared() > 0) v.normalize();
            data[i] = v.x;
            data[i+1] = v.y;
            data[i+2] = v.z;
        }
    }
}
