package org.dynamisengine.meshforge.bench;

import java.nio.ByteBuffer;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;

class GridTangentGoldenTest {
    @Test
    void preservesEveryBitOfTheRichBenchmarkGrid() {
        var mesh = MeshPipeline.runOwned(BenchmarkFixtures.createRichGrid(256, 256), Ops.tangents());
        var crc = new CRC32C();
        var indices = mesh.indicesOrNull();
        var words = ByteBuffer.allocate(indices.length * Integer.BYTES);
        words.asIntBuffer().put(indices);
        crc.update(words);
        for (var entry : mesh.schema().entries()) {
            var view = mesh.attribute(entry.getKey());
            words = ByteBuffer.allocate(mesh.vertexCount() * view.format().components() * Integer.BYTES);
            if (view.rawFloatArrayOrNull() != null) words.asFloatBuffer().put(view.rawFloatArrayOrNull());
            else words.asIntBuffer().put(view.rawIntArrayOrNull());
            crc.update(words);
        }
        assertEquals(369975342L, crc.getValue()); // B = cross(N, T.xyz) * T.w points toward decreasing V.
    }
}
