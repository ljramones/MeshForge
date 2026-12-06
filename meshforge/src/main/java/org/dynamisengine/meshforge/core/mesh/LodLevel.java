package org.dynamisengine.meshforge.core.mesh;

import java.util.List;

/** Immutable index stream over the base mesh's vertices. Distances use model units. */
public final class LodLevel {
    public enum Method { ATTRIBUTE_AWARE, SLOPPY }
    public enum Status { TARGET_REACHED, TOPOLOGY, GRID_RESOLUTION, ERROR_LIMIT }
    public record Draw(Submesh range, int targetIndices, Method method, Status status) {}

    private final int[] indices;
    private final double error;
    private final List<Draw> draws;
    private final List<Submesh> submeshes;

    public LodLevel(int[] indices, double error, List<Draw> draws) {
        if (indices.length % 3 != 0 || !(error >= 0) || !Double.isFinite(error))
            throw new IllegalArgumentException("Invalid LOD triangle count or error");
        this.indices = indices.clone();
        this.error = error;
        this.draws = List.copyOf(draws);
        for (Draw draw : this.draws) {
            if (draw.targetIndices() < 0 || draw.targetIndices() % 3 != 0 || draw.method() == null || draw.status() == null)
                throw new IllegalArgumentException("Invalid LOD draw");
        }
        submeshes = this.draws.stream().map(Draw::range).toList();
        SubmeshRanges.ordered(submeshes, indices.length, true);
    }

    public int indexCount() { return indices.length; }
    public int index(int i) { return indices[i]; }
    public int[] indices() { return indices.clone(); }
    public double error() { return error; }
    public List<Draw> draws() { return draws; }
    public List<Submesh> submeshes() { return submeshes; }
}
