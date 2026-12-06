package org.dynamisengine.meshforge.loader;

import java.nio.file.Path;
import java.util.List;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.VertexAttributeView;
import org.dynamisengine.meshforge.core.attr.VertexSchema;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class GltfTangentConformanceTest {
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void regeneratedTangentsMatchAuthoredMirrorTestCorners(boolean mikk) throws Exception {
        var path = Path.of("../fixtures/khronos/NormalTangentMirrorTest/NormalTangentMirrorTest.glb");
        var authored = MeshLoaders.defaults().load(path);
        var indices = authored.indicesOrNull();
        var schema = VertexSchema.builder();
        var inputs = List.of(POSITION, NORMAL, UV);
        for (var semantic : inputs) schema.add(semantic, authored.attribute(semantic, 0).format());
        var stripped = new MeshData(authored.topology(), schema.build(), authored.vertexCount(),
            indices.clone(), authored.submeshes());
        for (var semantic : inputs) {
            var from = authored.attribute(semantic, 0).rawFloatArrayOrNull();
            System.arraycopy(from, 0, stripped.attribute(semantic, 0).rawFloatArrayOrNull(), 0, from.length);
        }
        var generated = MeshPipeline.run(stripped, mikk ? Ops.mikkTangents() : Ops.tangents());
        var resultingIndices = generated.indicesOrNull();
        assertEquals(indices.length, resultingIndices.length);

        var uv = authored.attribute(UV, 0);
        var expected = authored.attribute(TANGENT, 0);
        var actual = generated.attribute(TANGENT, 0);
        double minCosine = Math.cos(Math.toRadians(mikk ? 1 : 15));
        int corners = 0, directionsMatched = 0, jointMatches = 0;
        int[] authoredBySign = new int[2], matchedBySign = new int[2];
        for (int i = 0; i < indices.length; i += 3) {
            if (!mikk && uvArea(uv, indices[i], indices[i + 1], indices[i + 2]) == 0) continue;
            for (int corner = i; corner < i + 3; corner++) {
                int before = indices[corner], after = resultingIndices[corner];
                corners++;
                float sign = expected.getFloat(before, 3);
                int group = sign < 0 ? 0 : 1;
                authoredBySign[group]++;
                if (sign == actual.getFloat(after, 3)) matchedBySign[group]++;
                double dot = 0, expectedLengthSq = 0, actualLengthSq = 0;
                for (int k = 0; k < 3; k++) {
                    double a = expected.getFloat(before, k), b = actual.getFloat(after, k);
                    dot += a * b;
                    expectedLengthSq += a * a;
                    actualLengthSq += b * b;
                }
                double cosine = dot / Math.sqrt(expectedLengthSq * actualLengthSq);
                if (cosine >= minCosine) {
                    directionsMatched++;
                    if (sign == actual.getFloat(after, 3)) jointMatches++;
                }
            }
        }
        if (mikk) {
            assertEquals(indices.length, corners);
            assertTrue(jointMatches >= 0.999 * corners, jointMatches + "/" + corners + " within one degree and matching w");
        }
        assertTrue(directionsMatched >= .99 * corners, directionsMatched + "/" + corners + " directions within 15 degrees");
        // Fewer than 1% of the model's corners have negative w. Check each sign separately.
        for (int group = 0; group < 2; group++) {
            assertTrue(authoredBySign[group] > 0, "fixture must exercise both handedness signs");
            assertTrue(matchedBySign[group] >= .99 * authoredBySign[group],
                matchedBySign[group] + "/" + authoredBySign[group] + " corners match authored w=" + (2 * group - 1));
        }
    }

    private static double uvArea(VertexAttributeView uv, int a, int b, int c) {
        double u = uv.getFloat(a, 0), v = uv.getFloat(a, 1);
        return (uv.getFloat(b, 0) - u) * (uv.getFloat(c, 1) - v)
            - (uv.getFloat(c, 0) - u) * (uv.getFloat(b, 1) - v);
    }
}
