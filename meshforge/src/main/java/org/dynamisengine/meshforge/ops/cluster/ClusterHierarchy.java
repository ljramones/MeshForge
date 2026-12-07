// Hierarchy representation and construction adapted from meshoptimizer demo/clusterlod.h,
// revision 73583c3, copyright 2016-2025 Arseny Kapoulkine (MIT). See META-INF/LICENSE-meshoptimizer.txt.
package org.dynamisengine.meshforge.ops.cluster;

import java.nio.IntBuffer;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.concurrent.ForkJoinPool;
import org.dynamisengine.meshforge.core.mesh.MeshData;

/** Immutable group-refinement DAG. All cluster indices address the original mesh's vertices. */
public final class ClusterHierarchy {
    /** Enclosing sphere and accumulated absolute simplification error in mesh coordinates. */
    public record Bounds(float x, float y, float z, float radius, float error) {}

    /** A contiguous range of finer clusters; multiple coarser clusters can refine to this whole group. */
    public record Group(int level, int draw, int firstCluster, int clusterCount, Bounds parent) {
        public boolean terminal() { return parent.error() == Float.MAX_VALUE; }
    }

    public static final class Cluster {
        private final int level, group, refinedGroup, vertexCount;
        private final Bounds bounds, parent;
        private final int[] indices;

        Cluster(int level, int group, int refinedGroup, int vertexCount, Bounds bounds, Bounds parent, int[] indices) {
            this.level = level;
            this.group = group;
            this.refinedGroup = refinedGroup;
            this.vertexCount = vertexCount;
            this.bounds = bounds;
            this.parent = parent;
            this.indices = indices;
        }

        public int level() { return level; }
        public int group() { return group; }
        /** Index of the group this cluster replaces, or -1 for a leaf. */
        public int refinedGroup() { return refinedGroup; }
        public int vertexCount() { return vertexCount; }
        public Bounds bounds() { return bounds; }
        public Bounds parent() { return parent; }
        public IntBuffer indices() { return IntBuffer.wrap(indices).asReadOnlyBuffer(); }
    }

    private final List<Group> groups;
    private final List<Cluster> clusters;

    ClusterHierarchy(List<Group> groups, List<Cluster> clusters) {
        this.groups = List.copyOf(groups);
        this.clusters = List.copyOf(clusters);
    }

    public List<Group> groups() { return groups; }
    public List<Cluster> clusters() { return clusters; }

    public static ClusterHierarchy build(MeshData mesh) {
        return build(mesh, ForkJoinPool.commonPool());
    }

    /** Build synchronously. Groups use the supplied executor. The caller can help drain queued work. Runnable::run is serial. */
    public static ClusterHierarchy build(MeshData mesh, Executor executor) {
        Objects.requireNonNull(executor);
        return new HierarchyBuilder(mesh, executor).build();
    }
}
