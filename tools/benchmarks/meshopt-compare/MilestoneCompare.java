import java.nio.*;
import java.nio.file.Path;
import java.util.*;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.meshoptimizer.*;
import static org.lwjgl.util.meshoptimizer.MeshOptimizer.*;

/** Reference columns for the Milestone A acceptance corpus. Timings exclude loading and scoring. */
public class MilestoneCompare {
    static final int V = 64, T = 124, MIN_T = 32;
    record Groups(int[] indices, List<Submesh> ranges) {}
    record Reduction(Groups groups, double error, double milliseconds) {}

    public static void main(String[] args) throws Exception {
        String mode = args[0];
        for (int i=1; i<args.length; ++i) {
            Path path = Path.of(args[i]);
            MeshData mesh = MeshLoaders.defaults().load(path);
            if (path.getFileName().toString().equals("RevitHouse.obj"))
                mesh = MeshPipeline.runOwned(mesh, Ops.weld(1e-6f));
            int[] indices = mesh.indicesOrNull();
            if (indices == null) throw new IllegalArgumentException("indexed corpus geometry expected: " + path);
            List<Submesh> groups = mesh.submeshes().isEmpty()
                ? List.of(new Submesh(0,indices.length,null)) : mesh.submeshes();
            var surface = new SurfaceMetrics.Surface(Compare.positions(mesh), indices,
                attribute(mesh,AttributeSemantic.NORMAL,3), attribute(mesh,AttributeSemantic.UV,2));
            System.out.printf(Locale.ROOT,"%s %s vertices=%d triangles=%d material_ranges=%d%n",
                mode,path.getFileName(),mesh.vertexCount(),indices.length/3,groups.size());
            System.out.println("MeshForge | meshoptimizer");
            try (var reference = new Reference(surface)) {
                var input = new Groups(indices,groups);
                switch (mode) {
                    case "simplify", "sloppy" -> {
                        for (double ratio : new double[]{0.5,0.1,0.01}) {
                            reference.score(reference.reduce(input,ratio,mode),mode,ratio,0);
                            if (mode.equals("simplify") && reference.width > 0)
                                reference.score(reference.reduce(input,ratio,"attributes"),"attributes",ratio,0);
                        }
                    }
                    case "lod" -> {
                        double accumulated = 0;
                        Groups previous = input;
                        for (int level=1; level<=4; ++level) {
                            var current = reference.reduce(previous,0.5, reference.width > 0 ? "attributes" : "simplify");
                            reference.score(current,"lod"+level,Math.scalb(1.0,-level),accumulated);
                            accumulated += current.error;
                            previous = current.groups;
                        }
                    }
                    case "overdraw" -> reference.overdraw(input);
                    case "meshlet-order", "spatial" -> reference.meshlets(input, mode.equals("spatial"));
                    default -> throw new IllegalArgumentException("unknown mode " + mode);
                }
            }
        }
    }

    private static float[] attribute(MeshData m, AttributeSemantic semantic, int width) {
        var a = m.attributeOrNull(new AttributeKey(semantic,0));
        if (a == null) return null;
        float[] data = new float[m.vertexCount()*width];
        for (int i=0; i<m.vertexCount(); ++i)
            for (int j=0; j<width; ++j) data[i*width+j]=a.getFloat(i,j);
        return data;
    }

    static final class Reference implements AutoCloseable {
        final SurfaceMetrics.Surface source;
        final FloatBuffer pos, attributes, weights;
        final int vc, width;
        Reference(SurfaceMetrics.Surface surface) {
            source = surface;
            vc = source.positions().length/3;
            pos = Compare.fb(source.positions());
            width = (source.normals()==null ? 0 : 3) + (source.uv()==null ? 0 : 2);
            attributes = MemoryUtil.memAllocFloat(vc*width);
            weights = MemoryUtil.memAllocFloat(width);
            for (int v=0; v<vc; ++v) {
                if (source.normals()!=null) attributes.put(source.normals(),3*v,3);
                if (source.uv()!=null) attributes.put(source.uv(),2*v,2);
            }
            attributes.flip();
            for (int i=0; i<width; ++i) weights.put(1f);
            weights.flip();
        }

