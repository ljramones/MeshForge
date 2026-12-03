package org.dynamisengine.meshforge.core.mesh;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.UnaryOperator;

/** Draw ranges may leave gaps and may be listed in material order. */
public final class SubmeshRanges {
    private SubmeshRanges() {}

    public static List<Submesh> ordered(List<Submesh> ranges, int limit, boolean triangles) {
        var ordered = new ArrayList<>(ranges);
        ordered.sort(Comparator.comparingInt(Submesh::firstIndex));
        int end = 0;
        for (var range : ordered) {
            int start = range.firstIndex(), count = range.indexCount();
            if (start < 0 || count < 0 || (long) start + count > limit) {
                throw new IllegalStateException("Submesh range exceeds index buffer");
            }
            if (triangles && (start % 3 != 0 || count % 3 != 0)) {
                throw new IllegalStateException("Triangle submesh boundaries must be divisible by 3");
            }
            if (count == 0) continue;
            if (start < end) throw new IllegalStateException("Overlapping submesh ranges at index " + start);
            end = start + count;
        }
        return ordered;
    }

    public static int[] reorder(int[] indices, List<Submesh> ranges, UnaryOperator<int[]> operation) {
        if (ranges.isEmpty()) return operation.apply(indices);
        var validated = ordered(ranges, indices.length, true);
        if (validated.size() == 1 && validated.getFirst().indexCount() == indices.length) {
            return operation.apply(indices);
        }
        int[] result = indices.clone();
        for (var range : validated) {
            if (range.indexCount() == 0) continue;
            int start = range.firstIndex();
            int[] slice = Arrays.copyOfRange(indices, start, start + range.indexCount());
            System.arraycopy(operation.apply(slice), 0, result, start, slice.length);
        }
        return result;
    }
}
