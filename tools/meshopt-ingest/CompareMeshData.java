import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;

/** Compare every imported field, including floating-point attribute bits. */
public class CompareMeshData {
    public static void main(String[] args) throws Exception {
        var loaders = MeshLoaders.defaults();
        MeshData actual = loaders.load(Path.of(args[0])), expected = loaders.load(Path.of(args[1]));
        require(actual.topology() == expected.topology(), "topology");
        require(actual.vertexCount() == expected.vertexCount(), "vertex count");
        require(actual.attributeFormats().equals(expected.attributeFormats()), "attribute formats");
        require(
                java.util.List.copyOf(actual.schema().entries())
                        .equals(java.util.List.copyOf(expected.schema().entries())),
                "ordered schema");
        require(Arrays.equals(actual.indicesOrNull(), expected.indicesOrNull()), "indices");
        require(actual.submeshes().equals(expected.submeshes()), "submeshes and materials");
        require(Objects.equals(actual.boundsOrNull(), expected.boundsOrNull()), "bounds");
        require(
                actual.meshletPartitionOrNull() == null
                        && expected.meshletPartitionOrNull() == null,
                "imported meshlet state");
        for (var entry : actual.schema().entries()) {
            var a = actual.attribute(entry.getKey());
            var b = expected.attribute(entry.getKey());
            for (int v = 0; v < actual.vertexCount(); v++)
                for (int c = 0; c < a.format().components(); c++) {
                    boolean same =
                            switch (a.format().kind()) {
                                case FLOAT ->
                                        Float.floatToRawIntBits(a.getFloat(v, c))
                                                == Float.floatToRawIntBits(b.getFloat(v, c));
                                default -> a.getInt(v, c) == b.getInt(v, c);
                            };
                    if (!same)
                        throw new AssertionError(
                                entry.getKey() + " vertex " + v + " component " + c);
                }
        }
        require(actual.morphTargets().size() == expected.morphTargets().size(), "morph count");
        for (int i = 0; i < actual.morphTargets().size(); i++) {
            var a = actual.morphTargets().get(i);
            var b = expected.morphTargets().get(i);
            require(Objects.equals(a.name(), b.name()), "morph name");
            floats(a.positionDeltas(), b.positionDeltas());
            floats(a.normalDeltas(), b.normalDeltas());
            floats(a.tangentDeltas(), b.tangentDeltas());
        }
        System.out.printf(
                "%s vertices=%d indices=%d submeshes=%d exact=true crc32c=%08x%n",
                args[0],
                actual.vertexCount(),
                actual.indicesOrNull().length,
                actual.submeshes().size(),
                CacheOutputCrc.crc(actual));
    }

    static void floats(float[] a, float[] b) {
        if (a == null || b == null) {
            require(a == b, "morph presence");
            return;
        }
        require(a.length == b.length, "morph length");
        for (int i = 0; i < a.length; i++)
            require(Float.floatToRawIntBits(a[i]) == Float.floatToRawIntBits(b[i]), "morph delta");
    }

    static void require(boolean condition, String field) {
        if (!condition) throw new AssertionError("MeshData mismatch in " + field);
    }
}