        Reduction reduce(Groups input, double ratio, String method) throws Exception {
            var src = Compare.ib(input.indices);
            var dst = MemoryUtil.memAllocInt(input.indices.length);
            var error = MemoryUtil.memAllocFloat(1);
            int[] counts = new int[input.ranges.size()];
            float[] errors = new float[counts.length];
            try {
                double ms = Compare.medianMs(() -> {
                    for (int i=0; i<counts.length; ++i) {
                        var group = input.ranges.get(i);
                        if (group.indexCount()==0) continue;
                        var from = src.slice(group.firstIndex(),group.indexCount());
                        var to = dst.slice(group.firstIndex(),group.indexCount());
                        int target = 3*Math.max(1,(int)Math.round(ratio*(from.remaining()/3)));
                        counts[i] = (int)switch (method) {
                            case "sloppy" -> meshopt_simplifySloppy(to,from,pos,vc,12,null,target,Float.MAX_VALUE,error);
                            case "attributes" -> meshopt_simplifyWithAttributes(to,from,pos,vc,12,attributes,
                                width*4,weights,null,target,Float.MAX_VALUE,meshopt_SimplifySparse,error);
                            default -> meshopt_simplify(to,from,pos,vc,12,target,Float.MAX_VALUE,meshopt_SimplifySparse,error);
                        };
                        errors[i] = error.get(0);
                    }
                });
                int[] indices = new int[Arrays.stream(counts).sum()];
                var ranges = new ArrayList<Submesh>();
                int offset=0;
                double maxError=0;
                for (int i=0; i<counts.length; ++i) {
                    var g=input.ranges.get(i);
                    dst.get(g.firstIndex(),indices,offset,counts[i]);
                    ranges.add(new Submesh(offset,counts[i],g.materialId()));
                    offset+=counts[i];
                    maxError=Math.max(maxError,errors[i]);
                }
                return new Reduction(new Groups(indices,ranges),maxError,ms);
            } finally { MemoryUtil.memFree(error); MemoryUtil.memFree(dst); MemoryUtil.memFree(src); }
        }

        void score(Reduction r, String method, double target, double priorError) {
            var output = new SurfaceMetrics.Surface(source.positions(),r.groups.indices,source.normals(),source.uv());
            System.out.printf(Locale.ROOT,"not implemented | %s target=%.4f triangles=%d ms=%.3f error=%.7g ",
                method,target,output.indices().length/3,r.milliseconds,priorError+r.error);
            if (output.indices().length == 0) { System.out.println("empty surface"); return; }
            var m=SurfaceMetrics.measure(source,output);
            System.out.printf(Locale.ROOT,"hausdorff_max=%.7g hausdorff_rms=%.7g normal_degrees_rms=%.7g uv_rms=%.7g new_boundary_edges=%d crc32c=%08x%n",
                m.max(),m.rms(),m.normalDegreesRms(),m.uvRms(),SurfaceMetrics.newBoundaryEdges(source,output),SurfaceMetrics.crc(output));
        }

        void overdraw(Groups input) throws Exception {
            var original=Compare.ib(input.indices);
            var cached=MemoryUtil.memAllocInt(input.indices.length);
            var out=MemoryUtil.memAllocInt(input.indices.length);
            try (var coverage=MeshoptCoverageStatistics.calloc()) {
                for (var g : input.ranges)
                    meshopt_optimizeVertexCache(cached.slice(g.firstIndex(),g.indexCount()),
                        original.slice(g.firstIndex(),g.indexCount()),vc);
                double ms=Compare.medianMs(() -> {
                    for (var g : input.ranges) meshopt_optimizeOverdraw(out.slice(g.firstIndex(),g.indexCount()),
                        cached.slice(g.firstIndex(),g.indexCount()),pos,vc,12,1.05f);
                });
                meshopt_analyzeCoverage(out,pos,vc,12,coverage);
                int[] indices = new int[input.indices.length];
                out.get(0,indices);
                float[] views = new float[coverage.coverage().remaining()];
                coverage.coverage().get(views);
                System.out.printf(Locale.ROOT,"not implemented | ms=%.3f %s extent=%.7g coverage=%s%n",
                    ms,Compare.analyze(indices,source.positions(),vc),coverage.extent(),Arrays.toString(views));
            } finally { MemoryUtil.memFree(out); MemoryUtil.memFree(cached); MemoryUtil.memFree(original); }
        }

