package org.dynamisengine.meshforge.loader;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import org.dynamisengine.meshforge.api.Ops;
import org.dynamisengine.meshforge.core.attr.VertexFormat;
import org.dynamisengine.meshforge.core.builder.MeshBuilder;
import org.dynamisengine.meshforge.core.topology.Topology;
import org.dynamisengine.meshforge.ops.pipeline.MeshPipeline;
import org.junit.jupiter.api.Test;
import static org.dynamisengine.meshforge.core.attr.AttributeSemantic.*;
import static org.junit.jupiter.api.Assertions.*;

class FixturePerformanceTest {
    private static long allocated() {
        var bean = ManagementFactory.getPlatformMXBean(ThreadMXBean.class);
        org.junit.jupiter.api.Assumptions.assumeTrue(bean != null && bean.isThreadAllocatedMemoryEnabled());
        return bean.getCurrentThreadAllocatedBytes();
    }

    @Test
    void warmedIndexedTangentPassAvoidsPerCornerAllocation() {
        int[] indices = new int[30_000];
        for (int i = 0; i < indices.length; i++) indices[i] = i % 3;
        var builder = new MeshBuilder(Topology.TRIANGLES);
        builder.vertex(0, 0, 0);
        builder.vertex(1, 0, 0);
        builder.vertex(0, 1, 0);
        var m = builder.build();
        m.setIndices(indices);
        var normal = m.addAttribute(NORMAL, 0, VertexFormat.F32x3);
        for (int i = 0; i < 3; i++) normal.set3f(i, 0, 0, 1);
        var uv = m.addAttribute(UV, 0, VertexFormat.F32x2);
        uv.set2f(1, 1, 0);
        uv.set2f(2, 0, 1);
        var op = Ops.tangents();
        MeshPipeline.runOwned(m, op);
        long start = allocated();
        MeshPipeline.runOwned(m, op);
        long bytes = allocated() - start;
        assertTrue(bytes < 8192, () -> "Allocated " + bytes + " bytes on a warmed three-vertex mesh");
    }

    @Test
    void cacheOptimizationUsesLinearWorkspace() throws Exception {
        var dragon = MeshLoaders.defaults().load(Path.of("../fixtures/baseline/xyzrgb_dragon.obj"));
        long before = allocated();
        var result = MeshPipeline.runOwned(dragon, Ops.optimizeVertexCache());
        long bytes = allocated() - before;
        assertEquals(dragon.indicesOrNull().length, result.indicesOrNull().length);
        assertTrue(bytes < 45L * dragon.indicesOrNull().length, "Allocated " + bytes);
    }

    @Test
    void smoothNormalsUseFlatWorkspace() throws Exception {
        var dragon = MeshLoaders.defaults().load(Path.of("../fixtures/baseline/xyzrgb_dragon.obj"));
        long before = allocated();
        var result = MeshPipeline.runOwned(dragon, Ops.normals(180));
        long bytes = allocated() - before;
        assertEquals(dragon.vertexCount(), result.vertexCount());
        assertTrue(bytes < 100L * dragon.vertexCount(), "Allocated " + bytes);
    }

    @Test
    void buildingVerticesAvoidsBoxingCoordinates() {
        var builder = new MeshBuilder(Topology.TRIANGLES);
        long before = allocated();
        for (int i = 0; i < 65536; i++) builder.vertex(i, i+1, i+2);
        long bytes = allocated() - before;
        assertTrue(bytes < 4L * 1024 * 1024, "Allocated " + bytes);
        assertEquals(65536, builder.build().vertexCount());
    }

    @Test
    void realAssetBenchmarkIsDiscoverable() throws Exception {
        var type = org.dynamisengine.meshforge.loader.bench.RealMeshBenchmark.class;
        for (String name : new String[]{"vertexCache","weld","normals60","meshlets","pack"})
            assertNotNull(type.getMethod(name));
    }
}
