import org.dynamisengine.meshforge.core.attr.AttributeSemantic;
import org.dynamisengine.meshforge.loader.MeshLoaders;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Export positions and indices from the MeshForge acceptance corpus for the codec oracle. */
class ExportStreams {
    public static void main(String[] args) throws Exception {
        Path out = Path.of(args[0]);
        Files.createDirectories(out);
        for (int i = 1; i < args.length; i++) {
            var path = Path.of(args[i]);
            var mesh = MeshLoaders.defaults().load(path);
            var positions = mesh.attribute(AttributeSemantic.POSITION, 0);
            var data =
                    ByteBuffer.allocate(Math.multiplyExact(mesh.vertexCount(), 12))
                            .order(ByteOrder.LITTLE_ENDIAN);
            for (int v = 0; v < mesh.vertexCount(); v++)
                for (int j = 0; j < 3; j++)
                    data.putInt(Float.floatToRawIntBits(positions.getFloat(v, j)));
            String stem = path.getFileName().toString().replaceAll("[^A-Za-z0-9_-]", "_");
            write(out, stem + "-positions", "ATTRIBUTES", mesh.vertexCount(), 12, data);
            int[] indices = mesh.indicesOrNull();
            if (indices != null) {
                data =
                        ByteBuffer.allocate(Math.multiplyExact(indices.length, 4))
                                .order(ByteOrder.LITTLE_ENDIAN);
                data.asIntBuffer().put(indices);
                write(out, stem + "-triangles", "TRIANGLES", indices.length, 4, data);
                write(out, stem + "-sequence", "INDICES", indices.length, 4, data);
            }
        }
    }

    private static void write(
            Path out, String name, String mode, int count, int stride, ByteBuffer data)
            throws Exception {
        Files.write(out.resolve(name + ".raw"), data.array());
        Files.writeString(
                out.resolve("manifest.txt"),
                mode + " " + count + " " + stride + " " + name + "\n",
                StandardOpenOption.CREATE,
                StandardOpenOption.APPEND);
    }
}
