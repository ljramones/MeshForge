import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;
import org.dynamisengine.meshforge.pack.packer.*;
import org.dynamisengine.meshforge.pack.spec.PackSpec;
import org.dynamisengine.meshforge.runtime.*;
import org.dynamisengine.meshforge.runtime.cache.*;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.*;

public class Pack {
    static MeshData mesh(VertexSchema schema, int n, long seed) {
        int[] idx = new int[(n / 3) * 3];
        for (int i = 0; i < idx.length; i++) idx[i] = i;
        MeshData m = new MeshData(Topology.TRIANGLES, schema, n, idx, List.of());
        Random r = new Random(seed);
        for (int i = 0; i < n; i++) {
            m.attribute(AttributeSemantic.POSITION, 0).set3f(i, r.nextFloat(), r.nextFloat(), r.nextFloat());
            if (m.has(AttributeSemantic.NORMAL, 0)) {
                double x = r.nextGaussian(), y = r.nextGaussian(), z = r.nextGaussian(), l = Math.sqrt(x*x+y*y+z*z);
                m.attribute(AttributeSemantic.NORMAL, 0).set3f(i, (float)(x/l), (float)(y/l), (float)(z/l));
            }
            if (m.has(AttributeSemantic.TANGENT, 0)) m.attribute(AttributeSemantic.TANGENT, 0).set4f(i, 1, 0, 0, -1);
            if (m.has(AttributeSemantic.UV, 0)) m.attribute(AttributeSemantic.UV, 0).set2f(i, r.nextFloat(), r.nextFloat());
            if (m.has(AttributeSemantic.COLOR, 0)) m.attribute(AttributeSemantic.COLOR, 0).set4f(i, 1, 1, 1, 1);
        }
        return m;
    }
    static byte[] bytes(ByteBuffer b) { ByteBuffer d = b.duplicate(); d.position(0); byte[] o = new byte[d.remaining()]; d.get(o); return o; }
    static int diff(byte[] a, byte[] b) { int c = 0; for (int i = 0; i < Math.min(a.length, b.length); i++) if (a[i] != b[i]) c++; return c + Math.abs(a.length - b.length); }

