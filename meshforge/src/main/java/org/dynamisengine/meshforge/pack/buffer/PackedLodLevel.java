package org.dynamisengine.meshforge.pack.buffer;

import java.util.List;
import java.util.Objects;
import org.dynamisengine.meshforge.core.mesh.LodLevel;
import org.dynamisengine.meshforge.core.mesh.SubmeshRanges;

/** One immutable index buffer and its draw ranges over the base mesh's packed vertices. */
public record PackedLodLevel(PackedMesh.IndexBufferView indices, double error, List<LodLevel.Draw> draws) {
    public PackedLodLevel {
        Objects.requireNonNull(indices);
        if (!Double.isFinite(error) || error < 0 || indices.indexCount() < 0 || indices.indexCount() % 3 != 0)
            throw new IllegalArgumentException("Invalid LOD size or error");
        int width = indices.type() == PackedMesh.IndexType.UINT16 ? 2 : 4;
        if (indices.buffer().remaining() != ((width * (long)indices.indexCount() + 3) & ~3L))
            throw new IllegalArgumentException("Invalid packed LOD index length");
        draws = List.copyOf(draws);
        SubmeshRanges.ordered(draws.stream().map(LodLevel.Draw::range).toList(), indices.indexCount(), true);
    }
}
