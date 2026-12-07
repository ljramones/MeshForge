package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;
import org.dynamisengine.meshforge.ops.parallel.ParallelTasks;
import org.dynamisengine.meshforge.ops.parallel.TriangleRegions;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.optimize.CompactVerticesOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;

/** Simplifies each draw range independently and compacts its surviving source vertices. */
public record SimplifyOp(SimplifyOptions options) implements MeshOp {
    public SimplifyOp { Objects.requireNonNull(options); }

    @Override public String identity() { return getClass().getName() + "/" + options; }

    @Override public MeshData apply(MeshData mesh, MeshContext context) {
        if (mesh.topology() != Topology.TRIANGLES) throw new IllegalArgumentException("Simplification requires triangles");
        int[] input = mesh.indicesOrNull();
        if (input == null) {
            input = new int[mesh.vertexCount()];
            Arrays.setAll(input, i -> i);
        }
        if (input.length % 3 != 0) throw new IllegalArgumentException("Incomplete triangle");
        for (int index : input)
            if (index < 0 || index >= mesh.vertexCount()) throw new IllegalArgumentException("Invalid vertex index " + index);
        List<Submesh> ranges = mesh.submeshes();
        List<Submesh> ordered = ranges.isEmpty() ? List.of(new Submesh(0,input.length,null))
            : SubmeshRanges.ordered(ranges,input.length,true);
        var prepared = new SimplificationInput(mesh, options);
        int[] indices = new int[input.length];
        int maxCount = ordered.stream().mapToInt(Submesh::indexCount).max().orElse(0);
        boolean parallel = ordered.size() > 1 && input.length >= TriangleRegions.MIN_DRAW_INDICES;
        int[] temporary = parallel ? null : new int[maxCount];
        var completed = new MeshSimplifier.Result[ordered.size()];
        int[][] buffers = new int[ordered.size()][];
        if (parallel) {
            int[] source = input;
            ParallelTasks.run(context.executor(), ordered.size(), i -> {
                var draw = ordered.get(i);
                int count = draw.indexCount();
                int[] buffer = new int[count];
                completed[i] = prepared.simplify(buffer, source, draw.firstIndex(), count, target(count), context.executor());
                buffers[i] = buffer;
            });
        }
        var updated = new IdentityHashMap<Submesh,Submesh>();
        var results = new IdentityHashMap<Submesh,MeshSimplifier.Result>();
        int read = 0, write = 0;
        for (int i = 0; i < ordered.size(); i++) {
            var range = ordered.get(i);
            int start = range.firstIndex(), count = range.indexCount();
            int gap = Math.max(start-read,0);
            System.arraycopy(input,read,indices,write,gap);
            read += gap;
            write += gap;
            var result = parallel ? completed[i] : prepared.simplify(temporary, input, start, count,
                target(count), context.executor());
            System.arraycopy(parallel ? buffers[i] : temporary,0,indices,write,result.indexCount());
            results.put(range,result);
            updated.put(range,new Submesh(write,result.indexCount(),range.materialId()));
            read += count;
            write += result.indexCount();
        }
        System.arraycopy(input,read,indices,write,input.length-read);
        int[] compact = Arrays.copyOf(indices,write + input.length-read);
        int[] oldToNew = new int[mesh.vertexCount()];
        Arrays.fill(oldToNew,-1);
        for (int v : compact) oldToNew[v] = 0;
        int used = 0;
        for (int v = 0; v < oldToNew.length; v++) if (oldToNew[v] == 0) oldToNew[v] = used++;
        for (int i = 0; i < compact.length; i++) compact[i] = oldToNew[compact[i]];
        var output = CompactVerticesOp.reorderAndCompact(mesh,compact,oldToNew,used,ranges.stream().map(updated::get).toList());
        output.setBounds(null);
        context.put("simplify.results",(ranges.isEmpty() ? ordered : ranges).stream().map(results::get).toList());
        return output;
    }

    private int target(int count) {
        return 3 * (int)Math.round(count / 3 * options.ratio());
    }
}
