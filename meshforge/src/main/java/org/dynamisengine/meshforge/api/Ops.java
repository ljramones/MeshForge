package org.dynamisengine.meshforge.api;

import org.dynamisengine.meshforge.ops.optimize.OptimizeVertexCacheOp;
import org.dynamisengine.meshforge.ops.optimize.OptimizeOverdrawOp;
import org.dynamisengine.meshforge.ops.optimize.ClusterizeMeshletsOp;
import org.dynamisengine.meshforge.ops.optimize.OptimizeMeshletOrderOp;
import java.util.List;
import org.dynamisengine.meshforge.core.bounds.Aabbf;
import org.dynamisengine.meshforge.core.bounds.MorphWeightRange;
import org.dynamisengine.meshforge.ops.generate.ComputeBoundsOp;
import org.dynamisengine.meshforge.ops.generate.DeformingBoundsOp;
import org.dynamisengine.meshforge.ops.modify.SkinWeightsOp;
import org.dynamisengine.meshforge.ops.generate.RecalculateNormalsOp;
import org.dynamisengine.meshforge.ops.generate.NormalWeighting;
import org.dynamisengine.meshforge.ops.generate.MikkTangentsOp;
import org.dynamisengine.meshforge.ops.generate.RecalculateTangentsOp;
import org.dynamisengine.meshforge.ops.generate.RemoveDegeneratesOp;
import org.dynamisengine.meshforge.ops.modify.EnsureTrianglesOp;
import org.dynamisengine.meshforge.ops.optimize.CompactVerticesOp;
import org.dynamisengine.meshforge.ops.pipeline.MeshOp;
import org.dynamisengine.meshforge.ops.pipeline.ValidateOp;
import org.dynamisengine.meshforge.ops.weld.WeldVerticesOp;
import org.dynamisengine.meshforge.ops.weld.ExactWeldOp;
import org.dynamisengine.meshforge.core.mesh.MeshData;
import org.dynamisengine.meshforge.ops.lod.LodChainOp;
import org.dynamisengine.meshforge.ops.lod.LodOptions;
import org.dynamisengine.meshforge.ops.simplify.SimplifyOp;
import org.dynamisengine.meshforge.ops.simplify.SimplifyOptions;

/**
 * Entry point for mesh operation composition helpers.
 */
public final class Ops {

    /** Simplifies triangle draw ranges and compacts surviving vertices. */
    public static MeshOp simplify(SimplifyOptions options) {
        return new SimplifyOp(options);
    }

    /** Builds index-only detail levels over one fetch-optimized vertex buffer. */
    public static MeshOp lodChain(LodOptions options) {
        return new LodChainOp(options);
    }

    /** Produces a secondary index stream using the first referenced vertex for each raw position. */
    public static int[] shadowIndexBuffer(MeshData mesh) {
        return ExactWeldOp.shadowIndices(mesh);
    }

    /** Compacts identical attribute and morph rows in first-reference order. */
    public static MeshOp weldExact() {
        return new ExactWeldOp();
    }

    private Ops() {
    }

    /**
     * Executes optimizeVertexCache.
     * @return resulting value
     */
    public static MeshOp optimizeVertexCache() {
        return new OptimizeVertexCacheOp();
    }

    /** Orders triangles within cache-optimized material draws. A typical threshold is 1.05. */
    public static MeshOp optimizeOverdraw(float threshold) {
        return new OptimizeOverdrawOp(threshold);
    }

    public static MeshOp clusterizeMeshlets() {
        return clusterizeMeshlets(64, 124);
    }

    /**
     * Executes clusterizeMeshlets.
     * @param maxVertices parameter value
     * @param maxTriangles parameter value
     * @return resulting value
     */
    public static MeshOp clusterizeMeshlets(int maxVertices, int maxTriangles) {
        return new ClusterizeMeshletsOp(maxVertices, maxTriangles);
    }

    /**
     * Executes optimizeMeshletOrder.
     * @param maxVertices parameter value
     * @param maxTriangles parameter value
     * @return resulting value
     */
    public static MeshOp optimizeMeshletOrder(int maxVertices, int maxTriangles) {
        return new OptimizeMeshletOrderOp(maxVertices, maxTriangles);
    }

    /**
     * Executes optimizeMeshletOrder.
     * @return resulting value
     */
    public static MeshOp optimizeMeshletOrder() {
        return optimizeMeshletOrder(64, 124);
    }

    /**
     * Executes bounds.
     * @return resulting value
     */
    public static MeshOp bounds() {
        return new ComputeBoundsOp();
    }

    /** Fit a tight sphere to the geometry, morph ranges and mesh-local posed boxes.
     * An empty range list uses [0,1] independently for every target. */
    public static MeshOp deformingBounds(List<MorphWeightRange> ranges, List<Aabbf> poseEnvelopes) {
        return new DeformingBoundsOp(ranges, poseEnvelopes);
    }

    /** Limit to four joints and encode exact U8 units in the float authoring channel. */
    public static MeshOp skinWeightsU8() {
        return new SkinWeightsOp(true);
    }

    /** Limit to four joints and retain renormalized float precision. */
    public static MeshOp skinWeightsFloat() {
        return new SkinWeightsOp(false);
    }

    /**
     * Executes normals.
     * @param angleThresholdDeg parameter value
     * @return resulting value
     */
    public static MeshOp normals(float angleThresholdDeg) {
        return new RecalculateNormalsOp(angleThresholdDeg);
    }

    /** Generates normals with the selected crease threshold and corner weighting. */
    public static MeshOp normals(float angleThresholdDeg, NormalWeighting weighting) {
        return new RecalculateNormalsOp(angleThresholdDeg, weighting);
    }

    /** Generates reference MikkTSpace tangent frames, as used by the realtime presets. */
    public static MeshOp mikkTangents() {
        return new MikkTangentsOp();
    }

    /** Generates fast Lengyel tangents and splits mirrored handedness. */
    public static MeshOp tangents() {
        return new RecalculateTangentsOp();
    }

    /**
     * Executes validate.
     * @return resulting value
     */
    public static MeshOp validate() {
        return new ValidateOp();
    }

    /**
     * Removes removeDegenerates.
     * @return resulting value
     */
    public static MeshOp removeDegenerates() {
        return new RemoveDegeneratesOp();
    }

    /**
     * Executes weld.
     * @param epsilon parameter value
     * @return resulting value
     */
    public static MeshOp weld(float epsilon) {
        return new WeldVerticesOp(epsilon);
    }

    /**
     * Executes compactVertices.
     * @return resulting value
     */
    public static MeshOp compactVertices() {
        return new CompactVerticesOp();
    }

    /**
     * Executes ensureTriangles.
     * @return resulting value
     */
    public static MeshOp ensureTriangles() {
        return new EnsureTrianglesOp();
    }

    /**
     * v1 alias for triangle normalization.
     * Full polygon triangulation modes are planned for a later model extension.
     *
     * @return triangle-normalization operation
     */
    public static MeshOp triangulate() {
        return new EnsureTrianglesOp();
    }
}
