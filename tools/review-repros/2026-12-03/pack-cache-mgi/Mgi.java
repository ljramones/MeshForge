import org.dynamisengine.meshforge.api.*;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.mgi.*;
import java.nio.*;
import java.util.*;

public class Mgi {
    static MgiChunkEntry chunk(MgiFile f, MgiChunkType t) {
        return f.chunks().stream().filter(c -> c.type() == t.id()).findFirst().orElseThrow();
    }
    static void attempt(String label, byte[] bytes) {
        try {
            new MgiMeshDataCodec().readForRuntime(bytes);
            System.out.println(label + " -> accepted");
        } catch (Throwable t) {
            System.out.println(label + " -> " + t.getClass().getSimpleName() + ": " + t.getMessage());
        }
    }

    public static void main(String[] a) throws Exception {
        MeshData cube = Meshes.cube(1f);
        cube = Pipelines.realtime(cube);
        byte[] good = new MgiMeshDataCodec().write(cube);
        MgiFile f = new MgiReader().read(good);
        System.out.println("valid cube MGI: " + good.length + " bytes, chunks=" + f.chunks().size());

        // 1. header chunkCount huge -> allocation before any validation
        byte[] h = good.clone();
        ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN).putInt(16, 0x7FFFFFFF);
        attempt("1. header chunkCount=0x7FFFFFFF", h);
        byte[] h2 = good.clone();
        ByteBuffer.wrap(h2).order(ByteOrder.LITTLE_ENDIAN).putInt(16, 50_000_000);
        attempt("1b. header chunkCount=50,000,000 (file is " + good.length + " bytes)", h2);

        // 2. mesh-table vertexCount chosen so vertexCount*3*4 wraps negative -> 2 GiB float[] before failing
        byte[] v = good.clone();
        ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN).putInt((int) chunk(f, MgiChunkType.MESH_TABLE).offsetBytes(), 178_956_971);
        attempt("2. meshTable.vertexCount=178,956,971", v);

        // 3. attribute schema count overflow: count*16 wraps to 0 -> passes length check
        // build schema chunk = [count] only by shrinking? Instead set count so count*16 == real remaining (mod 2^32)
        MgiChunkEntry schema = chunk(f, MgiChunkType.ATTRIBUTE_SCHEMA);
        ByteBuffer sb = ByteBuffer.wrap(good).order(ByteOrder.LITTLE_ENDIAN);
        int realCount = sb.getInt((int) schema.offsetBytes());
        byte[] s = good.clone();
        ByteBuffer.wrap(s).order(ByteOrder.LITTLE_ENDIAN).putInt((int) schema.offsetBytes(), realCount + 0x10000000);
        attempt("3. attributeSchema.count=" + realCount + "+0x10000000", s);

        // 4. submeshCount*4 wrap
        byte[] sm = good.clone();
        int mt = (int) chunk(f, MgiChunkType.MESH_TABLE).offsetBytes();
        int realSub = ByteBuffer.wrap(good).order(ByteOrder.LITTLE_ENDIAN).getInt(mt + 8);
        ByteBuffer.wrap(sm).order(ByteOrder.LITTLE_ENDIAN).putInt(mt + 8, realSub + 0x40000000);
        attempt("4. meshTable.submeshCount=" + realSub + "+0x40000000", sm);

        // 5. trusted flags are self-asserted: flip a position to NaN and shrink bounds; still trusted
        byte[] t = good.clone();
        MgiChunkEntry vs = chunk(f, MgiChunkType.VERTEX_STREAMS);
        ByteBuffer tb = ByteBuffer.wrap(t).order(ByteOrder.LITTLE_ENDIAN);
        tb.putFloat((int) vs.offsetBytes(), Float.NaN);
        MgiChunkEntry bc = chunk(f, MgiChunkType.BOUNDS);
        for (int i = 0; i < 6; i++) tb.putFloat((int) bc.offsetBytes() + 4 * i, 0f);
        var dec = new MgiMeshDataCodec().readForRuntime(t);
        System.out.println("5. NaN position + zero bounds: trustedCanonical=" + dec.trustedCanonical() + " degenerateFree=" + dec.degenerateFree()
            + " hasPrebakedBounds=" + dec.hasPrebakedBounds());
        MeshData fast = Pipelines.realtimeFast(dec.meshData(), true, dec.trustedCanonical(), dec.degenerateFree(), dec.hasPrebakedBounds());
        System.out.println("   trusted fast path output: pos0.x=" + fast.attribute(AttributeSemantic.POSITION, 0).getFloat(0, 0)
            + " bounds=" + fast.boundsOrNull().aabb());

        // 6. meshlet triangleOffset bounds check inconsistent with loop (offset used as int index in check, triangle index in loop)
        int[] remap = {0, 1, 2, 3};
        int[] tris = new int[12]; // 4 triangles
        for (int i = 0; i < 12; i++) tris[i] = i % 4;
        try {
            new MgiMeshletData(List.of(new MgiMeshletDescriptor(0, 0, 0, 4, 3, 2, 0, 0)), remap, tris,
                List.of(new MgiMeshletBounds(0, 0, 0, 1, 1, 1)));
            System.out.println("6. accepted");
        } catch (Throwable e) {
            System.out.println("6. descriptor triangleOffset=3,count=2 over 4 triangles -> " + e);
        }

        // 7. silent attribute loss + material slot collisions in MeshData -> MGI
        MeshData rich = new MeshData(Topology.TRIANGLES, VertexSchema.standardSkinned(), 3, new int[]{0, 1, 2, 0, 1, 2, 0, 2, 1},
            List.of(new Submesh(0, 3, Integer.valueOf(1)), new Submesh(3, 3, "stone"), new Submesh(6, 3, null)));
        rich.addAttribute(AttributeSemantic.COLOR, 0, VertexFormat.F32x4);
        rich.attribute(AttributeSemantic.POSITION, 0).set3f(1, 1, 0, 0);
        rich.attribute(AttributeSemantic.POSITION, 0).set3f(2, 0, 1, 0);
        MeshData back = new MgiMeshDataCodec().read(new MgiMeshDataCodec().write(rich));
        System.out.println("7. in attrs=" + rich.attributeFormats().keySet() + "\n   out attrs=" + back.attributeFormats().keySet());
        List<Object> mats = new ArrayList<>();
        for (Submesh x : back.submeshes()) mats.add(x.materialId());
        System.out.println("   materials in=[1, \"stone\", null] out=" + mats);
    }
}
