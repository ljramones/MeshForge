package org.dynamisengine.meshforge.test;

import org.dynamisengine.meshforge.api.Meshes;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.core.attr.*;
import org.dynamisengine.meshforge.core.mesh.*;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.dynamisengine.vectrix.core.Vector3f;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class GeometryCorrectnessTest {
    private static MeshData mesh(float[] xyz, int... indices) {
        var schema = VertexSchema.builder().add(POSITION, 0, VertexFormat.F32x3).build();
        var mesh = new MeshData(Topology.TRIANGLES, schema, xyz.length / 3, indices, List.of());
        System.arraycopy(xyz, 0, mesh.attribute(POSITION, 0).rawFloatArrayOrNull(), 0, xyz.length);
        return mesh;
    }

    @Test
    void preservesGapsAndRejectsOverlappingSubmeshes() {
        var m = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0, 1, 1, 0}, 0, 1, 2, 1, 3, 2, 0, 2, 3);
        var middle = List.of(new Submesh(3, 3, "mat"));
        for (var op : List.of(Ops.optimizeVertexCache(), Ops.optimizeMeshletOrder(64, 64), Ops.clusterizeMeshlets(64, 64))) {
            m.setIndices(new int[]{0, 1, 2, 1, 3, 2, 0, 2, 3});
            m.setSubmeshes(middle);
            var result = MeshPipeline.run(m, op);
            assertArrayEquals(new int[]{0, 1, 2, 1, 3, 2, 0, 2, 3}, result.indicesOrNull());
            assertEquals(middle, result.submeshes());
        }
        m.setIndices(new int[]{0, 1, 2, 1, 1, 2, 0, 2, 3});
        var filtered = MeshPipeline.run(m, Ops.removeDegenerates());
        assertArrayEquals(new int[]{0, 1, 2, 0, 2, 3}, filtered.indicesOrNull());
        m.setSubmeshes(List.of(new Submesh(0, 3, "a"), new Submesh(0, 3, "b")));
        assertTrue(assertThrows(IllegalStateException.class, () -> MeshPipeline.run(m, Ops.validate()))
            .getMessage().toLowerCase().contains("overlap"));
    }

    @Test
    void splitsHardCubeNormalsAndSmoothsPositionDuplicates() {
        var cube = MeshPipeline.run(Meshes.cube(1), Ops.normals(60));
        assertEquals(24, cube.vertexCount());
        for (int vertex = 0; vertex < cube.vertexCount(); vertex++) {
            var faceNormal = cube.attribute(NORMAL, 0);
            float axisSum = 0;
            for (int c = 0; c < 3; c++) axisSum += Math.abs(faceNormal.getFloat(vertex, c));
            assertEquals(1f, axisSum, 1e-6f);
        }
        var seam = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, -1, 0, 0.25f}, 0, 1, 2, 3, 4, 5);
        var result = MeshPipeline.run(seam, Ops.normals(60));
        var normals = result.attribute(NORMAL, 0);
        for (int c = 0; c < 3; c++) assertEquals(normals.getFloat(0, c), normals.getFloat(3, c), 1e-6f);
        assertTrue(normals.getFloat(0, 0) > 0);
    }

    // Reference vectors recorded with the published Vectrix 4.1.0 geometry methods.
    @Test
    void smoothAreaNormalsMatchVectrixOnAnAsymmetricTetrahedron() {
        var tetrahedron = mesh(new float[]{0, 0, 0, 2, 0, 0, 0, 3, 0, 0, 0, 4},
            0, 2, 1, 0, 1, 3, 0, 3, 2, 1, 2, 3);
        var result = MeshPipeline.run(tetrahedron, Ops.normals(180));
        assertArrayEquals(new float[]{-0.76822126f, -0.5121475f, -0.38411063f, 1, 0, 0, 0, 1, 0, 0, 0, 1},
            result.attribute(NORMAL, 0).rawFloatArrayOrNull(), 1e-6f);
    }

    @Test
    void perpendicularFacesWithFourToOneAreaUseAreaWeighting() {
        var faces = mesh(new float[]{0, 0, 0, 4, 0, 0, 0, 1, 0, 0, 0, 1}, 0, 1, 2, 0, 2, 3);
        var normals = MeshPipeline.run(faces, Ops.normals(180)).attribute(NORMAL, 0);
        // At vertex 0 the two 90-degree corners gave (0.70710677, 0, 0.70710677)
        // in Vectrix angle-weighted mode. These values are its area-weighted output.
        for (int vertex : new int[]{0, 2}) {
            assertEquals(0.24253564f, normals.getFloat(vertex, 0), 1e-6f);
            assertEquals(0f, normals.getFloat(vertex, 1), 1e-6f);
            assertEquals(0.97014254f, normals.getFloat(vertex, 2), 1e-6f);
        }
    }

    @Test
    void splitUvSeamPreservesTheSmoothAreaNormalOnBothCopies() {
        var faces = mesh(new float[]{0, 0, 0, 4, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 0, 0, 1},
            0, 1, 2, 3, 4, 5);
        var uv = faces.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(0, 0, 0);
        uv.set2f(1, 1, 0);
        uv.set2f(2, 0, 1);
        uv.set2f(3, 0.25f, 0.25f);
        uv.set2f(4, 0.75f, 0.25f);
        uv.set2f(5, 0.25f, 0.75f);

        var normals = MeshPipeline.run(faces, Ops.normals(180)).attribute(NORMAL, 0);
        float x = (float) (1 / Math.sqrt(17));
        float z = 4 * x;
        assertArrayEquals(new float[]{x, 0, z, 0, 0, 1, x, 0, z, x, 0, z, x, 0, z, 1, 0, 0},
            normals.rawFloatArrayOrNull(), 1e-6f);
        var hard = MeshPipeline.run(faces, Ops.normals(60)).attribute(NORMAL, 0);
        assertArrayEquals(new float[]{0, 0, 1, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0, 0, 1, 0, 0},
            hard.rawFloatArrayOrNull(), 1e-6f);
    }

    @Test
    void nonMirroredSkewedUvsUseLengyelFaceDerivatives() {
        var quad = mesh(new float[]{0, 0, 0, 1, 0, 0, 1, 1, 0, 0, 1, 0}, 0, 1, 2, 0, 2, 3);
        var uv = quad.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(0, 0, 0);
        uv.set2f(1, 1, 0);
        uv.set2f(2, 1, 0.75f);
        uv.set2f(3, 0, 0.125f);
        var result = MeshPipeline.run(quad, Ops.normals(180), Ops.tangents());
        assertArrayEquals(new int[]{0, 1, 2, 0, 2, 3}, result.indicesOrNull());
        assertArrayEquals(new float[]{
            0.37139067f, -0.9284767f, 0, -1, 1, 0, 0, -1,
            0.37139067f, -0.9284767f, 0, -1, 0.19611613f, -0.9805807f, 0, -1
        }, result.attribute(TANGENT, 0).rawFloatArrayOrNull(), 1e-6f);
    }

    @Test
    void undefinedFramesKeepMeshForgeUnitFallbacks() {
        var line = mesh(new float[]{0, 0, 0, 1, 0, 0, 2, 0, 0}, 0, 1, 2);
        var normals = MeshPipeline.run(line, Ops.normals(180)).attribute(NORMAL, 0);
        assertArrayEquals(new float[]{0, 1, 0, 0, 1, 0, 0, 1, 0}, normals.rawFloatArrayOrNull(), 0f);

        var triangle = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, 0, 1, 2);
        triangle.addAttribute(UV, 0, VertexFormat.F32x2);
        var frames = MeshPipeline.run(triangle, Ops.normals(180), Ops.tangents(), Ops.validate());
        assertArrayEquals(new float[]{0, 1, 0, 1, 0, 1, 0, 1, 0, 1, 0, 1},
            frames.attribute(TANGENT, 0).rawFloatArrayOrNull(), 0f);
    }

    @Test
    void nonMirroredAffineUvsMatchTheVectrixTangentFrameAtEveryCorner() {
        var quad = mesh(new float[]{0, 0, 0, 4, 0, 0, 1, 1, 0, 0, 1, 0}, 0, 1, 2, 0, 2, 3);
        var uv = quad.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(0, 0, 0);
        uv.set2f(1, 2, 1);
        uv.set2f(2, 1, 1);
        uv.set2f(3, 0.5f, 0.75f);
        var result = MeshPipeline.run(quad, Ops.normals(180), Ops.tangents());
        var tangents = result.attribute(TANGENT, 0);
        assertEquals(4, result.vertexCount());
        assertArrayEquals(new int[]{0, 1, 2, 0, 2, 3}, result.indicesOrNull());
        // The Vectrix oracle uses (u, 1-v) for the same physical bitangent orientation.
        for (int vertex : result.indicesOrNull()) {
            assertEquals(0.9486833f, tangents.getFloat(vertex, 0), 1e-6f);
            assertEquals(-0.31622776f, tangents.getFloat(vertex, 1), 1e-6f);
            assertEquals(0f, tangents.getFloat(vertex, 2), 1e-6f);
            assertEquals(-1f, tangents.getFloat(vertex, 3));
        }
    }

    @Test
    void splitsMirroredTangentsAndPreservesHandedness() {
        var m = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0, -1, 0, 0}, 0, 1, 2, 0, 2, 3);
        var n = m.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        for (int i = 0; i < 4; i++) n.set3f(i, 0, 0, 1);
        var uv = m.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(1, 1, 0);
        uv.set2f(2, 0, 1);
        uv.set2f(3, 1, 0);
        var result = MeshPipeline.run(m, Ops.tangents(), Ops.validate());
        assertEquals(6, result.vertexCount());
        // Vectrix 4.1.0 reused indices 0 and 2 here, losing the second face's handedness.
        int[] corners = result.indicesOrNull();
        assertNotEquals(corners[0], corners[3]);
        assertNotEquals(corners[2], corners[4]);
        for (int c = 0; c < 6; c++) {
            int i = result.indicesOrNull()[c];
            assertEquals(c < 3 ? 1f : -1f, result.attribute(TANGENT, 0).getFloat(i, 0), 1e-6f);
            assertEquals(c < 3 ? -1f : 1f, result.attribute(TANGENT, 0).getFloat(i, 3));
        }
    }

    @Test
    void tangentHandednessUsesTheAuthoredNormalWithMixedWinding() {
        var mesh = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0, -1, 0, 0}, 0, 1, 2, 0, 3, 2);
        var normal = mesh.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        for (int i = 0; i < 4; i++) normal.set3f(i, 0, 0, 1);
        var uv = mesh.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(1, 1, 0);
        uv.set2f(2, 0, 1);
        uv.set2f(3, 1, 0);
        var result = MeshPipeline.run(mesh, Ops.tangents());
        assertEquals(6, result.vertexCount());
        var tangents = result.attribute(TANGENT, 0);
        assertEquals(-1f, tangents.getFloat(result.indicesOrNull()[0], 3));
        assertEquals(1f, tangents.getFloat(result.indicesOrNull()[3], 3));
    }

    @Test
    void topLeftQuadReconstructsBitangentTowardDecreasingV() {
        var quad = mesh(new float[]{0,0,0, 1,0,0, 1,1,0, 0,1,0}, 0,1,2, 0,2,3);
        var normals = quad.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        for (int v = 0; v < 4; v++) normals.set3f(v, 0, 0, 1);
        var uv = quad.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(0, 0, 1);
        uv.set2f(1, 1, 1);
        uv.set2f(2, 1, 0);
        uv.set2f(3, 0, 0);

        var result = MeshPipeline.run(quad, Ops.tangents());
        var tangent = result.attribute(TANGENT, 0);
        for (int v : result.indicesOrNull()) {
            var normal = new Vector3f(0, 0, 1);
            var direction = new Vector3f(tangent.getFloat(v, 0), tangent.getFloat(v, 1), tangent.getFloat(v, 2));
            var bitangent = normal.cross(direction).mul(tangent.getFloat(v, 3));
            // At fixed U, moving from V=1 to V=0 travels one unit up the quad.
            assertEquals(0f, bitangent.x(), 1e-6f);
            assertEquals(1f, bitangent.y(), 1e-6f);
            assertEquals(0f, bitangent.z(), 1e-6f);
        }
    }

    @Test
    void repairsParallelAndZeroTangentsFromUvsAndKeepsAuthoredDirection() {
        var m = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, 0, 1, 2);
        var normal = m.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        for (int i = 0; i < 3; i++) normal.set3f(i, 0, 0, 1);
        var uv = m.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(1, 1, 0);
        uv.set2f(2, 0, 1);
        var tangent = m.addAttribute(TANGENT, 0, VertexFormat.F32x4);
        tangent.set4f(0, 0, 0, 1, -1);
        tangent.set4f(1, 0, 0, 0, 1);
        tangent.set4f(2, 0, 1, 0, 1);
        var result = Pipelines.realtimeFast(m);
        MeshPipeline.run(result, Ops.validate());
        assertArrayEquals(new float[]{1,0,0,-1, 1,0,0,1, 0,1,0,1},
            result.attribute(TANGENT, 0).rawFloatArrayOrNull(), 1e-6f);
    }

    @Test
    void integerAuthoredTangentsKeepFractionalDirectionsAfterRepair() {
        var m = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, 0, 1, 2);
        var normal = m.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        var tangent = m.addAttribute(TANGENT, 0, VertexFormat.I8x4);
        for (int i = 0; i < 3; i++) {
            normal.set3f(i, 1, 1, 0);
            tangent.set4f(i, 1, 0, 0, -1);
        }
        var result = Pipelines.realtimeFast(m);
        MeshPipeline.run(result, Ops.validate());
        var frame = result.attribute(TANGENT, 0);
        assertEquals(VertexFormat.F32x4, frame.format());
        assertEquals(Math.sqrt(0.5), frame.getFloat(0, 0), 1e-6);
        assertEquals(-Math.sqrt(0.5), frame.getFloat(0, 1), 1e-6);
        assertEquals(-1, frame.getFloat(0, 3));
    }

    @Test
    void realtimeRejectsNonfiniteTangentsAndInvalidHandednessBeforeRepair() {
        var m = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, 0, 1, 2);
        var tangent = m.addAttribute(TANGENT, 0, VertexFormat.F32x4);
        for (int i = 0; i < 3; i++) tangent.set4f(i, 0, 0, 0, 1);
        tangent.setFloat(0, 0, Float.NaN);
        assertThrows(IllegalStateException.class, () -> Pipelines.realtimeFast(m));
        tangent.set4f(0, 0, 0, 0, 0);
        assertThrows(IllegalStateException.class, () -> Pipelines.realtime(m));
        tangent.setFloat(0, 3, -1);
        // Missing normals and UVs: generate normals first, then construct unit perpendiculars.
        var prepared = Pipelines.realtimeFast(m);
        MeshPipeline.run(prepared, Ops.validate());
        assertEquals(-1, prepared.attribute(TANGENT, 0).getFloat(0, 3));
        assertEquals(1, Math.abs(prepared.attribute(TANGENT, 0).getFloat(0, 1)));
    }

    @Test
    void hardEdgesDuplicateAuthoredAttributesAndMorphDeltas() {
        var cube = Meshes.cube(1);
        var joints = cube.addAttribute(JOINTS, 0, VertexFormat.U16x4);
        float[] deltas = new float[3 * cube.vertexCount()];
        for (int i = 0; i < cube.vertexCount(); i++) {
            joints.setInt(i, 0, 40000 + i);
            deltas[3 * i] = i + .25f;
        }
        cube.setMorphTargets(List.of(new MorphTarget("shape", deltas, null, null)));
        var split = MeshPipeline.run(cube, Ops.normals(60));
        var splitDeltas = split.morphTargets().getFirst().positionDeltas();
        for (int i = 0; i < split.vertexCount(); i++) {
            int original = split.attribute(JOINTS, 0).getInt(i, 0) - 40000;
            assertEquals(deltas[3 * original], splitDeltas[3 * i]);
            for (int c = 0; c < 3; c++) {
                assertEquals(cube.attribute(POSITION, 0).getFloat(original, c),
                    split.attribute(POSITION, 0).getFloat(i, c));
            }
        }
    }

    private static MeshData triangleWithCollapsedUvs() {
        var mesh = mesh(new float[]{0, 0, 0, 0, 1, 0, 0, 0, 1}, 0, 1, 2);
        mesh.addAttribute(UV, 0, VertexFormat.F32x2);
        return mesh;
    }

    @Test
    void fallbackTangentIsOrthogonal() {
        MeshPipeline.run(Pipelines.realtime(triangleWithCollapsedUvs()), Ops.validate());
    }

    @Test
    void rawMikkReturnsTheReferenceXAxisForCollapsedUvs() {
        var raw = MeshPipeline.run(triangleWithCollapsedUvs(), Ops.normals(180), Ops.mikkTangents());
        var tangents = raw.attribute(TANGENT, 0);
        for (int vertex : raw.indicesOrNull()) {
            assertEquals(1f, tangents.getFloat(vertex, 0));
            assertEquals(0f, tangents.getFloat(vertex, 1));
            assertEquals(0f, tangents.getFloat(vertex, 2));
            assertEquals(1f, tangents.getFloat(vertex, 3));
        }
    }

    @Test
    void realtimePreservesEveryPassingMikkCornerBitForBit() {
        var input = mesh(new float[]{0,0,0, 0,1,0, 0,0,1, 2,0,0, 3,1,0, 2,1,1}, 0,1,2, 3,4,5);
        var uv = input.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(4, 0.8f, 0.2f);
        uv.set2f(5, 0.3f, 0.9f);
        input = MeshPipeline.run(input, Ops.normals(180));
        var normals = input.attribute(NORMAL, 0);
        // Both of these UV-degenerate corners get +X from C. Only the first fails validation.
        normals.set3f(1, 0.6f, 0.8f, 0);
        normals.set3f(2, 0.0005f, 0, (float) Math.sqrt(1 - 0.0005 * 0.0005));
        var raw = MeshPipeline.run(input, Ops.mikkTangents());
        var realtime = Pipelines.realtimeFast(input);
        MeshPipeline.run(realtime, Ops.validate());
        assertArrayEquals(raw.indicesOrNull(), realtime.indicesOrNull());
        assertEquals(raw.vertexCount(), realtime.vertexCount());
        var before = raw.attribute(TANGENT, 0);
        var after = realtime.attribute(TANGENT, 0);
        int valid = 0, repaired = 0;
        for (int v : raw.indicesOrNull()) {
            var n = raw.attribute(NORMAL, 0);
            float dot = 0;
            for (int k = 0; k < 3; k++) dot += n.getFloat(v,k) * before.getFloat(v,k);
            assertEquals(before.getFloat(v,3), after.getFloat(v,3));
            if (Math.abs(dot) > 1e-3f) {
                assertNotEquals(before.getFloat(v,0), after.getFloat(v,0));
                repaired++;
            } else {
                for (int k = 0; k < 4; k++)
                    assertEquals(Float.floatToRawIntBits(before.getFloat(v,k)), Float.floatToRawIntBits(after.getFloat(v,k)));
                valid++;
            }
        }
        assertEquals(4, valid);
        assertEquals(2, repaired);
        assertEquals(0.8f, after.getFloat(1, 0), 1e-6f);
        assertEquals(-0.6f, after.getFloat(1, 1), 1e-6f);
    }

    @Test
    void validationRejectsNonfinitePositionsAndNormals() {
        var mesh = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0}, 0, 1, 2);
        var position = mesh.attribute(POSITION, 0);
        position.setFloat(0, 0, Float.NaN);
        assertThrows(IllegalStateException.class, () -> MeshPipeline.run(mesh, Ops.validate()));
        position.setFloat(0, 0, 0);
        mesh.addAttribute(NORMAL, 0, VertexFormat.F32x3).setFloat(1, 2, Float.POSITIVE_INFINITY);
        assertThrows(IllegalStateException.class, () -> MeshPipeline.run(mesh, Ops.validate()));
    }

    @Test
    void tangentFrameChecksApplyToReferencedVertices() {
        var mesh = mesh(new float[]{0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1}, 0, 1, 2);
        var normals = mesh.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        var tangents = mesh.addAttribute(TANGENT, 0, VertexFormat.F32x4);
        for (int i = 0; i < 3; i++) {
            normals.set3f(i, 0, 0, 1);
            tangents.set4f(i, 1, 0, 0, 1);
        }
        MeshPipeline.run(mesh, Ops.validate());
    }

    @Test
    void float3TangentIsDiagnosed() {
        var invalid = mesh(new float[]{0, 0, 0, 0, 1, 0, 0, 0, 1}, 0, 1, 2);
        invalid.addAttribute(UV, 0, VertexFormat.F32x2);
        invalid.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        invalid.addAttribute(TANGENT, 0, VertexFormat.F32x3);
        assertTrue(assertThrows(IllegalStateException.class, () -> MeshPipeline.run(invalid, Ops.tangents()))
            .getMessage().contains("F32x4"));
    }

    @Test
    void weldUsesFirstRepresentativeAndRemovesCollapsedTriangles() {
        var m = mesh(new float[]{0, 0, 0, .009f, 0, 0, .018f, 0, 0, 0, 1, 0, 0, 0, 1}, 0, 3, 4, 1, 3, 4, 2, 3, 4, 0, 1, 3);
        var result = MeshPipeline.run(m, Ops.weld(.01f));
        assertEquals(4, result.vertexCount());
        assertEquals(9, result.indicesOrNull().length);
    }

    @Test
    void unsignedAndHalfViewsRoundTrip() {
        var m = mesh(new float[]{0, 0, 0});
        var b = m.addAttribute(COLOR, 0, VertexFormat.U8x4);
        var s = m.addAttribute(JOINTS, 0, VertexFormat.U16x4);
        var h = m.addAttribute(UV, 0, VertexFormat.F16x2);
        b.setInt(0, 0, 200);
        s.setInt(0, 1, 60000);
        h.set2f(0, .5f, .75f);
        assertEquals(200, b.getInt(0, 0));
        assertEquals(200f, b.getFloat(0, 0));
        assertEquals(60000, s.getInt(0, 1));
        assertEquals(60000f, s.getFloat(0, 1));
        assertEquals(.5f, h.getFloat(0, 0));
        assertEquals(.75f, h.getFloat(0, 1));
    }
}
