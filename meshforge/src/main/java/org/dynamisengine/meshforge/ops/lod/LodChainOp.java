package org.dynamisengine.meshforge.ops.lod;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.optimize.OptimizeVertexCacheOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.simplify.*;

/** Builds each draw from its predecessor. Every level uses LOD zero's vertex numbering. */
public record LodChainOp(LodOptions options) implements MeshOp {
    public LodChainOp { Objects.requireNonNull(options); }
    @Override public String identity() { return getClass().getName() + "/" + options; }

    @Override public MeshData apply(MeshData mesh, MeshContext context) {
        if (mesh.topology() != Topology.TRIANGLES) throw new IllegalArgumentException("LOD chains require triangles");
        if (mesh.indicesOrNull() == null) {
            mesh = mesh.copy();
            int[] sequential = new int[mesh.vertexCount()];
            Arrays.setAll(sequential, i -> i);
            mesh.setIndices(sequential);
        }
        if (mesh.indicesOrNull().length % 3 != 0) throw new IllegalArgumentException("Incomplete triangle");
        // Establish the one shared vertex-fetch order before generating any lower level.
        MeshData base = Ops.optimizeVertexCache().apply(mesh, context);
        if (base == mesh) base = mesh.copy();
        int[] indices = base.indicesOrNull();
        var ranges = base.submeshes().isEmpty() ? List.of(new Submesh(0, indices.length, null)) : base.submeshes();
        SubmeshRanges.ordered(ranges, indices.length, true);
        var input = new SimplificationInput(base, new SimplifyOptions(1,
            new SimplifyOptions.Constraints(Float.MAX_VALUE, true, false, false), 1, 1, 1));
        int[][] previous = new int[ranges.size()][];
        for (int i = 0; i < ranges.size(); i++) {
            var r = ranges.get(i);
            previous[i] = Arrays.copyOfRange(indices, r.firstIndex(), r.firstIndex() + r.indexCount());
        }
        // Gaps have no material draw. Keep their geometry unclaimed in every level.
        int[] gaps = uncovered(indices, ranges);
        var levels = new ArrayList<LodLevel>();
        double[] errors = new double[ranges.size()];
        for (double ratio : options.ratios()) {
            var draws = new ArrayList<LodLevel.Draw>(ranges.size());
            int written = 0;
            double error = 0;
            for (int i = 0; i < ranges.size(); i++) {
                var r = ranges.get(i);
                int target = 3 * (int)Math.round(r.indexCount() / 3 * ratio);
                int[] prior = previous[i], reduced = new int[prior.length];
                int attainable = Math.min(target, prior.length);
                var result = input.simplify(reduced, prior, 0, prior.length, attainable, context.executor());
                var method = LodLevel.Method.ATTRIBUTE_AWARE;
                if (options.sloppyFallback() && result.indexCount() > target * 1.10) {
                    int[] candidate = new int[prior.length];
                    var grid = input.sloppy(candidate, prior, attainable);
                    if (Math.abs(grid.indexCount() - target) < Math.abs(result.indexCount() - target)
                            && (grid.indexCount() != 0 || target == 0)) {
                        reduced = candidate;
                        result = grid;
                        method = LodLevel.Method.SLOPPY;
                    }
                }
                int size = result.indexCount();
                previous[i] = OptimizeVertexCacheOp.optimizeOrder(Arrays.copyOf(reduced, size), base.vertexCount(), 32, context.executor());
                errors[i] += result.error();
                error = Math.max(error, errors[i]);
                var status = Math.abs(size - target) <= .02 * target ? LodLevel.Status.TARGET_REACHED
                    : method == LodLevel.Method.SLOPPY ? LodLevel.Status.GRID_RESOLUTION
                    : result.reason() == MeshSimplifier.StopReason.ERROR_LIMIT ? LodLevel.Status.ERROR_LIMIT
                    : LodLevel.Status.TOPOLOGY;
                draws.add(new LodLevel.Draw(new Submesh(written, size, r.materialId()), target, method, status));
                written += size;
            }
            int[] combined = new int[written + gaps.length];
            for (int i = 0; i < previous.length; i++)
                System.arraycopy(previous[i], 0, combined, draws.get(i).range().firstIndex(), previous[i].length);
            System.arraycopy(gaps, 0, combined, written, gaps.length);
            levels.add(new LodLevel(combined, error, draws));
        }
        base.setLodLevels(levels);
        return base;
    }

    private static int[] uncovered(int[] indices, List<Submesh> ranges) {
        int[] result = new int[indices.length - ranges.stream().mapToInt(Submesh::indexCount).sum()];
        int cursor = 0, position = 0;
        for (var range : SubmeshRanges.ordered(ranges, indices.length, true)) {
            if (range.indexCount() == 0) continue;
            int gap = range.firstIndex() - cursor;
            System.arraycopy(indices, cursor, result, position, gap);
            position += gap;
            cursor = range.firstIndex() + range.indexCount();
        }
        System.arraycopy(indices, cursor, result, position, indices.length - cursor);
        return result;
    }
}