        void meshlets(Groups input, boolean spatial) throws Exception {
            long count=0, tris=0, misses=0;
            double area=0;
            var jobs = new ArrayList<MeshletGroup>();
            try {
                for (var g : input.ranges) if (g.indexCount()>0)
                    jobs.add(new MeshletGroup(input.indices,g,spatial));
                double time=Compare.medianMs(() -> {
                    if (!spatial) for (var job : jobs) job.restore();
                }, () -> {
                    for (var job : jobs) job.run(spatial);
                });
                for (var job : jobs) for (int i=0; i<job.count; ++i) {
                    var m=job.meshlets.get(i);
                    count++; tris+=m.triangle_count();
                    misses+=fifo16(job.triangles,m);
                    area+=boxArea(job.vertices,m);
                }
                System.out.printf(Locale.ROOT,"not implemented | ms=%.3f meshlets=%d triangles=%d fifo16_acmr=%.6f summed_aabb_area=%.8g%n",
                    time,count,tris,(double)misses/tris,area);
            } finally { for (var job : jobs) job.close(); }
        }

        final class MeshletGroup implements AutoCloseable {
            final IntBuffer src, vertices;
            final ByteBuffer triangles;
            final MeshoptMeshlet.Buffer meshlets;
            int[] originalVertices;
            byte[] originalTriangles;
            int count;
            MeshletGroup(int[] indices, Submesh g, boolean spatial) {
                int n=g.indexCount();
                src=MemoryUtil.memAllocInt(n).put(indices,g.firstIndex(),n).flip();
                int bound=(int)meshopt_buildMeshletsBound(n,V,spatial ? MIN_T : T);
                meshlets=MeshoptMeshlet.calloc(bound);
                // LWJGL validates the v1.x worst-case index-count capacities for both streams.
                vertices=MemoryUtil.memAllocInt(n);
                triangles=MemoryUtil.memAlloc(n);
                if (!spatial) {
                    count=(int)meshopt_buildMeshlets(meshlets,vertices,triangles,src,pos,vc,12,V,T,0.25f);
                    var last=meshlets.get(count-1);
                    originalVertices=new int[last.vertex_offset()+last.vertex_count()];
                    originalTriangles=new byte[last.triangle_offset()+3*last.triangle_count()];
                    vertices.get(0,originalVertices); triangles.get(0,originalTriangles);
                }
            }
            void restore() { vertices.put(0,originalVertices); triangles.put(0,originalTriangles); }
            void run(boolean spatial) {
                if (spatial) {
                    count=(int)meshopt_buildMeshletsSpatial(meshlets,vertices,triangles,src,pos,vc,12,V,MIN_T,T,0.5f);
                } else for (int i=0; i<count; ++i) {
                    var m=meshlets.get(i);
                    meshopt_optimizeMeshlet(vertices.slice(m.vertex_offset(),m.vertex_count()),
                        triangles.slice(m.triangle_offset(),3*m.triangle_count()));
                }
            }
            public void close() {
                meshlets.free(); MemoryUtil.memFree(vertices); MemoryUtil.memFree(triangles); MemoryUtil.memFree(src);
            }
        }

        double boxArea(IntBuffer vertices,MeshoptMeshlet m) {
            double xmin=Double.POSITIVE_INFINITY,ymin=xmin,zmin=xmin;
            double xmax=Double.NEGATIVE_INFINITY,ymax=xmax,zmax=xmax;
            for (int j=0; j<m.vertex_count(); ++j) {
                int at=3*vertices.get(m.vertex_offset()+j);
                double x=pos.get(at),y=pos.get(at+1),z=pos.get(at+2);
                xmin=Math.min(x,xmin); ymin=Math.min(y,ymin); zmin=Math.min(z,zmin);
                xmax=Math.max(x,xmax); ymax=Math.max(y,ymax); zmax=Math.max(z,zmax);
            }
            double x=xmax-xmin,y=ymax-ymin,z=zmax-zmin;
            return 2*(x*y+x*z+y*z);
        }
        public void close() { MemoryUtil.memFree(weights); MemoryUtil.memFree(attributes); MemoryUtil.memFree(pos); }
    }

    private static int fifo16(ByteBuffer triangles,MeshoptMeshlet m) {
        int[] last=new int[V];
        Arrays.fill(last,-17);
        int misses=0;
        for (int j=0; j<3*m.triangle_count(); ++j) {
            int index=Byte.toUnsignedInt(triangles.get(m.triangle_offset()+j));
            if (misses-last[index]>16) last[index]=misses++;
        }
        return misses;
    }
}
