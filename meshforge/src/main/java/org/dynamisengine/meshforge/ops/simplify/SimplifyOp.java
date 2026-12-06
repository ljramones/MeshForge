package org.dynamisengine.meshforge.ops.simplify;

import java.util.Arrays;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Objects;
import org.dynamisengine.meshforge.core.attr.*;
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
        var position = mesh.attribute(AttributeSemantic.POSITION,0);
        if (position.format().components() < 3) throw new IllegalArgumentException("POSITION needs three components");
        float[] xyz = position.format() == VertexFormat.F32x3 ? position.rawFloatArrayOrNull() : null;
        if (xyz == null) {
            xyz = new float[Math.multiplyExact(mesh.vertexCount(),3)];
            for (int v = 0; v < mesh.vertexCount(); v++)
                for (int k = 0; k < 3; k++) xyz[v*3+k] = position.getFloat(v,k);
        }
        var streams = new VertexAttributeView[] {view(mesh,AttributeSemantic.NORMAL,options.normalWeight()),
            view(mesh,AttributeSemantic.UV,options.uvWeight()), view(mesh,AttributeSemantic.COLOR,options.colorWeight())};
        float[] streamWeights = {options.normalWeight(), options.uvWeight(), options.colorWeight()};
        int width = 0;
        for (var stream : streams) if (stream != null) width += stream.format().components();
        float[] weights = new float[width], values = new float[Math.multiplyExact(mesh.vertexCount(),width)];
        int offset = 0;
        for (int i = 0; i < streams.length; i++) {
            var stream = streams[i];
            if (stream == null) continue;
            int components = stream.format().components();
            Arrays.fill(weights,offset,offset+components,streamWeights[i]);
            for (int v = 0; v < mesh.vertexCount(); v++)
                for (int k = 0; k < components; k++) values[v*width+offset+k] = stream.getFloat(v,k);
            offset += components;
        }
        int[] indices = new int[input.length];
        int maxCount = ordered.stream().mapToInt(Submesh::indexCount).max().orElse(0);
        int[] temporary = new int[maxCount];
        var updated = new IdentityHashMap<Submesh,Submesh>();
        var results = new IdentityHashMap<Submesh,MeshSimplifier.Result>();
        int read = 0, write = 0;
        for (Submesh range : ordered) {
            int start = range.firstIndex(), count = range.indexCount();
            int gap = Math.max(start-read,0);
            System.arraycopy(input,read,indices,write,gap);
            read += gap;
            write += gap;
            int target = 3 * (int)Math.round(count/3 * options.ratio());
            var result = MeshSimplifier.simplify(temporary,input,start,count,xyz,values,weights,null,target,options.constraints());
            System.arraycopy(temporary,0,indices,write,result.indexCount());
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

    private static VertexAttributeView view(MeshData mesh, AttributeSemantic semantic, float weight) {
        return weight == 0 ? null : mesh.attributeOrNull(new AttributeKey(semantic,0));
    }
}
