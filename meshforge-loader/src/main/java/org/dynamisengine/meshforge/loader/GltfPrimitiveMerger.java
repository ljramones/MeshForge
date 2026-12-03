package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.NORMAL;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.POSITION;

/** Joins the triangle primitives of one glTF mesh, preserving primitive-local indices and morphs. */
final class GltfPrimitiveMerger {
    private GltfPrimitiveMerger() {
    }

    static MeshData merge(List<MeshData> primitives) throws IOException {
        VertexSchema.Builder schema = VertexSchema.builder();
        var formats = new LinkedHashMap<AttributeSemantic, VertexFormat>();
        boolean hasNormals = primitives.stream().anyMatch(p -> p.has(NORMAL, 0));
        int targetCount = primitives.getFirst().morphTargets().size();
        List<Part> parts = new ArrayList<>(primitives.size());
        int vertexCount = 0;
        int indexCount = 0;
        for (var mesh : primitives) {
            if (mesh.morphTargets().size() != targetCount) {
                throw new IOException("Primitives in a glTF mesh must have the same morph target count");
            }
            for (var entry : mesh.schema().entries()) {
                formats.put(entry.getKey().semantic(), entry.getValue());
            }
            // Flat face normals need separate vertices at shared corners.
            boolean flatNormals = hasNormals && !mesh.has(NORMAL, 0);
            Part part = new Part(mesh, flatNormals ? mesh.indicesOrNull() : null, flatNormals);
            if (part.indexCount() % 3 != 0) {
                throw new IOException("A TRIANGLES primitive must contain a whole number of triangles");
            }
            parts.add(part);
            vertexCount = Math.addExact(vertexCount, part.vertexCount());
            indexCount = Math.addExact(indexCount, part.indexCount());
        }
        formats.forEach(schema::add);
        MeshData merged = new MeshData(schema.build(), vertexCount);
        int[] indices = new int[indexCount];
        List<Submesh> ranges = new ArrayList<>(parts.size());
        int firstVertex = 0;
        int firstIndex = 0;
        for (var part : parts) {
            MeshData mesh = part.mesh();
            for (var entry : mesh.schema().entries()) {
                var src = mesh.attribute(entry.getKey());
                var dst = merged.attribute(entry.getKey());
                if (src.rawFloatArrayOrNull() != null) {
                    part.copy(src.rawFloatArrayOrNull(), dst.rawFloatArrayOrNull(), entry.getValue().components(), firstVertex);
                } else {
                    part.copy(src.rawIntArrayOrNull(), dst.rawIntArrayOrNull(), entry.getValue().components(), firstVertex);
                }
            }
            if (part.flatNormals()) {
                part.fillFlatNormals(merged, firstVertex);
            }
            int[] localIndices = mesh.indicesOrNull();
            for (int i = 0; i < part.indexCount(); i++) {
                int local = localIndices == null || part.corners() != null ? i : localIndices[i];
                indices[firstIndex + i] = firstVertex + local;
            }
            Object material = mesh.submeshes().isEmpty() ? "default" : mesh.submeshes().getFirst().materialId();
            ranges.add(new Submesh(firstIndex, part.indexCount(), material));
            firstIndex += part.indexCount();
            firstVertex += part.vertexCount();
        }
        merged.setIndices(indices);
        merged.setSubmeshes(ranges);
        for (int t = 0; t < targetCount; t++) {
            mergeTarget(merged, parts, t);
        }
        return merged;
    }

    private static void mergeTarget(MeshData merged, List<Part> parts, int index) {
        int length = Math.multiplyExact(merged.vertexCount(), 3);
        float[] positions = new float[length];
        float[] normals = null;
        float[] tangents = null;
        int first = 0;
        for (var part : parts) {
            MorphTarget target = part.mesh().morphTargets().get(index);
            part.copy(target.positionDeltas(), positions, 3, first);
            float[] n = target.normalDeltas();
            if (n != null) {
                if (normals == null) {
                    normals = new float[length];
                }
                part.copy(n, normals, 3, first);
            }
            float[] t = target.tangentDeltas();
            if (t != null) {
                if (tangents == null) {
                    tangents = new float[length];
                }
                part.copy(t, tangents, 3, first);
            }
            first += part.vertexCount();
        }
        String name = parts.getFirst().mesh().morphTargets().get(index).name();
        merged.addMorphTarget(new MorphTarget(name, positions, normals, tangents));
    }

    /** A non-null corner map expands an indexed primitive into independent triangle corners. */
    private record Part(MeshData mesh, int[] corners, boolean flatNormals) {
        int vertexCount() {
            return corners == null ? mesh.vertexCount() : corners.length;
        }

        int indexCount() {
            return mesh.indicesOrNull() == null ? mesh.vertexCount() : mesh.indicesOrNull().length;
        }

        void copy(Object source, Object dest, int components, int firstVertex) {
            int offset = firstVertex * components;
            if (corners == null) {
                System.arraycopy(source, 0, dest, offset, mesh.vertexCount() * components);
            } else {
                for (int i = 0; i < corners.length; i++) {
                    System.arraycopy(source, corners[i] * components, dest, offset + i * components, components);
                }
            }
        }

        void fillFlatNormals(MeshData merged, int firstVertex) {
            var positions = VertexSchema.builder().add(POSITION, VertexFormat.F32x3).build();
            var faces = new MeshData(positions, vertexCount());
            copy(mesh.attribute(POSITION, 0).rawFloatArrayOrNull(),
                faces.attribute(POSITION, 0).rawFloatArrayOrNull(), 3, 0);
            MeshPipeline.run(faces, Ops.normals(180f));
            System.arraycopy(faces.attribute(NORMAL, 0).rawFloatArrayOrNull(), 0,
                merged.attribute(NORMAL, 0).rawFloatArrayOrNull(), firstVertex * 3, vertexCount() * 3);
        }
    }
}
