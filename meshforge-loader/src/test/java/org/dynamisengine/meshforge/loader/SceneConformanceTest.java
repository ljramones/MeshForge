package org.dynamisengine.meshforge.loader;

import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class SceneConformanceTest {
    private static final Path FIXTURES = Path.of("../fixtures");

    @ParameterizedTest
    @CsvSource({"sponza,262267", "holodeck,4015"})
    void objScenePreservesTrianglesAndMaterialGroups(String name, int triangles) throws Exception {
        Path file = FIXTURES.resolve(name).resolve(name + ".obj");
        var mesh = MeshLoaders.defaults().load(file);
        assertEquals(triangles * 3, mesh.indicesOrNull().length);
        assertTrue(mesh.has(UV, 0));
        assertTrue(mesh.has(NORMAL, 0));
        try (var lines = Files.lines(file)) {
            List<String> materials = lines.filter(line -> line.startsWith("usemtl "))
                .map(line -> line.substring(7).trim()).toList();
            assertEquals(materials, mesh.submeshes().stream().map(s -> s.materialId()).toList());
        }
        checkRanges(mesh);
    }

    @ParameterizedTest
    @CsvSource({"Box,12", "SimpleSparseAccessor,12", "MeshPrimitiveModes,16", "TriangleWithoutIndices,1",
        "NegativeScaleTest,7724", "SimpleSkin,8"})
    void khronosScene(String name, int triangles) throws Exception {
        String extension = name.equals("NegativeScaleTest") ? ".glb" : ".gltf";
        var mesh = MeshLoaders.defaults().load(FIXTURES.resolve("khronos").resolve(name).resolve(name + extension));
        assertNotNull(mesh.indicesOrNull());
        assertEquals(triangles * 3, mesh.indicesOrNull().length);
        checkRanges(mesh);
        if (name.equals("SimpleSkin")) {
            assertTrue(mesh.has(JOINTS, 0));
            assertTrue(mesh.has(WEIGHTS, 0));
        }
        if (name.equals("MeshPrimitiveModes")) assertEquals(3, mesh.submeshes().size());
        if (name.equals("TriangleWithoutIndices")) assertArrayEquals(new int[]{0,1,2}, mesh.indicesOrNull());
        if (name.equals("Box") || name.equals("NegativeScaleTest")) assertTrue(mesh.has(NORMAL, 0));
        if (mesh.has(NORMAL, 0)) checkWinding(mesh);
    }

    @org.junit.jupiter.api.Test
    void reportsSkippedAndFallbackFaces(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        var file = Files.writeString(dir.resolve("polygons.obj"), """
            v 0 0 0
            v 1 0 0
            v 2 0 0
            v 3 0 0
            v 0 1 0
            v 1 1 0
            f 1 2 3 4
            f 1 6 2 5
            """);
        var observed = new java.util.concurrent.atomic.AtomicReference<MeshLoadOptions.PolygonReport>();
        var mesh = MeshLoaders.defaults().load(file, MeshLoadOptions.builder().onPolygonReport(observed::set).build());
        assertEquals(6, mesh.indicesOrNull().length);
        assertEquals(new MeshLoadOptions.PolygonReport(1, 1, 0), observed.get());
    }

    private static void checkRanges(MeshData mesh) {
        int first = 0;
        for (var range : mesh.submeshes()) {
            assertEquals(first, range.firstIndex());
            assertTrue(range.indexCount() > 0);
            first += range.indexCount();
        }
        assertEquals(mesh.indicesOrNull().length, first);
    }

    private static void checkWinding(MeshData mesh) {
        var pos = mesh.attribute(POSITION, 0);
        var normal = mesh.attribute(NORMAL, 0);
        int[] ix = mesh.indicesOrNull();
        int disagree = 0, total = 0;
        for (int i = 0; i < ix.length; i += 3) {
            int a = ix[i], b = ix[i+1], c = ix[i+2];
            double dot = 0, area = 0;
            for (int k = 0; k < 3; k++) {
                int x = (k+1)%3, y = (k+2)%3;
                double abx = pos.getFloat(b,x) - pos.getFloat(a,x), aby = pos.getFloat(b,y) - pos.getFloat(a,y);
                double acx = pos.getFloat(c,x) - pos.getFloat(a,x), acy = pos.getFloat(c,y) - pos.getFloat(a,y);
                double cross = abx * acy - aby * acx;
                dot += cross * (normal.getFloat(a,k) + normal.getFloat(b,k) + normal.getFloat(c,k));
                area += cross * cross;
            }
            if (area > 0) {
                total++;
                if (dot < 0) disagree++;
            }
        }
        assertTrue(total > 0);
        assertTrue(disagree <= 0.002 * total, disagree + " of " + total + " triangles");
    }
}
