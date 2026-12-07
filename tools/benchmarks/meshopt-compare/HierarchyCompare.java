import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ForkJoinPool;
import java.util.zip.CRC32C;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.cluster.ClusterHierarchy;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;

/** Collect hierarchy topology, bounds, refinement CRCs and complete drawable cuts. */
public class HierarchyCompare {
    static volatile int warmClusters;
    static class Level {
        long clusters, triangles, terminal, links, violations;
    }
    static void word(CRC32C crc, int x) {
        for (int shift = 0; shift < 32; shift += 8) crc.update(x >>> shift);
    }
    static void bounds(CRC32C crc, ClusterHierarchy.Bounds b) {
        word(crc, Float.floatToRawIntBits(b.x()));
        word(crc, Float.floatToRawIntBits(b.y()));
        word(crc, Float.floatToRawIntBits(b.z()));
        word(crc, Float.floatToRawIntBits(b.radius()));
        word(crc, Float.floatToRawIntBits(b.error()));
    }
    static MeshData load(Path path) throws Exception {
        var mesh = MeshLoaders.defaults().load(path);
        if (path.getFileName().toString().equals("RevitHouse.obj"))
            mesh = MeshPipeline.runOwned(mesh, Ops.weld(1e-6f));
        return mesh;
    }
    public static void main(String[] args) throws Exception {
        int threads = args[0].equals("auto") ? Runtime.getRuntime().availableProcessors() : Integer.parseInt(args[0]);
        boolean time = args[1].equals("time");
        try (var pool = new ForkJoinPool(threads)) {
            for (int i = 2; i < args.length; i++) {
                Path path = Path.of(args[i]);
                var mesh = load(path);
                if (time) warmClusters = ClusterHierarchy.build(mesh, threads == 1 ? Runnable::run : pool).clusters().size();
                long start = time ? System.nanoTime() : 0;
                var h = ClusterHierarchy.build(mesh, threads == 1 ? Runnable::run : pool);
                double ms = time ? (System.nanoTime()-start)/1e6 : Double.NaN;
                var levels = new ArrayList<Level>();
                var crc = new CRC32C();
                word(crc,h.groups().size());
                for (var g : h.groups()) {
                    while (levels.size() <= g.level()) levels.add(new Level());
                    var l = levels.get(g.level());
                    word(crc,g.level()); word(crc,g.draw()); word(crc,g.firstCluster()); word(crc,g.clusterCount());
                    bounds(crc,g.parent());
                    for (int j = 0; j < g.clusterCount(); j++) {
                        var c = h.clusters().get(g.firstCluster()+j);
                        if (!c.parent().equals(g.parent()) || c.level()!=g.level() || h.groups().get(c.group())!=g)
                            throw new AssertionError("Group membership at " + (g.firstCluster()+j));
                        var indices = c.indices();
                        int tris = indices.remaining()/3;
                        l.clusters++; l.triangles += tris;
                        if (g.terminal()) l.terminal += tris;
                        word(crc,c.level()); word(crc,c.group()); word(crc,c.refinedGroup()); word(crc,c.vertexCount());
                        bounds(crc,c.bounds()); bounds(crc,c.parent()); word(crc,indices.remaining());
                        while (indices.hasRemaining()) word(crc,indices.get());
                        if (c.refinedGroup() < 0) {
                            if (c.level()!=0 || c.bounds().error()!=0) throw new AssertionError("Invalid leaf");
                        } else {
                            var finer = h.groups().get(c.refinedGroup());
                            if (finer.level()+1!=g.level() || finer.terminal() || !finer.parent().equals(c.bounds()))
                                throw new AssertionError("Invalid refinement");
                            for (int k = 0; k < finer.clusterCount(); k++) {
                                var child = h.clusters().get(finer.firstCluster()+k);
                                l.links++;
                                if (child.bounds().error() > c.bounds().error()) l.violations++;
                            }
                        }
                    }
                }
                long tris=0, links=0, violations=0, carried=0, previous=0;
                double reductions=0;
                for (var l : levels) {
                    long cut = l.triangles+carried;
                    if (previous!=0) reductions += 100.0*(previous-cut)/previous;
                    tris+=l.triangles; links+=l.links; violations+=l.violations;
                    carried+=l.terminal; previous=cut;
                }
                System.out.printf(Locale.ROOT,"%s\t%d\t%d\t%d\t%.6f\t%d\t%d\tcrc32c=%08x\t%.3f%n",
                    path.getFileName(),levels.size(),h.clusters().size(),tris,
                    levels.size()<=1?Double.NaN:reductions/(levels.size()-1),links,violations,crc.getValue(),ms);
            }
        }
    }
}
