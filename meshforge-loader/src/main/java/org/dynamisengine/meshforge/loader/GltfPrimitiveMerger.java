package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.attr.AttributeKey;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.MorphTarget;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.vectrix.core.Vector3f;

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

    /** Each primitive has independent draw state, even when it shares all vertex streams. */
    record Draw(MeshData mesh, int[] indices, List<Submesh> ranges) {
        Draw(MeshData mesh) {
            this(mesh, mesh.indicesOrNull(), List.copyOf(mesh.submeshes()));
        }
    }

    static MeshData merge(List<MeshData> primitives) throws IOException {
        return mergeDraws(primitives.stream().map(Draw::new).toList(), MeshLoadOptions.defaults(), false);
    }

    static MeshData mergeScene(List<MeshData> instances, MeshLoadOptions options) throws IOException {
        return mergeDraws(instances.stream().map(Draw::new).toList(), options, true);
    }

    static MeshData mergeDraws(List<Draw> primitives, MeshLoadOptions options, boolean independentMorphs) throws IOException {
        var bases = new java.util.IdentityHashMap<MeshData, Integer>();
        VertexSchema.Builder schema = VertexSchema.builder();
        var formats = new LinkedHashMap<AttributeKey, VertexFormat>();
        boolean hasNormals = primitives.stream().anyMatch(p -> p.mesh().has(NORMAL, 0));
        long targetCount = independentMorphs ? primitives.stream().mapToLong(m -> m.mesh().morphTargets().size()).sum()
            : primitives.getFirst().mesh().morphTargets().size();
        List<Part> parts = new ArrayList<>(primitives.size());
        int vertexCount = 0;
        int indexCount = 0;
        for (var draw : primitives) {
            var mesh = draw.mesh();
            if (!independentMorphs && mesh.morphTargets().size() != targetCount) {
                throw new IOException("Primitives in a glTF mesh must have the same morph target count");
            }
            for (var entry : mesh.schema().entries()) {
                formats.put(entry.getKey(), entry.getValue());
            }
            // Flat face normals need separate vertices at shared corners.
            boolean flatNormals = hasNormals && !mesh.has(NORMAL, 0);
            Integer base = independentMorphs || flatNormals ? null : bases.putIfAbsent(mesh, vertexCount);
            Part part = new Part(draw, flatNormals ? draw.indices() : null, flatNormals,
                base == null ? vertexCount : base, base == null);
            if (part.indexCount() % 3 != 0) {
                throw new IOException("A TRIANGLES primitive must contain a whole number of triangles");
            }
            parts.add(part);
            if (part.unique()) vertexCount = Math.addExact(vertexCount, part.vertexCount());
            indexCount = Math.addExact(indexCount, part.indexCount());
        }
        formats.forEach((key, format) -> schema.add(key.semantic(), key.setIndex(), format));
        options.geometry(vertexCount, indexCount, formats.values().stream().mapToLong(VertexFormat::bytesPerVertex).sum()
            + 36L * targetCount);
        MeshData merged = new MeshData(schema.build(), vertexCount);
        int[] indices = new int[indexCount];
        List<Submesh> ranges = new ArrayList<>(parts.size());
        int firstIndex = 0;
        for (var part : parts) {
            MeshData mesh = part.mesh();
            int firstVertex = part.base();
            if (part.unique()) for (var entry : mesh.schema().entries()) {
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
            if (part.unique()) for (var key : formats.keySet()) {
                if (key.semantic() == AttributeSemantic.WEIGHTS && key.setIndex() == 0 && !mesh.has(key)) {
                    var weights = merged.attribute(key);
                    for (int i = 0; i < part.vertexCount(); i++) weights.setFloat(firstVertex + i, 0, 1f);
                }
            }
            int[] localIndices = part.draw().indices();
            for (int i = 0; i < part.indexCount(); i++) {
                int local = localIndices == null || part.corners() != null ? i : localIndices[i];
                indices[firstIndex + i] = firstVertex + local;
            }
            if (part.draw().ranges().isEmpty()) {
                ranges.add(new Submesh(firstIndex, part.indexCount(), "default"));
            } else {
                for (var range : part.draw().ranges()) {
                    ranges.add(new Submesh(firstIndex + range.firstIndex(), range.indexCount(), range.materialId()));
                }
            }
            firstIndex += part.indexCount();
        }
        merged.setIndices(indices);
        merged.setSubmeshes(ranges);
        if (independentMorphs) {
            for (var part : parts) {
                for (int t = 0; t < part.mesh().morphTargets().size(); t++) mergeTarget(merged, List.of(part), t);
            }
        } else {
            for (int t = 0; t < targetCount; t++) mergeTarget(merged, parts, t);
        }
        return merged;
    }

    private static void mergeTarget(MeshData merged, List<Part> parts, int index) {
        int length = Math.multiplyExact(merged.vertexCount(), 3);
        float[] positions = new float[length];
        float[] normals = null;
        float[] tangents = null;
        for (var part : parts) {
            if (!part.unique()) continue;
            int first = part.base();
            MorphTarget target = part.mesh().morphTargets().get(index);
            part.copyMorph(target.positionView(), positions, first);
            var n = target.normalView();
            if (n != null) {
                if (normals == null) {
                    normals = new float[length];
                }
                part.copyMorph(n, normals, first);
            }
            var t = target.tangentView();
            if (t != null) {
                if (tangents == null) {
                    tangents = new float[length];
                }
                part.copyMorph(t, tangents, first);
            }
        }
        String name = parts.getFirst().mesh().morphTargets().get(index).name();
        merged.addMorphTarget(new MorphTarget(name, positions, normals, tangents));
    }

    /** A non-null corner map expands an indexed primitive into independent triangle corners. */
    private record Part(Draw draw, int[] corners, boolean flatNormals, int base, boolean unique) {
        MeshData mesh() { return draw.mesh(); }

        int vertexCount() {
            return corners == null ? mesh().vertexCount() : corners.length;
        }

        int indexCount() {
            return draw.indices() == null ? mesh().vertexCount() : draw.indices().length;
        }

        void copy(Object source, Object dest, int components, int firstVertex) {
            int offset = firstVertex * components;
            if (corners == null) {
                System.arraycopy(source, 0, dest, offset, mesh().vertexCount() * components);
            } else {
                for (int i = 0; i < corners.length; i++) {
                    System.arraycopy(source, corners[i] * components, dest, offset + i * components, components);
                }
            }
        }

        void copyMorph(java.nio.FloatBuffer source, float[] dest, int firstVertex) {
            if (corners == null) source.get(0, dest, firstVertex * 3, source.remaining());
            else for (int i = 0; i < corners.length; i++) source.get(corners[i]*3, dest, (firstVertex+i)*3, 3);
        }

        void fillFlatNormals(MeshData merged, int firstVertex) {
            var p = merged.attribute(POSITION, 0);
            var normal = merged.attribute(NORMAL, 0);
            var edge = new Vector3f();
            var other = new Vector3f();
            for (int a = firstVertex; a < firstVertex + vertexCount(); a += 3) {
                for (int c = 0; c < 3; c++) {
                    edge.setComponent(c, p.getFloat(a+1,c) - p.getFloat(a,c));
                    other.setComponent(c, p.getFloat(a+2,c) - p.getFloat(a,c));
                }
                edge.cross(other);
                if (edge.lengthSquared() > 0) edge.normalize();
                for (int v = a; v < a+3; v++) normal.set3f(v, edge.x, edge.y, edge.z);
            }
        }
    }
}
