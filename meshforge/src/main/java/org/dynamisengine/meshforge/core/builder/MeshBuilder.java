package org.dynamisengine.meshforge.core.builder;

import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.core.topology.Topology;

import java.util.Arrays;
import java.util.List;

/**
 * Public class MeshBuilder.
 */
public final class MeshBuilder {
    private final Topology topology;
    private VertexSchema schema = VertexSchema.builder()
        .add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
        .build();

    private float[] positions = new float[48];
    private int positionSize;
    private int[] indices = new int[48];
    private int indexSize;

    /**
     * Creates a new {@code MeshBuilder} instance.
     * @param topology parameter value
     */
    public MeshBuilder(Topology topology) {
        this.topology = topology;
    }

    /**
     * Returns schema.
     * @param schema parameter value
     * @return resulting value
     */
    public MeshBuilder schema(VertexSchema schema) {
        this.schema = schema;
        return this;
    }

    /**
     * Executes vertex.
     * @param x parameter value
     * @param y parameter value
     * @param z parameter value
     * @return resulting value
     */
    public MeshBuilder vertex(float x, float y, float z) {
        if (positionSize == positions.length) positions = Arrays.copyOf(positions, Math.multiplyExact(positionSize, 2));
        positions[positionSize++] = x;
        positions[positionSize++] = y;
        positions[positionSize++] = z;
        return this;
    }

    /**
     * Executes triangle.
     * @param a parameter value
     * @param b parameter value
     * @param c parameter value
     * @return resulting value
     */
    public MeshBuilder triangle(int a, int b, int c) {
        if (indexSize == indices.length) indices = Arrays.copyOf(indices, Math.multiplyExact(indexSize, 2));
        indices[indexSize++] = a;
        indices[indexSize++] = b;
        indices[indexSize++] = c;
        return this;
    }

    /**
     * Creates build.
     * @return resulting value
     */
    public MeshData build() {
        int vertexCount = positionSize / 3;
        int[] indexData = indexSize == 0 ? null : Arrays.copyOf(indices, indexSize);

        List<Submesh> submeshes = indexData == null
            ? List.of()
            : List.of(new Submesh(0, indexData.length, "default"));

        MeshData mesh = new MeshData(topology, schema, vertexCount, indexData, submeshes);
        if (mesh.has(AttributeSemantic.POSITION, 0)) {
            var pos = mesh.attribute(AttributeSemantic.POSITION, 0);
            for (int i = 0; i < vertexCount; i++) {
                int p = i * 3;
                pos.set3f(i, positions[p], positions[p + 1], positions[p + 2]);
            }
        }
        return mesh;
    }
}
