import java.nio.*;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.*;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.meshforge.ops.lod.LodOptions;
import org.dynamisengine.meshforge.ops.optimize.MeshAnalyzers;
import org.dynamisengine.meshforge.ops.optimize.MeshletLocality;
import org.dynamisengine.meshforge.ops.optimize.OptimizeOverdrawOp;
import org.dynamisengine.meshforge.ops.simplify.MeshSimplifier;
import org.dynamisengine.meshforge.ops.simplify.SimplifierAudit;
import java.util.concurrent.atomic.LongAdder;
import org.dynamisengine.meshforge.ops.simplify.SloppySimplifier;
import org.dynamisengine.meshforge.ops.simplify.SimplifyOptions;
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
            if (mode.equals("lod"))
                mesh = MeshPipeline.runOwned(mesh, Ops.lodChain(LodOptions.DEFAULT));
            int[] indices = mesh.indicesOrNull();
            if (indices == null) throw new IllegalArgumentException("indexed corpus geometry expected: " + path);
            List<Submesh> groups = mesh.submeshes().isEmpty()
                ? List.of(new Submesh(0,indices.length,null)) : mesh.submeshes();
            var surface = new SurfaceMetrics.Surface(Compare.positions(mesh), indices,
                attribute(mesh,AttributeSemantic.NORMAL,3), attribute(mesh,AttributeSemantic.UV,2));
            System.out.printf(Locale.ROOT,"%s %s vertices=%d triangles=%d material_ranges=%d%n",
                mode,path.getFileName(),mesh.vertexCount(),indices.length/3,groups.size());
            System.out.println("MeshForge | meshoptimizer");
            try (var reference = new Reference(surface, mode.equals("lod") ? mesh : null)) {
                var input = new Groups(indices,groups);
                switch (mode) {
                    case "simplify" -> {
                        for (double ratio : targets("simplify.target")) {
                            reference.compareSimplifiers(path,input,ratio,"simplify");
                            if (reference.width > 0) reference.compareSimplifiers(path,input,ratio,"attributes");
                        }
                    }
                    case "sloppy" -> {
                        for (double ratio : targets("sloppy.target")) reference.compareSloppy(input, ratio);
                    }
                    case "lod" -> {
                        if (Boolean.getBoolean("lod.verifyOnly"))
                            System.out.printf("shared_vertices crc32c=%08x%n", CacheOutputCrc.crc(mesh));
                        reference.compareLevels(input, mesh.lodLevels());
                    }
                    case "analyzers" -> reference.analyzers(path.getFileName().toString(), input.indices);
                    case "overdraw" -> reference.overdraw(input);
                    case "meshlet-order", "spatial" -> reference.meshlets(input, mode.equals("spatial"));
                    default -> throw new IllegalArgumentException("unknown mode " + mode);
                }
            }
        }
    }

    private static double[] targets(String property) {
        String override = System.getProperty(property);
        if (override == null) return new double[]{.5, .1, .01};
        double ratio = Double.parseDouble(override);
        if (!(ratio > 0 && ratio <= 1)) throw new IllegalArgumentException(property + " must be in (0, 1]");
        return new double[]{ratio};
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
        Reference(SurfaceMetrics.Surface surface, MeshData lodBase) {
            source = surface;
            vc = source.positions().length/3;
            pos = Compare.fb(source.positions());
            var color = lodBase == null ? null : lodBase.attributeOrNull(new AttributeKey(AttributeSemantic.COLOR, 0));
            int colors = color == null ? 0 : color.format().components();
            width = colors + (source.normals()==null ? 0 : 3) + (source.uv()==null ? 0 : 2);
            attributes = MemoryUtil.memAllocFloat(vc*width);
            weights = MemoryUtil.memAllocFloat(width);
            for (int v=0; v<vc; ++v) {
                if (source.normals()!=null) attributes.put(source.normals(),3*v,3);
                if (source.uv()!=null) attributes.put(source.uv(),2*v,2);
                for (int k = 0; k < colors; k++) attributes.put(color.getFloat(v, k));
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
                double ms = simplificationTime(() -> {
                    for (int i=0; i<counts.length; ++i) {
                        var group = input.ranges.get(i);
                        if (group.indexCount()==0) continue;
                        var from = src.slice(group.firstIndex(),group.indexCount());
                        var to = dst.slice(group.firstIndex(),group.indexCount());
                        int target = 3*Math.max(1,(int)Math.round(ratio*(from.remaining()/3)));
                        counts[i] = (int)switch (method) {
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

        void compareSloppy(Groups input, double ratio) throws Exception {
            var draws = new ArrayList<GridDraw>();
            var error = MemoryUtil.memAllocFloat(1);
            try {
                int[] localIds = new int[vc];
                for (var range : input.ranges)
                    draws.add(new GridDraw(source.positions(), input.indices, range, localIds, ratio));
                System.out.printf(Locale.ROOT, "sloppy target=%.4f%n", ratio);
                if (Boolean.getBoolean("sloppy.allocations")) {
                    profileAllocations(draws, error);
                    return;
                }
                for (boolean nativeRun : new boolean[]{false, true}) {
                    Compare.Job run = () -> { for (var draw : draws) draw.run(nativeRun, error); };
                    double ms;
                    if (Boolean.getBoolean("sloppy.qualityOnly") || Boolean.getBoolean("sloppy.verifyOnly")) {
                        run.run();
                        ms = Double.NaN;
                    } else {
                        for (int i = 0, warmups = Integer.getInteger("sloppy.extraWarmups", 0); i < warmups; i++)
                            run.run();
                        ms = Compare.medianMs(run);
                    }
                    if (Boolean.getBoolean("sloppy.timingsOnly")) {
                        System.out.printf(Locale.ROOT, "%-13s triangles=%d ms=%.6f%n",
                            nativeRun ? "meshoptimizer" : "MeshForge", draws.stream().mapToInt(d -> d.count).sum() / 3, ms);
                        continue;
                    }
                    int total = draws.stream().mapToInt(draw -> draw.count).sum();
                    int[] output = new int[total];
                    var ranges = new ArrayList<Submesh>();
                    int offset = 0;
                    double maximum = 0;
                    for (var draw : draws) {
                        for (int i = 0; i < draw.count; i++)
                            output[offset+i] = draw.original[nativeRun ? draw.dst.get(i) : draw.output[i]];
                        ranges.add(new Submesh(offset, draw.count, draw.range.materialId()));
                        offset += draw.count;
                        maximum = Math.max(maximum, draw.error);
                    }
                    if (Boolean.getBoolean("sloppy.verifyOnly")) {
                        var surface = new SurfaceMetrics.Surface(source.positions(), output, source.normals(), source.uv());
                        System.out.printf("MeshForge crc32c=%08x%n", SurfaceMetrics.crc(surface));
                        break;
                    }
                    System.out.println((nativeRun ? "meshoptimizer " : "MeshForge     ")
                        + measurement(new Reduction(new Groups(output, ranges), maximum, ms), 0));
                }
            } finally {
                draws.forEach(GridDraw::close);
                MemoryUtil.memFree(error);
            }
        }

        private static final class ProfileAllocator {
            static final MeshoptAllocate ALLOCATE = MeshoptAllocate.create(MemoryUtil::nmemAllocChecked);
            static final MeshoptDeallocate FREE = MeshoptDeallocate.create(MemoryUtil::nmemFree);
        }

        // Dedicated profiling JVM only. Keep callback overhead outside every timing measurement.
        private static void profileAllocations(List<GridDraw> draws, FloatBuffer error) {
            var bean = (com.sun.management.ThreadMXBean)java.lang.management.ManagementFactory.getThreadMXBean();
            bean.setThreadAllocatedMemoryEnabled(true);
            long[] nativeBytes = {0};
            try (var allocate = MeshoptAllocate.create(bytes -> {
                    nativeBytes[0] += bytes;
                    return MemoryUtil.nmemAllocChecked(bytes);
                });
                 var free = MeshoptDeallocate.create(MemoryUtil::nmemFree)) {
                meshopt_setAllocator(allocate, free);
                try {
                    for (int i = 0; i < 5; i++) for (var draw : draws) draw.run(false, error);
                    long start = bean.getCurrentThreadAllocatedBytes();
                    for (var draw : draws) draw.run(false, error);
                    long heap = bean.getCurrentThreadAllocatedBytes() - start;
                    for (var draw : draws) draw.run(true, error);
                    System.out.printf("scratch_bytes MeshForge=%d meshoptimizer=%d%n", heap, nativeBytes[0]);
                    for (int i = 0; i < Integer.getInteger("sloppy.profileRepeats", 0); i++)
                        for (var draw : draws) draw.run(false, error);
                } finally {
                    meshopt_setAllocator(ProfileAllocator.ALLOCATE, ProfileAllocator.FREE);
                }
            }
        }

        // Both kernels see exactly the vertices of this draw in original vertex-ID order.
        // Otherwise native clustering may pick an unreferenced vertex from another material.
        private static final class GridDraw implements AutoCloseable {
            final int[] original, indices, output;
            final float[] xyz;
            final Submesh range;
            final int target;
            final FloatBuffer positions;
            final IntBuffer src, dst;
            int count;
            double error;

            GridDraw(float[] positions, int[] input, Submesh range, int[] localIds, double ratio) {
                this.range = range;
                indices = Arrays.copyOfRange(input, range.firstIndex(), range.firstIndex() + range.indexCount());
                int[] used = new int[Math.min(indices.length, localIds.length)];
                int n = 0;
                for (int v : indices) {
                    if (localIds[v] == 0) {
                        localIds[v] = 1;
                        used[n++] = v;
                    }
                }
                original = Arrays.copyOf(used, n);
                Arrays.sort(original);
                xyz = new float[3*n];
                for (int j = 0; j < n; j++) {
                    localIds[original[j]] = j;
                    System.arraycopy(positions, original[j]*3, xyz, j*3, 3);
                }
                for (int j = 0; j < indices.length; j++) indices[j] = localIds[indices[j]];
                for (int v : original) localIds[v] = 0;
                output = new int[indices.length];
                this.positions = Compare.fb(xyz);
                src = Compare.ib(indices);
                dst = MemoryUtil.memAllocInt(indices.length);
                target = indices.length == 0 ? 0 : 3 * Math.max(1, (int)Math.round(indices.length / 3 * ratio));
            }

            void run(boolean nativeRun, FloatBuffer resultError) {
                if (indices.length == 0) return;
                if (nativeRun) {
                    count = (int)meshopt_simplifySloppy(dst, src, positions, original.length, 12, null,
                        target, Float.MAX_VALUE, resultError);
                    error = resultError.get(0);
                } else {
                    var result = SloppySimplifier.simplify(output, indices, xyz, null, target, Float.MAX_VALUE);
                    count = result.indexCount();
                    error = result.error();
                }
            }

            @Override public void close() {
                MemoryUtil.memFree(dst);
                MemoryUtil.memFree(src);
                MemoryUtil.memFree(positions);
            }
        }

        void compareSimplifiers(Path path, Groups input, double ratio, String method) throws Exception {
            if (Boolean.getBoolean("simplify.qualityOnly")) System.out.println("regional_draws=" +
                input.ranges.stream().filter(r -> r.indexCount() >= org.dynamisengine.meshforge.ops.parallel.TriangleRegions.MIN_DRAW_INDICES).count());
            Reduction nativeRun = reduce(input,ratio,method);
            boolean weighted = method.equals("attributes");
            float[] data = weighted ? new float[vc*width] : null;
            float[] weightsArray = weighted ? new float[width] : null;
            if (weighted) {
                attributes.get(0,data);
                Arrays.fill(weightsArray,1f);
            }
            int[] targets = new int[input.ranges.size()];
            for (int i = 0; i < targets.length; i++) {
                int triangles = input.ranges.get(i).indexCount()/3;
                targets[i] = 3 * (triangles == 0 ? 0 : Math.max(1,(int)Math.round(ratio*triangles)));
            }
            JavaRun javaRun = runJava(input,data,weightsArray,targets);
            int referenceCount = nativeRun.groups.indices.length;
            boolean retarget = Math.abs(javaRun.reduction.groups.indices.length-referenceCount) > .02*referenceCount;
            if (retarget) {
                for (int i = 0; i < targets.length; i++) targets[i] = nativeRun.groups.ranges.get(i).indexCount();
                javaRun = runJava(input,data,weightsArray,targets);
            }
            System.out.printf(Locale.ROOT,"%s target=%.4f retarget=%s stalled_ranges=%d%n",method,ratio,retarget,javaRun.stalled);
            if (Boolean.getBoolean("simplify.qualityOnly")) System.out.println("flagged_faces=" + javaRun.flaggedFaces);
            System.out.println("MeshForge     " + qualityMeasurement(path, method, ratio, "java", javaRun.reduction));
            System.out.println("meshoptimizer " + qualityMeasurement(path, method, ratio, "native", nativeRun));
            System.out.flush();
        }

        private String qualityMeasurement(Path asset, String method, double ratio, String language,
                                          Reduction reduction) throws Exception {
            String baseline = System.getProperty("simplify.qualityBaseline");
            if (Boolean.getBoolean("simplify.qualityOnly") && baseline != null) {
                var rows = Files.readAllLines(Path.of(baseline));
                var columns = Arrays.asList(rows.getFirst().split("\t"));
                int[] indices = reduction.groups.indices;
                var surface = new SurfaceMetrics.Surface(source.positions(), indices, source.normals(), source.uv());
                String crc = String.format(Locale.ROOT, "%08x", SurfaceMetrics.crc(surface));
                for (int i = 1; i < rows.size(); i++) {
                    String[] fields = rows.get(i).split("\t");
                    if (fields[columns.indexOf("asset")].equals(asset.getFileName().toString())
                            && fields[columns.indexOf("metric")].equals(method)
                            && Double.parseDouble(fields[columns.indexOf("target")]) == ratio
                            && fields[columns.indexOf(language + "_crc32c")].equals(crc)
                            && Integer.parseInt(fields[columns.indexOf(language + "_triangles")]) == indices.length / 3)
                        return "triangles=" + indices.length / 3 + " matched_baseline=true crc32c=" + crc;
                }
            }
            return measurement(reduction, 0);
        }

        private static double simplificationTime(Compare.Job run) throws Exception {
            if (!Boolean.getBoolean("simplify.qualityOnly")) return Compare.medianMs(run);
            run.run();
            return Double.NaN;
        }

        record JavaRun(Reduction reduction, int stalled, long flaggedFaces) {}

        JavaRun runJava(Groups input, float[] data, float[] componentWeights, int[] targets) throws Exception {
            var results = new MeshSimplifier.Result[input.ranges.size()];
            int[] temporary = new int[input.ranges.stream().mapToInt(Submesh::indexCount).max().orElse(0)];
            var limits = new SimplifyOptions.Constraints(Float.MAX_VALUE,false,false,false);
            int[] output = new int[input.indices.length];
            var flaggedFaces = new LongAdder();
            double ms = simplificationTime(() -> {
                int offset = 0;
                for (int i = 0; i < results.length; i++) {
                    var range = input.ranges.get(i);
                    results[i] = Boolean.getBoolean("simplify.qualityOnly")
                        ? SimplifierAudit.run(temporary, input.indices, range.firstIndex(), range.indexCount(),
                            source.positions(), data, componentWeights, targets[i], limits, flaggedFaces::add)
                        : MeshSimplifier.simplify(temporary,input.indices,range.firstIndex(),range.indexCount(),
                        source.positions(),data,componentWeights,null,targets[i],limits);
                    System.arraycopy(temporary,0,output,offset,results[i].indexCount());
                    offset += results[i].indexCount();
                }
            });
            var ranges = new ArrayList<Submesh>();
            int count = 0, stalled = 0;
            double error = 0;
            for (int i = 0; i < results.length; i++) {
                var r = results[i];
                ranges.add(new Submesh(count,r.indexCount(),input.ranges.get(i).materialId()));
                count += r.indexCount();
                error = Math.max(error,r.error());
                if (r.reason() != MeshSimplifier.StopReason.TARGET_REACHED) stalled++;
            }
            return new JavaRun(new Reduction(new Groups(Arrays.copyOf(output,count),ranges),error,ms),stalled,flaggedFaces.sum());
        }

        void compareLevels(Groups base, List<LodLevel> levels) {
            var prior = base;
            double priorError = 0;
            for (int n = 0; n < levels.size(); n++) {
                var level = levels.get(n);
                int[] indices = level.indices();
                var seen = new int[vc];
                int stalls = 0;
                if (level.draws().size() != base.ranges.size() || level.error() < priorError)
                    throw new AssertionError("LOD material count or accumulated error");
                for (int i = 0; i < base.ranges.size(); i++) {
                    var before = prior.ranges.get(i);
                    var draw = level.draws().get(i);
                    var range = draw.range();
                    for (int j = 0; j < before.indexCount(); j++) seen[prior.indices[before.firstIndex()+j]] = i+1;
                    for (int j = 0; j < range.indexCount(); j++)
                        if (seen[indices[range.firstIndex()+j]] != i+1) throw new AssertionError("LOD changed material or restored a removed vertex");
                    int goal = 3 * (int)Math.round(base.ranges.get(i).indexCount()/3 * LodOptions.DEFAULT.ratios().get(n));
                    boolean onTarget = Math.abs(range.indexCount()-goal) <= .02*goal;
                    if (draw.targetIndices() != goal || !Objects.equals(range.materialId(), before.materialId())
                            || (draw.status() == LodLevel.Status.TARGET_REACHED) != onTarget)
                        throw new AssertionError("LOD target, material or stall classification");
                    if (!onTarget) stalls++;
                }
                var surface = new SurfaceMetrics.Surface(source.positions(), indices, source.normals(), source.uv());
                System.out.printf("verified_lod=%d draws=%d stalls=%d crc32c=%08x%n",
                    n+1, level.draws().size(), stalls, SurfaceMetrics.crc(surface));
                prior = new Groups(indices, level.submeshes());
                priorError = level.error();
            }
            if (Boolean.getBoolean("lod.verifyOnly")) return;
            int[][] previous = new int[base.ranges.size()][];
            for (int i = 0; i < previous.length; i++) {
                var draw = base.ranges.get(i);
                previous[i] = Arrays.copyOfRange(base.indices, draw.firstIndex(), draw.firstIndex() + draw.indexCount());
            }
            // Unclaimed indices are retained as geometry, outside the material draws.
            boolean[] claimed = new boolean[base.indices.length];
            for (var draw : base.ranges)
                Arrays.fill(claimed, draw.firstIndex(), draw.firstIndex() + draw.indexCount(), true);
            int[] gaps = new int[base.indices.length - base.ranges.stream().mapToInt(Submesh::indexCount).sum()];
            for (int i = 0, j = 0; i < base.indices.length; i++)
                if (!claimed[i]) gaps[j++] = base.indices[i];
            double[] errors = new double[previous.length];
            for (int n = 0; n < levels.size(); n++) {
                var level = levels.get(n);
                double ratio = LodOptions.DEFAULT.ratios().get(n);
                for (int i = 0; i < previous.length; i++) {
                    int target = 3 * (int)Math.round(base.ranges.get(i).indexCount() / 3 * ratio);
                    previous[i] = nativeLevel(previous[i], Math.min(target, previous[i].length), errors, i);
                }
                int[] nativeIndices = new int[Arrays.stream(previous).mapToInt(a -> a.length).sum() + gaps.length];
                int offset = 0;
                for (int[] draw : previous) {
                    System.arraycopy(draw, 0, nativeIndices, offset, draw.length);
                    offset += draw.length;
                }
                System.arraycopy(gaps, 0, nativeIndices, offset, gaps.length);
                System.out.printf(Locale.ROOT, "lod%d fraction=%.4f%n", n + 1, ratio);
                levelMeasurement("MeshForge", level.indices(), level.error());
                levelMeasurement("meshoptimizer", nativeIndices, Arrays.stream(errors).max().orElse(0));
            }
        }

        int[] nativeLevel(int[] previous, int target, double[] cumulative, int draw) {
            if (previous.length == 0) return previous;
            var src = Compare.ib(previous);
            var dst = MemoryUtil.memAllocInt(previous.length);
            var error = MemoryUtil.memAllocFloat(1);
            try {
                int flags = meshopt_SimplifySparse | meshopt_SimplifyErrorAbsolute;
                int count = (int)(width == 0
                    ? meshopt_simplify(dst, src, pos, vc, 12, target, Float.MAX_VALUE, flags, error)
                    : meshopt_simplifyWithAttributes(dst, src, pos, vc, 12, attributes, width * 4, weights, null,
                        target, Float.MAX_VALUE, flags, error));
                cumulative[draw] += error.get(0);
                int[] result = new int[count];
                if (count > 0) {
                    meshopt_optimizeVertexCache(src.slice(0, count), dst.slice(0, count), vc);
                    src.get(0, result);
                }
                return result;
            } finally {
                MemoryUtil.memFree(error);
                MemoryUtil.memFree(dst);
                MemoryUtil.memFree(src);
            }
        }

        void levelMeasurement(String name, int[] indices, double cumulative) {
            System.out.printf(Locale.ROOT, "%-13s triangles=%d accumulated_error=%.7g", name, indices.length/3, cumulative);
            if (indices.length == 0) {
                System.out.println(" empty surface");
                return;
            }
            var metrics = SurfaceMetrics.measure(source,
                new SurfaceMetrics.Surface(source.positions(), indices, source.normals(), source.uv()));
            System.out.printf(Locale.ROOT, " hausdorff_max=%.7g hausdorff_rms=%.7g%n", metrics.max(), metrics.rms());
        }

        String measurement(Reduction r, double priorError) {
            var output = new SurfaceMetrics.Surface(source.positions(),r.groups.indices,source.normals(),source.uv());
            String base = String.format(Locale.ROOT,"triangles=%d ms=%.3f error=%.7g ",
                output.indices().length/3,r.milliseconds,priorError+r.error);
            if (output.indices().length == 0) return base + String.format(Locale.ROOT,
                "empty surface crc32c=%08x", SurfaceMetrics.crc(output));
            var m = SurfaceMetrics.measure(source,output);
            var edges = SurfaceMetrics.edgeChanges(source, output);
            return base+String.format(Locale.ROOT,"hausdorff_max=%.7g hausdorff_rms=%.7g normal_degrees_rms=%.7g uv_rms=%.7g new_boundary_edges=%d new_nonmanifold_edges=%d crc32c=%08x",
                m.max(),m.rms(),m.normalDegreesRms(),m.uvRms(),edges.newBoundary(),edges.newNonManifold(),SurfaceMetrics.crc(output));
        }

        void analyzers(String asset, int[] indices) {
            var cache = MeshAnalyzers.vertexCache(indices, vc, 16, 0, 0);
            var fetch = MeshAnalyzers.vertexFetch(indices, vc, 32);
            var draw = MeshAnalyzers.overdraw(indices, source.positions());
            var src = Compare.ib(indices);
            try (var nc = MeshoptVertexCacheStatistics.calloc();
                 var nf = MeshoptVertexFetchStatistics.calloc();
                 var nd = MeshoptOverdrawStatistics.calloc()) {
                meshopt_analyzeVertexCache(src, vc, 16, 0, 0, nc);
                meshopt_analyzeVertexFetch(src, vc, 32, nf);
                meshopt_analyzeOverdraw(src, pos, vc, 12, nd);
                System.out.printf(Locale.ROOT,
                    "analyzers\t%s\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%d\t%.9f\t%.9f%n", asset,
                    cache.verticesTransformed(), nc.vertices_transformed(), fetch.bytesFetched(),
                    Integer.toUnsignedLong(nf.bytes_fetched()), draw.pixelsCovered(),
                    Integer.toUnsignedLong(nd.pixels_covered()), draw.pixelsShaded(),
                    Integer.toUnsignedLong(nd.pixels_shaded()), draw.overdraw(), nd.overdraw());
                if (cache.verticesTransformed() != nc.vertices_transformed() || cache.warpsExecuted() != nc.warps_executed()
                        || fetch.bytesFetched() != Integer.toUnsignedLong(nf.bytes_fetched())
                        || !withinPercent(cache.acmr(), nc.acmr()) || !withinPercent(cache.atvr(), nc.atvr())
                        || !withinPercent(fetch.overfetch(), nf.overfetch())
                        || !withinPercent(draw.pixelsCovered(), Integer.toUnsignedLong(nd.pixels_covered()))
                        || !withinPercent(draw.pixelsShaded(), Integer.toUnsignedLong(nd.pixels_shaded()))
                        || !withinPercent(draw.overdraw(), nd.overdraw()))
                    throw new AssertionError("Analyzer parity failed on " + asset);
            } finally {
                MemoryUtil.memFree(src);
            }
        }

        private static boolean withinPercent(double actual, double reference) {
            return Math.abs(actual - reference) <= .01 * reference;
        }

        static double measureOrdering(Compare.Job setup, Compare.Job job) throws Exception {
            if (!Boolean.getBoolean("ordering.verifyOnly")) return Compare.medianMs(setup, job);
            setup.run();
            job.run();
            return Double.NaN;
        }

        void overdraw(Groups input) throws Exception {
            var original = Compare.ib(input.indices);
            var cached = Compare.ib(input.indices);
            var out = Compare.ib(input.indices);
            try {
                for (var g : input.ranges) if (g.indexCount() > 0)
                    meshopt_optimizeVertexCache(cached.slice(g.firstIndex(), g.indexCount()),
                        original.slice(g.firstIndex(), g.indexCount()), vc);
                int[] before = new int[input.indices.length];
                cached.get(0, before);
                var op = new OptimizeOverdrawOp(1.05f);
                int[][] javaResult = new int[1][];
                double javaMs = measureOrdering(() -> {}, () ->
                    javaResult[0] = op.optimizeOrder(before, source.positions(), 3, input.ranges));
                double nativeMs = measureOrdering(() -> {}, () -> {
                    for (var g : input.ranges) if (g.indexCount() > 0)
                        meshopt_optimizeOverdraw(out.slice(g.firstIndex(), g.indexCount()),
                            cached.slice(g.firstIndex(), g.indexCount()), pos, vc, 12, 1.05f);
                });
                int[] nativeResult = new int[before.length];
                out.get(0, nativeResult);
                // Score all three orders with the same analyzer; rasterization is outside timing.
                int[][] orders = {before, javaResult[0], nativeResult};
                System.out.printf(Locale.ROOT, "overdraw_result\t%.6f\t%.6f", javaMs, nativeMs);
                for (int[] order : orders) {
                    var cache = MeshAnalyzers.vertexCache(order, vc, 16, 0, 0);
                    var od = MeshAnalyzers.overdraw(order, source.positions());
                    System.out.printf(Locale.ROOT, "\t%.9f\t%.9f", cache.acmr(), od.overdraw());
                }
                var output = new SurfaceMetrics.Surface(source.positions(), javaResult[0], source.normals(), source.uv());
                System.out.printf(" crc32c=%08x%n", SurfaceMetrics.crc(output));
                try (var coverage = MeshoptCoverageStatistics.calloc()) {
                    meshopt_analyzeCoverage(out, pos, vc, 12, coverage);
                    float[] views = new float[coverage.coverage().remaining()];
                    coverage.coverage().get(views);
                    System.out.printf(Locale.ROOT, "fetch32 input=%.6f java=%.6f native=%.6f "
                        + "reference_extent=%.7g reference_coverage=%s%n",
                        MeshAnalyzers.vertexFetch(before, vc, 32).overfetch(),
                        MeshAnalyzers.vertexFetch(javaResult[0], vc, 32).overfetch(),
                        MeshAnalyzers.vertexFetch(nativeResult, vc, 32).overfetch(),
                        coverage.extent(), Arrays.toString(views));
                }
            } finally {
                MemoryUtil.memFree(out);
                MemoryUtil.memFree(cached);
                MemoryUtil.memFree(original);
            }
        }

        void meshlets(Groups input, boolean spatial) throws Exception {
            long count=0, tris=0, misses=0;
            double area=0;
            var jobs = new ArrayList<MeshletGroup>();
            try {
                for (var g : input.ranges) if (g.indexCount()>0)
                    jobs.add(new MeshletGroup(input.indices,g,spatial));
                if (!spatial) {
                    var partitions = new ArrayList<LocalMeshlet>();
                    for (var job : jobs) for (int i = 0; i < job.count; i++)
                        partitions.add(new LocalMeshlet(job, job.meshlets.get(i)));
                    double javaMs = measureOrdering(() -> partitions.forEach(LocalMeshlet::restore),
                        () -> partitions.forEach(LocalMeshlet::order));
                    double nativeMs = measureOrdering(() -> jobs.forEach(MeshletGroup::restore),
                        () -> jobs.forEach(job -> job.run(false)));
                    var crc = new java.util.zip.CRC32C();
                    for (var part : partitions) {
                        part.verify(crc);
                        tris += part.local.length / 3;
                        misses += fifo16(part.job.triangles, part.descriptor);
                        area += boxArea(part.job.vertices, part.descriptor);
                    }
                    System.out.printf(Locale.ROOT,
                        "locality_result\t%.6f\t%.6f\t%d\t%d\t%.9f crc32c=%08x%n",
                        javaMs, nativeMs, partitions.size(), tris, (double)misses / tris, crc.getValue());
                    System.out.printf(Locale.ROOT, "summed_aabb_area=%.8g%n", area);
                    return;
                }
                double time = Compare.medianMs(() -> {
                    for (var job : jobs) job.run(true);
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

        final class LocalMeshlet {
            final MeshletGroup job;
            final MeshoptMeshlet descriptor;
            final int[] vertices;
            final byte[] local;

            LocalMeshlet(MeshletGroup job, MeshoptMeshlet descriptor) {
                this.job = job;
                this.descriptor = descriptor;
                vertices = new int[descriptor.vertex_count()];
                local = new byte[3 * descriptor.triangle_count()];
            }

            void restore() {
                System.arraycopy(job.originalVertices, descriptor.vertex_offset(), vertices, 0, vertices.length);
                System.arraycopy(job.originalTriangles, descriptor.triangle_offset(), local, 0, local.length);
            }

            void order() { MeshletLocality.optimize(vertices, local); }

            void verify(java.util.zip.CRC32C crc) {
                // Equality of both streams implies identical oriented triangles and FIFO-16 misses per meshlet.
                int next = 0;
                for (int i = 0; i < local.length; i++) {
                    int v = Byte.toUnsignedInt(local[i]);
                    if (local[i] != job.triangles.get(descriptor.triangle_offset() + i) || v > next)
                        throw new AssertionError("Meshlet triangle order or first-use order differs");
                    if (v == next) next++;
                }
                if (next != vertices.length) throw new AssertionError("Unreferenced local vertex");
                crc.update(local);
                for (int i = 0; i < vertices.length; i++) {
                    int id = vertices[i];
                    if (id != job.vertices.get(descriptor.vertex_offset() + i))
                        throw new AssertionError("Meshlet vertex order differs");
                    for (int shift = 0; shift < 32; shift += 8) crc.update(id >>> shift);
                }
            }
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