    public static void main(String[] args) throws Exception {
        VertexSchema posNormal = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3).build();
        VertexSchema posNormalUv = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3).add(AttributeSemantic.UV, 0, VertexFormat.F32x2).build();
        VertexSchema rich = VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3)
            .add(AttributeSemantic.NORMAL, 0, VertexFormat.F32x3).add(AttributeSemantic.TANGENT, 0, VertexFormat.F32x4)
            .add(AttributeSemantic.UV, 0, VertexFormat.F32x2).add(AttributeSemantic.COLOR, 0, VertexFormat.F32x4).build();

        // A. MeshPacker (SIMD hot path) vs RuntimeMeshPacker (scalar fused) on identical pos+normal mesh, octa normals
        MeshData pn = mesh(posNormal, 300_000, 1);
        PackSpec octa = PackSpec.realtimeWithOctaNormals();
        byte[] offline = bytes(MeshPacker.pack(pn, octa).vertexBuffer());
        RuntimePackWorkspace ws = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(pn, octa, ws);
        byte[] runtime = bytes(ws.vertexBuffer());
        System.out.println("A. octa pos+normal (normalized input): MeshPacker vs RuntimeMeshPacker differing bytes = " + diff(offline, runtime) + " of " + offline.length);

        // B. workspace reuse leaks stale bytes into stride padding
        RuntimePackWorkspace reuse = new RuntimePackWorkspace();
        MeshData big = mesh(rich, 3000, 2);          // realtime: 12+4+4+4+4 = 28 -> stride 32, writes bytes 24..27 (color)
        RuntimeMeshPacker.packInto(big, PackSpec.realtime(), reuse);
        MeshData small = mesh(posNormalUv, 3000, 3); // realtime: 12+4+4 = 20 -> stride 32, bytes 20..31 are padding
        RuntimeMeshPacker.packInto(small, PackSpec.realtime(), reuse);
        RuntimePackWorkspace fresh = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(small, PackSpec.realtime(), fresh);
        byte[] fromReuse = bytes(reuse.vertexBuffer()), fromFresh = bytes(fresh.vertexBuffer()), fromOffline = bytes(MeshPacker.pack(small, PackSpec.realtime()).vertexBuffer());
        System.out.println("B. same mesh, reused vs fresh workspace: differing bytes = " + diff(fromReuse, fromFresh)
            + " ; fresh vs MeshPacker = " + diff(fromFresh, fromOffline)
            + " ; padding bytes of vertex0 (reused) = " + Arrays.toString(Arrays.copyOfRange(fromReuse, 20, 32)));
        RuntimeGeometryPayload p1 = MeshForgeGpuBridge.payloadFromRuntimeWorkspace(
            RuntimeMeshPacker.buildRuntimePlan(small, PackSpec.realtime()).layout(), reuse);
        Path cdir = Files.createTempDirectory(Path.of(args[0]), "cache");
        RuntimeGeometryCacheIO.write(cdir.resolve("a.mfgc"), p1);
        RuntimeGeometryCacheIO.write(cdir.resolve("b.mfgc"), MeshForgeGpuBridge.payloadFromRuntimeWorkspace(
            RuntimeMeshPacker.buildRuntimePlan(small, PackSpec.realtime()).layout(), fresh));
        System.out.println("   cache files for identical mesh+spec identical? " + Arrays.equals(Files.readAllBytes(cdir.resolve("a.mfgc")), Files.readAllBytes(cdir.resolve("b.mfgc"))));

        // C. strides
        System.out.println("C. realtime stride pos+n+uv=" + MeshPacker.pack(small, PackSpec.realtime()).layout().strideBytes()
            + " (20 B used), pos+n+t+uv+color=" + MeshPacker.pack(big, PackSpec.realtime()).layout().strideBytes() + " (28 B used)");

        // D. index 0xFFFF in UINT16
        MeshData m65536 = new MeshData(Topology.TRIANGLES, VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build(),
            65536, new int[]{0, 1, 65535}, List.of());
        PackedMesh pk = MeshPacker.pack(m65536, PackSpec.realtime());
        System.out.println("D. max index 65535 -> " + pk.indexBuffer().type() + ", stored value=" + pk.indexBuffer().buffer().getInt(8));
        m65536.setIndices(new int[]{0, 1, 65534});
        var smallIndices = MeshPacker.pack(m65536, PackSpec.realtime());
        GpuGeometryUploadPlan plan = MeshForgeGpuBridge.buildUploadPlan(MeshForgeGpuBridge.payloadFromPackedMesh(smallIndices));
        System.out.println("   upload size for 3 " + smallIndices.indexBuffer().type() + " indices = " + plan.indexBinding().byteSize());

        // E. empty index array: MeshPacker vs RuntimeMeshPacker disagree on indexed-ness
        MeshData noIdx = new MeshData(Topology.TRIANGLES, VertexSchema.builder().add(AttributeSemantic.POSITION, 0, VertexFormat.F32x3).build(), 3, new int[0], List.of());
        PackedMesh e1 = MeshPacker.pack(noIdx, PackSpec.realtime());
        RuntimePackWorkspace e2 = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(noIdx, PackSpec.realtime(), e2);
        System.out.println("E. empty index array: MeshPacker indexType=" + (e1.indexBuffer() == null ? null : e1.indexBuffer().type())
            + " ; RuntimeMeshPacker indexType=" + e2.indexTypeOrNull());

        // F. huge-magnitude normals through MeshPacker SIMD hot path
        MeshData hn = mesh(posNormal, 8, 4);
        for (int i = 0; i < 8; i++) hn.attribute(AttributeSemantic.NORMAL, 0).set3f(i, 0f, 3e19f, 0f);
        int packed0 = MeshPacker.pack(hn, octa).vertexBuffer().getInt(12);
        RuntimePackWorkspace hw = new RuntimePackWorkspace();
        RuntimeMeshPacker.packInto(hn, octa, hw);
        System.out.printf("F. normal (0,3e19,0): MeshPacker octa=0x%08x RuntimeMeshPacker octa=0x%08x%n", packed0, hw.vertexBuffer().getInt(12));

        // G. meshlet spec accepted by loader constructor but fails on load
        Path src = cdir.resolve("tri.obj");
        Files.writeString(src, "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n");
        try {
            new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), PackSpec.realtimeWithMeshlets()).load(src);
            System.out.println("G. meshlet spec load OK");
        } catch (Throwable t) {
            System.out.println("G. RuntimeGeometryLoader(realtimeWithMeshlets).load -> " + t);
        }
    }
}
