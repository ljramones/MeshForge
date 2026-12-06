package org.dynamisengine.meshforge.mgi;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.dynamisengine.meshforge.core.mesh.LodLevel;
import org.dynamisengine.meshforge.core.mesh.Submesh;
import org.dynamisengine.meshforge.pack.buffer.PackedLodLevel;
import org.dynamisengine.meshforge.pack.buffer.PackedMesh;

import static org.dynamisengine.meshforge.mgi.MgiPackedMeshCodec.require;

/** Optional cooked LOD chunk. Draws inherit typed material IDs by position in the base draw table. */
final class MgiLodTable {
    private static final int LEVEL_HEADER = Double.BYTES + 3 * Integer.BYTES;
    private static final int DRAW_SIZE = 5 * Integer.BYTES;

    private MgiLodTable() {}

    static ByteBuffer encode(List<PackedLodLevel> levels, List<PackedMesh.SubmeshRange> base, int vertices) {
        long size = Integer.BYTES;
        for (var level : levels)
            size += LEVEL_HEADER + (long)DRAW_SIZE * level.draws().size() + level.indices().buffer().remaining();
        var out = ByteBuffer.allocate(Math.toIntExact(size)).order(ByteOrder.LITTLE_ENDIAN);
        out.putInt(levels.size());
        double previous = 0;
        for (var level : levels) {
            require(level.error() >= previous, "LOD errors must be nondecreasing");
            previous = level.error();
            var indices = level.indices();
            int width = indices.type() == PackedMesh.IndexType.UINT16 ? 2 : 4;
            checkDrawCount(base, level.draws().size());
            out.putDouble(level.error()).putInt(width).putInt(indices.indexCount()).putInt(level.draws().size());
            for (int i = 0; i < level.draws().size(); i++) {
                var draw = level.draws().get(i);
                require(Objects.equals(draw.range().materialId(), material(base, i)), "LOD material differs from base draw");
                out.putInt(draw.range().firstIndex()).putInt(draw.range().indexCount()).putInt(draw.targetIndices());
                out.putInt(switch (draw.method()) { case ATTRIBUTE_AWARE -> 0; case SLOPPY -> 1; });
                out.putInt(switch (draw.status()) {
                    case TARGET_REACHED -> 0; case TOPOLOGY -> 1; case GRID_RESOLUTION -> 2; case ERROR_LIMIT -> 3;
                });
            }
            var bytes = indices.buffer();
            validateIndices(bytes, width, indices.indexCount(), vertices);
            out.put(bytes);
        }
        return out.flip();
    }

    static List<PackedLodLevel> decode(ByteBuffer in, List<PackedMesh.SubmeshRange> base, int vertices) {
        if (in == null) return List.of();
        int count = in.getInt();
        MgiSizes.requireFits("LOD count", count, LEVEL_HEADER, in.remaining());
        var levels = new ArrayList<PackedLodLevel>(count);
        double previous = 0;
        for (int n = 0; n < count; n++) {
            double error = in.getDouble();
            require(Double.isFinite(error) && error >= previous, "invalid cumulative LOD error");
            previous = error;
            int width = in.getInt(), indices = in.getInt(), draws = in.getInt();
            require(width == 2 || width == 4, "invalid LOD index width");
            require(indices >= 0 && indices % 3 == 0, "invalid LOD index count");
            checkDrawCount(base, draws);
            long length = ((long)width * indices + 3) & ~3L;
            MgiSizes.requireFits("LOD draws", draws, DRAW_SIZE, in.remaining() - length);
            var ranges = new ArrayList<LodLevel.Draw>(draws);
            for (int i = 0; i < draws; i++) {
                int first = in.getInt(), size = in.getInt(), target = in.getInt();
                require(first >= 0 && size >= 0 && first % 3 == 0 && size % 3 == 0 && (long)first + size <= indices,
                    "invalid LOD draw range");
                var method = switch (in.getInt()) {
                    case 0 -> LodLevel.Method.ATTRIBUTE_AWARE; case 1 -> LodLevel.Method.SLOPPY;
                    default -> throw new MgiValidationException("unknown LOD simplifier");
                };
                var status = switch (in.getInt()) {
                    case 0 -> LodLevel.Status.TARGET_REACHED; case 1 -> LodLevel.Status.TOPOLOGY;
                    case 2 -> LodLevel.Status.GRID_RESOLUTION; case 3 -> LodLevel.Status.ERROR_LIMIT;
                    default -> throw new MgiValidationException("unknown LOD status");
                };
                ranges.add(new LodLevel.Draw(new Submesh(first, size, material(base, i)), target, method, status));
            }
            var bytes = in.slice(in.position(), (int)length).order(ByteOrder.LITTLE_ENDIAN);
            validateIndices(bytes, width, indices, vertices);
            var owned = ByteBuffer.allocateDirect((int)length).order(ByteOrder.LITTLE_ENDIAN).put(bytes).flip();
            var type = width == 2 ? PackedMesh.IndexType.UINT16 : PackedMesh.IndexType.UINT32;
            levels.add(new PackedLodLevel(PackedMesh.IndexBufferView.takeOwnership(type, owned, indices), error, ranges));
            in.position(in.position() + (int)length);
        }
        require(!in.hasRemaining(), "trailing LOD table data");
        return List.copyOf(levels);
    }

    private static void validateIndices(ByteBuffer bytes, int width, int count, int vertices) {
        for (int i = 0; i < count; i++) {
            int v = MgiPackedMeshCodec.indexAt(bytes, width, i);
            require(v >= 0 && v < vertices, "LOD index outside shared vertex stream");
        }
    }

    private static void checkDrawCount(List<PackedMesh.SubmeshRange> base, int count) {
        require(count == Math.max(1, base.size()), "LOD draw count differs from base");
    }

    private static Object material(List<PackedMesh.SubmeshRange> base, int draw) {
        return base.isEmpty() ? null : base.get(draw).materialId();
    }
}
