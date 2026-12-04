package org.dynamisengine.meshforge.runtime.cache;

import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.api.Packers;
import org.dynamisengine.meshforge.api.Pipelines;
import org.dynamisengine.meshforge.loader.MeshLoaders;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.TANGENT;
import static org.junit.jupiter.api.Assertions.*;

class AuthoredTangentBakeTest {
    @ParameterizedTest
    @ValueSource(strings = {"AnimatedMorphCube", "VertexColorTest"})
    void bakesAndReusesAuthoredFrames(String name, @TempDir Path dir) throws Exception {
        String filename = name + ".glb";
        Path source = Files.copy(Path.of("../fixtures/khronos", name, filename), dir.resolve(filename));
        var loaders = MeshLoaders.defaultsFast();
        var authored = loaders.load(source);
        assertThrows(IllegalStateException.class, () -> MeshPipeline.run(authored, Ops.validate()));
        var prepared = Pipelines.realtimeFast(authored);
        MeshPipeline.run(prepared, Ops.validate());
        var tangents = prepared.attribute(TANGENT, 0);
        for (int i : prepared.indicesOrNull()) {
            double x = tangents.getFloat(i, 0), y = tangents.getFloat(i, 1), z = tangents.getFloat(i, 2);
            assertEquals(1, x*x + y*y + z*z, 1e-6);
        }
        var loader = new RuntimeGeometryLoader(loaders, Packers.realtime());
        var baked = loader.load(source);
        assertEquals(RuntimeGeometryLoader.Source.REBUILT, baked.source());
        assertTrue(baked.payload().indexCount() > 0);
        var cached = loader.load(source);
        assertEquals(RuntimeGeometryLoader.Source.CACHE, cached.source());
        assertEquals(baked.payload().vertexBytes(), cached.payload().vertexBytes());
    }

    @Test
    void projectsNormalizedSignedByteTangentAndPreservesHandedness() throws Exception {
        Path source = Path.of(getClass().getResource("/meshes/quantized-tangent.gltf").toURI());
        var mesh = MeshLoaders.defaults().load(source);
        assertThrows(IllegalStateException.class, () -> MeshPipeline.run(mesh, Ops.validate()));
        var result = Pipelines.realtime(mesh);
        MeshPipeline.run(result, Ops.validate());
        var tangent = result.attribute(TANGENT, 0);
        // Project (90, -89, 1) onto the plane perpendicular to (90, 90, 0).
        double length = Math.sqrt(2 * 89.5 * 89.5 + 1);
        assertEquals(89.5 / length, tangent.getFloat(0, 0), 1e-6);
        assertEquals(-89.5 / length, tangent.getFloat(0, 1), 1e-6);
        assertEquals(1 / length, tangent.getFloat(0, 2), 1e-6);
        assertEquals(-1, tangent.getFloat(0, 3));
    }
}
