package org.dynamisengine.meshforge.test;

import java.util.List;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshContext;
import org.dynamisengine.meshforge.ops.simplify.SimplifyOptions;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SimplifyOpTest {
    @Test void compactPerMaterialAndCarryMorphAndJointData() {
        int[] indices = {0,1,4,1,2,4,2,3,4,3,0,4, 5,6,9,6,7,9,7,8,9,8,5,9};
        var schema = VertexSchema.builder().add(AttributeSemantic.POSITION,0,VertexFormat.F32x3)
            .add(AttributeSemantic.JOINTS,0,VertexFormat.U16x4).build();
        var input = new MeshData(Topology.TRIANGLES,schema,10,indices,
            List.of(new Submesh(12,12,"right"),new Submesh(0,12,"left")));
        float[] square = {0,0,0, 1,0,0, 1,1,0, 0,1,0, .5f,.5f,0};
        float[] deltas = new float[30];
        for (int i = 0; i < 10; i++) {
            input.attribute(AttributeSemantic.POSITION,0).set3f(i,square[i%5*3]+(i/5)*2,square[i%5*3+1],0);
            input.attribute(AttributeSemantic.JOINTS,0).setInt(i,0,300+i);
            deltas[3*i] = i;
        }
        input.addMorphTarget(new MorphTarget("move",deltas,null,null));
        var options = new SimplifyOptions(.5);
        var context = new MeshContext();
        var out = Ops.simplify(options).apply(input,context);
        assertEquals(8,out.vertexCount());
        assertEquals(List.of(new Submesh(6,6,"right"),new Submesh(0,6,"left")),out.submeshes());
        assertEquals(12,out.indicesOrNull().length);
        for (int i = 0; i < out.vertexCount(); i++)
            assertEquals(out.attribute(AttributeSemantic.JOINTS,0).getInt(i,0)-300,
                         out.morphTargets().getFirst().positionView().get(3*i));
        assertEquals(2, ((List<?>)context.get("simplify.results")).size());
        assertArrayEquals(indices,input.indicesOrNull());
        assertNotEquals(Ops.simplify(options).identity(),Ops.simplify(new SimplifyOptions(.25)).identity());
    }
}
