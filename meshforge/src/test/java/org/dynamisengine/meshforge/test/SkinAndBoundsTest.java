package org.dynamisengine.meshforge.test;

import java.util.List;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.bounds.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class SkinAndBoundsTest {
    @Test
    void combinesDuplicateJointsBeforeRankingAcrossSetsAndRoundsLargestRemainders() {
        var mesh = points(1);
        for (int set = 0; set < 2; set++) {
            var joints = mesh.addAttribute(JOINTS, set, VertexFormat.U16x4);
            var weights = mesh.addAttribute(WEIGHTS, set, VertexFormat.F32x4);
            for (int i = 0; i < 4; i++) joints.setInt(0, i, set == 0 ? i : i + 3);
            if (set == 0) weights.set4f(0, 1, 2, 2, 1);
            else weights.set4f(0, 2, 2, 0, 0);
        }
        var u8 = MeshPipeline.run(mesh, Ops.skinWeightsU8());
        assertArrayEquals(new int[]{3, 1, 2, 4}, u8.attribute(JOINTS, 0).rawIntArrayOrNull());
        assertArrayEquals(new float[]{85/255f, 57/255f, 57/255f, 56/255f}, u8.attribute(WEIGHTS, 0).rawFloatArrayOrNull());
        assertFalse(u8.has(WEIGHTS, 1));
        assertFalse(u8.has(JOINTS, 1));
        assertTrue(mesh.has(WEIGHTS, 1));
        var floats = MeshPipeline.run(mesh, Ops.skinWeightsFloat());
        assertEquals(2/9f, floats.attribute(WEIGHTS, 0).getFloat(0, 3));
    }

    @Test
    void realtimePresetsPackTheFourSelectedJointsAndLargestRemainderCodes() {
        var mesh = points(3);
        mesh.setIndices(new int[]{0,1,2});
        mesh.attribute(POSITION, 0).set3f(1, 1, 0, 0);
        mesh.attribute(POSITION, 0).set3f(2, 0, 1, 0);
        for (int set = 0; set < 2; set++) {
            var j = mesh.addAttribute(JOINTS, set, VertexFormat.I32x4);
            var w = mesh.addAttribute(WEIGHTS, set, VertexFormat.F32x4);
            for (int v = 0; v < 3; v++) {
                for (int k = 0; k < 4; k++) j.setInt(v,k,4*set+k);
                if (set == 0) w.set4f(v, 1,2,2,2);
                else w.set4f(v, 3,0,0,0);
            }
        }
        for (var prepared : List.of(org.dynamisengine.meshforge.api.Pipelines.realtime(mesh),
                org.dynamisengine.meshforge.api.Pipelines.realtimeFast(mesh))) {
            var packed = org.dynamisengine.meshforge.pack.packer.MeshPacker.pack(prepared,
                org.dynamisengine.meshforge.api.Packers.realtime());
            var layout = packed.layout();
            int jo = layout.entry(new AttributeKey(JOINTS, 0)).offsetBytes();
            int wo = layout.entry(new AttributeKey(WEIGHTS, 0)).offsetBytes();
            var bytes = packed.vertexBuffer();
            int[] expectedJoints = {4, 1, 2, 3}, expectedWeights = {85, 57, 57, 56};
            for (int v = 0; v < 3; v++) for (int k = 0; k < 4; k++) {
                assertEquals(expectedJoints[k], Byte.toUnsignedInt(bytes.get(v*layout.strideBytes()+jo+k)));
                assertEquals(expectedWeights[k], Byte.toUnsignedInt(bytes.get(v*layout.strideBytes()+wo+k)));
            }
        }
    }

    @Test
    void repeatingU8PreparationPreservesPackedJointsWhenRoundingCreatesATie() {
        var mesh = points(1);
        var joints = mesh.addAttribute(JOINTS, 0, VertexFormat.I32x4);
        joints.setInt(0, 0, 9); joints.setInt(0, 1, 2); joints.setInt(0, 2, 5); joints.setInt(0, 3, 7);
        mesh.addAttribute(WEIGHTS, 0, VertexFormat.F32x4).set4f(0, .4002f, .4001f, .1996f, .0001f);
        var first = MeshPipeline.run(mesh, Ops.skinWeightsU8());
        var again = MeshPipeline.run(first, Ops.skinWeightsU8());
        assertArrayEquals(first.attribute(JOINTS, 0).rawIntArrayOrNull(), again.attribute(JOINTS, 0).rawIntArrayOrNull());
        assertArrayEquals(first.attribute(WEIGHTS, 0).rawFloatArrayOrNull(), again.attribute(WEIGHTS, 0).rawFloatArrayOrNull());
    }

    @Test
    void combinesSimultaneousMorphsAndIncludesSuppliedPoseEnvelopes() {
        var mesh = points(1);
        mesh.addMorphTarget(new MorphTarget("a", new float[]{2, 2, 0}, null, null));
        mesh.addMorphTarget(new MorphTarget("b", new float[]{3, -1, 0}, null, null));
        var defaults = MeshPipeline.run(mesh, Ops.bounds()).boundsOrNull();
        assertEquals(new Aabbf(0, -1, 0, 5, 2, 0), defaults.aabb());
        var ranges = List.of(new MorphWeightRange(-2, 1), new MorphWeightRange(0, 3));
        var envelope = new Aabbf(-10, 2, -4, 0, 6, -1);
        var custom = MeshPipeline.run(mesh, Ops.deformingBounds(ranges, List.of(envelope))).boundsOrNull();
        assertEquals(new Aabbf(-10, -7, -4, 11, 6, 0), custom.aabb());
        for (float a : new float[]{-2, -.4f, 1}) for (float b : new float[]{0, .7f, 3})
            assertContains(custom.sphere(), 2*a + 3*b, 2*a - b, 0);
        assertContains(custom.sphere(), -10, 6, -4);
        assertThrows(IllegalArgumentException.class, () -> MeshPipeline.run(mesh,
            Ops.deformingBounds(List.of(ranges.get(0)), List.of())));
    }

    @Test
    void tinyMeshesStillGetTheWelzlCenter() {
        var mesh = points(2);
        mesh.attribute(POSITION, 0).set3f(1, 1e-15f, 0, 0);
        var b = MeshPipeline.run(mesh, Ops.deformingBounds(List.of(), List.of())).boundsOrNull();
        assertEquals(5e-16f, b.sphere().radius(), 1e-21f);
        assertContains(b.sphere(), 1e-15f, 0, 0);
    }

    @Test
    void manyIndependentTargetsStayInsideOnePercentOfAnExhaustiveFit() {
        var mesh = points(2);
        mesh.attribute(POSITION, 0).set3f(1, 1, -2, 3);
        int count = 13;
        var random = new java.util.Random(13571);
        float[][] delta = new float[count][6];
        for (int t = 0; t < count; t++) {
            for (int k = 0; k < 6; k++) delta[t][k] = (random.nextInt(17)-8) / 8f;
            mesh.addMorphTarget(new MorphTarget("m"+t, delta[t], null, null));
        }
        var b = MeshPipeline.run(mesh, Ops.bounds()).boundsOrNull();
        float[] all = new float[6 << count];
        for (int mask = 0; mask < (1 << count); mask++) {
            for (int k = 0; k < 6; k++) {
                float value = mesh.attribute(POSITION, 0).getFloat(k/3, k%3);
                for (int t = 0; t < count; t++) if ((mask & (1<<t)) != 0) value += delta[t][k];
                all[6*mask+k] = value;
            }
            for (int v = 6*mask; v < 6*mask+6; v+=3) assertContains(b.sphere(), all[v], all[v+1], all[v+2]);
        }
        var exact = org.dynamisengine.vectrix.geometry.BoundingVolumesf.minimalSphere(all, all.length/3,
            new org.dynamisengine.vectrix.core.Vector4f());
        assertTrue(b.sphere().radius() <= 1.01 * exact.w);
    }

    static void assertContains(Spheref s, double x, double y, double z) {
        double dx = x - s.centerX(), dy = y - s.centerY(), dz = z - s.centerZ();
        assertTrue(dx*dx + dy*dy + dz*dz <= (double)s.radius()*s.radius());
    }

    static MeshData points(int n) {
        return new MeshData(VertexSchema.builder().add(POSITION, VertexFormat.F32x3).build(), n);
    }
}
