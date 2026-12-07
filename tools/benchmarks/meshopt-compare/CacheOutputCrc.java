import java.nio.file.Path;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.pack.buffer.MeshletBuffers;
import org.dynamisengine.meshforge.pack.buffer.MeshletBufferView;

/** Output fingerprint in index order followed by every attribute in the published schema order. */
public class CacheOutputCrc {
    static long crc(MeshData output) {
        CRC32C crc = new CRC32C();
        if (output.indicesOrNull() != null)
            for (int value : output.indicesOrNull()) emit(crc,value,4);
        for (var entry : output.schema().entries()) {
            var attr = output.attribute(entry.getKey());
            var format = attr.format();
            for (int v=0; v<output.vertexCount(); ++v)
                for (int c=0; c<format.components(); ++c) {
                    switch (format.kind()) {
                        case FLOAT -> emit(crc,Float.floatToRawIntBits(attr.getFloat(v,c)),4);
                        case INT -> emit(crc,attr.getInt(v,c),4);
                        case SHORT -> emit(crc,attr.getInt(v,c),2);
                        case BYTE -> emit(crc,attr.getInt(v,c),1);
                    }
                }
        }
        return crc.getValue();
    }

    private static void emit(CRC32C crc,int value,int bytes) {
        for (int i=0; i<bytes; ++i) crc.update(value>>>(8*i));
    }

    public static void main(String[] args) throws Exception {
        for (String file : args) {
            MeshData source = MeshLoaders.defaults().load(Path.of(file));
            MeshData result = MeshPipeline.runOwned(source,Ops.optimizeVertexCache());
            System.out.printf("%s crc32c=%08x%n",file,crc(result));
            if (Boolean.getBoolean("cache.verifyMeshlets")) {
                MeshData clustered = MeshPipeline.runOwned(result, Ops.clusterizeMeshlets(64, 124));
                var view = MeshletBufferView.of(clustered.meshletPartitionOrNull().meshlets());
                var fingerprint = new CRC32C();
                fingerprint.update(MeshletBuffers.packDescriptors(view, 1));
                fingerprint.update(MeshletBuffers.packVertices(view));
                fingerprint.update(MeshletBuffers.packTriangles(view));
                System.out.printf("clustered geometry crc32c=%08x%n", crc(clustered));
                System.out.printf("meshlet streams crc32c=%08x%n", fingerprint.getValue());
            }
        }
    }
}
