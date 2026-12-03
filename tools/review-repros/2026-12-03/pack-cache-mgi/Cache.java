import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.runtime.cache.*;
import java.io.*;
import java.nio.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;

public class Cache {
    static final String CUBE_OBJ = "v 0 0 0\nv 1 0 0\nv 1 1 0\nv 0 1 0\nv 0 0 1\nv 1 0 1\nv 1 1 1\nv 0 1 1\n"
        + "f 1 2 3\nf 1 3 4\nf 5 6 7\nf 5 7 8\nf 1 2 6\nf 1 6 5\nf 2 3 7\nf 2 7 6\nf 3 4 8\nf 3 8 7\nf 4 1 5\nf 4 5 8\n";
    static final String TRI_OFF = "OFF\n3 1 0\n0 0 0\n1 0 0\n0 1 0\n3 0 1 2\n";
    static final String TRI_OBJ = "v 0 0 0\nv 1 0 0\nv 0 1 0\nf 1 2 3\n";

    public static void main(String[] a) throws Exception {
        Path root = Files.createTempDirectory(Path.of(a[0]), "cache");
        RuntimeGeometryLoader loader = new RuntimeGeometryLoader(MeshLoaders.defaultsFast(), Packers.realtime());

        // 1. Sidecar collision: lucy.obj and lucy.off share lucy.mfgc
        Path obj = root.resolve("lucy.obj"), off = root.resolve("lucy.off");
        Files.writeString(off, TRI_OFF);
        Files.setLastModifiedTime(off, FileTime.fromMillis(System.currentTimeMillis() - 60_000));
        Files.writeString(obj, CUBE_OBJ);
        var r1 = loader.load(obj);
        var r2 = loader.load(off);
        System.out.println("1. load(lucy.obj): source=" + r1.source() + " verts=" + r1.payload().vertexCount()
            + " | load(lucy.off, a 3-vertex triangle): source=" + r2.source() + " verts=" + r2.payload().vertexCount());

        // 2. Stale cache when source is replaced by a file with an older mtime (cp -p, unzip, rsync -t, mod archives)
        Path m = root.resolve("rock.obj");
        Files.writeString(m, CUBE_OBJ);
        var s1 = loader.load(m);
        Files.writeString(m, TRI_OBJ);
        Files.setLastModifiedTime(m, FileTime.fromMillis(System.currentTimeMillis() - 3_600_000));
        var s2 = loader.load(m);
        System.out.println("2. rock.obj cube -> replaced by triangle w/ older mtime: first verts=" + s1.payload().vertexCount()
            + ", second source=" + s2.source() + " verts=" + s2.payload().vertexCount() + " (expected 3)");

        // 3. Corrupt cache -> unchecked exception escapes load(); cache never self-heals
        Path c = root.resolve("crate.obj");
        Files.writeString(c, CUBE_OBJ);
        loader.load(c);
        Path cache = RuntimeGeometryCachePolicy.sidecarPathFor(c);
        byte[] good = Files.readAllBytes(cache);
        // header: magic4 ver4 endian1 flags4 layoutHash8 hasSpec1 spec8 = 30; vcount4 icount4 itype4 stride4 = 46; entryCount4 -> first semantic at 50
        byte[] bad = good.clone();
        ByteBuffer.wrap(bad).putInt(50, 99);
        Files.write(cache, bad);
        Files.setLastModifiedTime(cache, FileTime.fromMillis(System.currentTimeMillis() + 10_000));
        for (int i = 0; i < 2; i++) {
            try { loader.load(c); System.out.println("3. load ok"); }
            catch (Throwable t) { System.out.println("3. corrupt semantic ordinal, load attempt " + (i + 1) + " -> " + t); }
        }
        // 3b. huge submeshCount -> OOM
        ByteBuffer g = ByteBuffer.wrap(good.clone());
        int entryCount = g.getInt(46);
        int p = 50 + entryCount * 16;
        int vbc = g.getInt(p); p += 4 + vbc;
        int ibc = g.getInt(p); p += 4 + ibc;
        g.putInt(p, 0x7FFFFFF0);
        Files.write(cache, g.array());
        Files.setLastModifiedTime(cache, FileTime.fromMillis(System.currentTimeMillis() + 10_000));
        try { loader.load(c); System.out.println("3b. load ok"); }
        catch (Throwable t) { System.out.println("3b. submeshCount=0x7FFFFFF0 -> " + t); }
        // 3c. semantic lie: vertexCount 1000x larger than payload is accepted
        ByteBuffer h = ByteBuffer.wrap(good.clone());
        h.putInt(30, h.getInt(30) * 1000);
        Files.write(cache, h.array());
        Files.setLastModifiedTime(cache, FileTime.fromMillis(System.currentTimeMillis() + 10_000));
        var lie = loader.load(c);
        System.out.println("3c. vertexCount x1000 accepted: source=" + lie.source() + " vertexCount=" + lie.payload().vertexCount()
            + " vertexBytes=" + lie.payload().vertexBytes().remaining() + " stride=" + lie.payload().layout().strideBytes());
        // 3d. index payload flipped to an out-of-range vertex index accepted
        ByteBuffer k = ByteBuffer.wrap(good.clone());
        int q = 50 + entryCount * 16; int vb = k.getInt(q); q += 4 + vb + 4;
        k.order(ByteOrder.LITTLE_ENDIAN).putShort(q, (short) 0x7777);
        Files.write(cache, k.array());
        Files.setLastModifiedTime(cache, FileTime.fromMillis(System.currentTimeMillis() + 10_000));
        var oob = loader.load(c);
        System.out.println("3d. index 0x7777 (vertexCount=" + oob.payload().vertexCount() + ") accepted: source=" + oob.source()
            + " firstIndex=" + (oob.payload().indexBytes().order(ByteOrder.LITTLE_ENDIAN).getShort(0) & 0xFFFF));

        // 4. Read-only asset directory: source loads fine but load() fails because the sidecar write fails
        Path ro = Files.createDirectory(root.resolve("ro"));
        Path rsrc = ro.resolve("barrel.obj");
        Files.writeString(rsrc, CUBE_OBJ);
        Files.setPosixFilePermissions(ro, PosixFilePermissions.fromString("r-xr-xr-x"));
        try { loader.load(rsrc); System.out.println("4. read-only dir load ok"); }
        catch (Throwable t) { System.out.println("4. read-only asset dir -> " + t); }
        finally { Files.setPosixFilePermissions(ro, PosixFilePermissions.fromString("rwxr-xr-x")); }
    }
}
