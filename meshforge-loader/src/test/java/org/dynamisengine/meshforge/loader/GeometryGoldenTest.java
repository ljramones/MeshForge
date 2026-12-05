package org.dynamisengine.meshforge.loader;

import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Big-endian 32-bit words, in index and schema order. Scene tangents use the bake 10 scale-relative UV test and double accumulation. Crease normals retain the 223db1e goldens. */
class GeometryGoldenTest {
    @ParameterizedTest
    @CsvSource({"sponza,4222306612", "holodeck,3229484851"})
    void sceneTangentOutput(String name, long expected) throws Exception {
        var input = MeshLoaders.defaults().load(Path.of("../fixtures", name, name + ".obj"));
        var mesh = MeshPipeline.run(input, Ops.tangents());
        var crc = new CRC32C();
        indices(crc, mesh.indicesOrNull());
        for (var entry : mesh.schema().entries()) attribute(crc, mesh.attribute(entry.getKey()));
        assertEquals(expected, crc.getValue(), name);
    }

    @ParameterizedTest
    @CsvSource({"xyzrgb_dragon,2699268570", "RevitHouse,2891612692"})
    void creaseNormalOutput(String name, long expected) throws Exception {
        var mesh = MeshLoaders.defaults().load(Path.of("../fixtures/baseline", name + ".obj"));
        if (name.equals("RevitHouse")) mesh = MeshPipeline.run(mesh, Ops.weld(1e-6f));
        mesh = MeshPipeline.run(mesh, Ops.normals(60));
        var crc = new CRC32C();
        crc.update(ByteBuffer.allocate(4).putInt(mesh.vertexCount()).flip());
        indices(crc, mesh.indicesOrNull());
        attribute(crc, mesh.attribute(AttributeSemantic.NORMAL, 0));
        assertEquals(expected, crc.getValue(), name);
    }

    private static void indices(CRC32C crc, int[] indices) {
        var bytes = ByteBuffer.allocate(indices.length * Integer.BYTES);
        bytes.asIntBuffer().put(indices);
        crc.update(bytes);
    }

    private static void attribute(CRC32C crc, VertexAttributeView view) {
        int width = view.format().components();
        var bytes = ByteBuffer.allocate(view.vertexCount() * width * Integer.BYTES);
        if (view.rawFloatArrayOrNull() != null) bytes.asFloatBuffer().put(view.rawFloatArrayOrNull());
        else {
            var words = bytes.asIntBuffer();
            for (int v = 0; v < view.vertexCount(); v++)
                for (int k = 0; k < width; k++) words.put(view.getInt(v, k));
        }
        crc.update(bytes);
    }
}
