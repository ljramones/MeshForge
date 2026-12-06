package org.dynamisengine.meshforge.ops.lod;

import java.util.List;

/** Successively coarser triangle-count fractions of LOD zero. */
public record LodOptions(List<Double> ratios, boolean sloppyFallback) {
    public static final LodOptions DEFAULT = new LodOptions(List.of(.5, .25, .125, .0625), false);

    public LodOptions {
        ratios = List.copyOf(ratios);
        double previous = 1;
        for (double ratio : ratios) {
            if (!(ratio > 0 && ratio < previous))
                throw new IllegalArgumentException("LOD ratios must decrease strictly from one");
            previous = ratio;
        }
    }
}
